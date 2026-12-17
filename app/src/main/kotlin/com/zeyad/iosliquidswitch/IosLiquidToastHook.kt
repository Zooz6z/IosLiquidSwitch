package com.zeyad.iosliquidswitch

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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

object IosLiquidToastHook {

    private var currentActivityRef: WeakReference<Activity>? = null
    private val toastTexts = WeakHashMap<Toast, CharSequence>()
    private val toastDurations = WeakHashMap<Toast, Int>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private const val TOAST_VIEW_TAG = "ios_liquid_glass_toast_pill"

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

                val pill = LinearLayout(activity).apply {
                    tag = TOAST_VIEW_TAG
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = false
                    isFocusable = false
                    elevation = 16f * d
                    setPadding((14f * d).toInt(), (10f * d).toInt(), (18f * d).toInt(), (10f * d).toInt())
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        if (isDark) intArrayOf(Color.parseColor("#E6282A31"), Color.parseColor("#D9181A20"))
                        else intArrayOf(Color.parseColor("#F0FFFFFF"), Color.parseColor("#E4F2F4F8"))
                    ).apply {
                        cornerRadius = 26f * d
                        setStroke(
                            (1.2f * d).toInt().coerceAtLeast(1),
                            if (isDark) Color.argb(120, 255, 255, 255) else Color.argb(180, 255, 255, 255)
                        )
                    }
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
                    bottomMargin = (76f * d).toInt()
                    marginStart = (24f * d).toInt()
                    marginEnd = (24f * d).toInt()
                }

                pill.alpha = 0f
                pill.translationY = 26f * d
                pill.scaleX = 0.90f
                pill.scaleY = 0.90f
                decor.addView(pill, lp)

                pill.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(260L)
                    .setInterpolator(OvershootInterpolator(1.1f))
                    .start()

                val stayMs = if (isLong) 3400L else 2100L
                pill.postDelayed({
                    pill.animate()
                        .alpha(0f)
                        .translationY(18f * d)
                        .scaleX(0.94f)
                        .scaleY(0.94f)
                        .setDuration(210L)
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
