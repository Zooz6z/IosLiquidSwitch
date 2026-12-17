package com.zeyad.iosliquidswitch

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max

object IosLiquidToastHook {

    private var currentActivityRef: WeakReference<Activity>? = null
    private val toastTexts = WeakHashMap<Toast, CharSequence>()
    private val toastDurations = WeakHashMap<Toast, Int>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private const val TOAST_VIEW_TAG = "ios_liquid_glass_toast_pill"

    private const val AGSL_GLASS_PILL = """
        uniform float2 uSize;
        uniform float uDark;

        float sdCapsule(float2 p, float2 halfSize) {
            float r = min(halfSize.x, halfSize.y);
            float2 q = abs(p) - (halfSize - float2(r));
            return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = max(uSize * 0.5, float2(1.0));
            float r = min(halfSize.x, halfSize.y);
            float2 p = fragCoord - halfSize;
            float d = sdCapsule(p, halfSize);
            if (d > 1.0) return half4(0.0);
            float aa = 1.0 - smoothstep(-0.9, 0.9, d);

            float2 uv = p / halfSize;
            float rimWidth = max(r * 0.42, 3.0);
            float bevel = clamp(1.0 + d / rimWidth, 0.0, 1.0);
            float quarter = 1.0 - sqrt(max(0.0, 1.0 - bevel * bevel));

            float topGlint = smoothstep(0.2, -0.95, uv.y) * smoothstep(0.15, 0.92, bevel);
            float botGlint = smoothstep(-0.2, 0.95, uv.y) * smoothstep(0.45, 0.96, bevel);

            float3 baseCol = uDark > 0.5
                ? mix(float3(0.14, 0.15, 0.19), float3(0.09, 0.10, 0.13), (uv.y + 1.0) * 0.5)
                : mix(float3(0.99, 0.995, 1.0), float3(0.93, 0.945, 0.97), (uv.y + 1.0) * 0.5);

            // Subtle optical prism rim shimmer
            float3 prism = float3(0.03 * smoothstep(-0.2, -1.0, uv.x), 0.015, 0.04 * smoothstep(0.2, 1.0, uv.x)) * quarter;
            float3 col = baseCol + prism;
            col = mix(col, float3(1.0), clamp(topGlint * 0.58 + botGlint * 0.30, 0.0, 0.78));

            float alpha = (uDark > 0.5 ? 0.86 : 0.90) + quarter * 0.08;
            alpha = clamp(alpha, 0.0, 0.97) * aa;
            return half4(col * alpha, alpha);
        }
    """

    private class LiquidGlassToastLayout(ctx: Context, private val isDark: Boolean) : LinearLayout(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rect = RectF()
        private var shader: Any? = null
        private var shaderTried = false

        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            val d = resources.displayMetrics.density
            val r = h * 0.5f
            rect.set(0f, 0f, w, h)

            var drew = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    if (!shaderTried) {
                        shaderTried = true
                        shader = RuntimeShader(AGSL_GLASS_PILL)
                    }
                    val rs = shader as? RuntimeShader
                    if (rs != null) {
                        rs.setFloatUniform("uSize", w, h)
                        rs.setFloatUniform("uDark", if (isDark) 1f else 0f)
                        bgPaint.shader = rs
                        canvas.drawRoundRect(rect, r, r, bgPaint)
                        drew = true
                    }
                } catch (_: Throwable) {
                    shader = null
                }
            }
            if (!drew) {
                bgPaint.shader = null
                bgPaint.color = if (isDark) Color.parseColor("#E01E2028") else Color.parseColor("#ECF8F9FC")
                canvas.drawRoundRect(rect, r, r, bgPaint)
            }

            rimPaint.strokeWidth = max(1.5f, 1.1f * d)
            rimPaint.shader = LinearGradient(
                0f, 0f, w * 0.2f, h,
                intArrayOf(
                    Color.argb(if (isDark) 190 else 235, 255, 255, 255),
                    Color.argb(if (isDark) 40 else 70, 255, 255, 255),
                    Color.argb(if (isDark) 140 else 185, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            val inset = rimPaint.strokeWidth * 0.5f
            rect.set(inset, inset, w - inset, h - inset)
            canvas.drawRoundRect(rect, r - inset, r - inset, rimPaint)
            super.onDraw(canvas)
        }
    }

    fun install() {
        try {
            XposedHelpers.findAndHookMethod(
                Activity::class.java, "onResume",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val act = param.thisObject as? Activity ?: return
                        currentActivityRef = WeakReference(act)
                    }
                }
            )
            XposedHelpers.findAndHookMethod(
                Activity::class.java, "onPause",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val act = param.thisObject as? Activity ?: return
                        if (currentActivityRef?.get() === act) {
                            currentActivityRef = null
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        try {
            XposedHelpers.findAndHookMethod(
                Toast::class.java, "makeText",
                Context::class.java, CharSequence::class.java, Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val toast = param.result as? Toast ?: return
                        val text = param.args[1] as? CharSequence ?: return
                        val dur = (param.args[2] as? Int) ?: Toast.LENGTH_SHORT
                        synchronized(toastTexts) {
                            toastTexts[toast] = text
                            toastDurations[toast] = dur
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        try {
            XposedHelpers.findAndHookMethod(
                Toast::class.java, "setText", CharSequence::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val toast = param.thisObject as? Toast ?: return
                        val text = param.args[0] as? CharSequence ?: return
                        synchronized(toastTexts) { toastTexts[toast] = text }
                    }
                }
            )
        } catch (_: Throwable) {}

        try {
            XposedHelpers.findAndHookMethod(
                Toast::class.java, "show",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val toast = param.thisObject as? Toast ?: return
                        val act = currentActivityRef?.get() ?: return
                        if (act.isFinishing || act.isDestroyed) return

                        val text = synchronized(toastTexts) { toastTexts[toast] }
                            ?: try { XposedHelpers.getObjectField(toast, "mText") as? CharSequence } catch (_: Throwable) { null }
                            ?: return
                        if (text.isBlank()) return

                        val dur = synchronized(toastDurations) { toastDurations[toast] } ?: Toast.LENGTH_SHORT
                        if (showGlassToast(act, text, dur == Toast.LENGTH_LONG)) {
                            param.result = null
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XposedBridge.log("IosLiquidSwitch: Toast hook skipped: ${t.message}")
        }
    }

    fun showGlassToast(activity: Activity, text: CharSequence, isLong: Boolean): Boolean {
        val decor = activity.window?.decorView as? ViewGroup ?: return false
        mainHandler.post {
            try {
                decor.findViewWithTag<View>(TOAST_VIEW_TAG)?.let { old ->
                    decor.removeView(old)
                }

                val d = activity.resources.displayMetrics.density
                val isDark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES

                val pill = LiquidGlassToastLayout(activity, isDark).apply {
                    tag = TOAST_VIEW_TAG
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = false
                    isFocusable = false
                    elevation = 18f * d
                    setPadding((14f * d).toInt(), (11f * d).toInt(), (20f * d).toInt(), (11f * d).toInt())
                }

                try {
                    val iconDrawable = activity.packageManager.getApplicationIcon(activity.packageName)
                    val icon = ImageView(activity).apply {
                        setImageDrawable(iconDrawable)
                        layoutParams = LinearLayout.LayoutParams((22f * d).toInt(), (22f * d).toInt()).apply {
                            marginEnd = (10f * d).toInt()
                        }
                    }
                    pill.addView(icon)
                } catch (_: Throwable) {}

                val tv = TextView(activity).apply {
                    this.text = text
                    textSize = 14f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(if (isDark) Color.WHITE else Color.parseColor("#111216"))
                }
                pill.addView(tv)

                val lp = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                ).apply {
                    bottomMargin = (78f * d).toInt()
                    marginStart = (24f * d).toInt()
                    marginEnd = (24f * d).toInt()
                }

                pill.alpha = 0f
                pill.translationY = 28f * d
                pill.scaleX = 0.86f
                pill.scaleY = 0.86f
                decor.addView(pill, lp)

                pill.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(280L)
                    .setInterpolator(OvershootInterpolator(1.15f))
                    .start()

                val stayMs = if (isLong) 3400L else 2200L
                pill.postDelayed({
                    pill.animate()
                        .alpha(0f)
                        .translationY(18f * d)
                        .scaleX(0.92f)
                        .scaleY(0.92f)
                        .setDuration(220L)
                        .setInterpolator(DecelerateInterpolator())
                        .withEndAction {
                            try { (pill.parent as? ViewGroup)?.removeView(pill) } catch (_: Throwable) {}
                        }
                        .start()
                }, stayMs)
            } catch (_: Throwable) {}
        }
        return true
    }
}
