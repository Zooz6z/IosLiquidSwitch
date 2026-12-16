package com.zeyad.iosliquidswitch

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.CompoundButton
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object IosLiquidSwitchRenderer {

    private val states = WeakHashMap<View, SwitchState>()
    private val argbEvaluator = ArgbEvaluator()

    private const val AGSL_LIQUID_GLASS = """
        uniform float2 uOrigin;
        uniform float2 uSize;
        uniform float4 uTrackColor;
        uniform float uGlass;
        uniform float uDark;

        half4 main(float2 fragCoord) {
            float2 halfSize = max(uSize * 0.5, float2(1.0));
            float2 center = uOrigin + halfSize;
            float r = min(halfSize.x, halfSize.y);
            float2 p = fragCoord - center;
            float2 q = abs(p) - (halfSize - float2(r));
            float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
            if (d > 1.0) return half4(0.0);

            float aa = 1.0 - smoothstep(-0.85, 0.85, d);
            float2 uv = p / halfSize;

            // Resting porcelain white pill
            float3 solidCol = mix(float3(1.0, 1.0, 1.0), float3(0.94, 0.95, 0.98), clamp((uv.y + 1.0) * 0.5, 0.0, 1.0));

            // Optical Liquid Glass lens refraction + Fresnel rim + internal caustics
            float rim = smoothstep(-r * 0.62, 0.0, d);
            float fresnel = pow(rim, 1.85);
            float topSpec = smoothstep(0.28, -0.92, uv.y) * smoothstep(-r * 0.85, -r * 0.06, d);
            float bottomCaustic = smoothstep(-0.05, 0.95, uv.y) * (1.0 - fresnel * 0.35);

            // Subtle optical edge dispersion (pure glass, zero neon)
            float3 tintShift = float3(
                0.025 * smoothstep(0.1, 1.0, -uv.x) * fresnel,
                0.015 * fresnel,
                0.032 * smoothstep(0.1, 1.0, uv.x) * fresnel
            );

            float3 refractedTrack = uTrackColor.rgb * (uDark > 0.5 ? 1.18 : 1.08) + float3(0.08);
            float3 glassCol = mix(refractedTrack, float3(1.0), 0.24 + 0.58 * fresnel);
            glassCol += float3(1.0) * topSpec * 0.42;
            glassCol += uTrackColor.rgb * bottomCaustic * 0.24;
            glassCol += tintShift;
            glassCol = clamp(glassCol, float3(0.0), float3(1.0));

            float glassAlpha = mix(0.62, 0.97, fresnel);
            float3 finalCol = mix(solidCol, glassCol, uGlass);
            float finalAlpha = mix(1.0, glassAlpha, uGlass) * aa;

            return half4(finalCol * finalAlpha, finalAlpha);
        }
    """

    class SwitchState {
        var initialized = false
        var lastChecked = false
        var thumbProgress = 0f
        var glassAmount = 0f
        var isTouching = false
        var isDragging = false
        var downX = 0f
        var dragProgress: Float? = null
        var attachTime = 0L

        var thumbAnimator: ValueAnimator? = null
        var glassAnimator: ValueAnimator? = null
        var releaseRunnable: Runnable? = null

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val innerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        val trackRect = RectF()
        val thumbRect = RectF()
        val shadowRect = RectF()
        var runtimeShader: Any? = null
        var shaderInitTried = false
    }

    fun getState(view: View): SwitchState {
        return synchronized(states) {
            states.getOrPut(view) { SwitchState() }
        }
    }

    fun onAttached(view: CompoundButton) {
        val st = getState(view)
        st.attachTime = SystemClock.uptimeMillis()
        st.thumbProgress = if (view.isChecked) 1f else 0f
        st.lastChecked = view.isChecked
        st.glassAmount = 0f
        st.initialized = true
    }

    fun onCheckedChanged(view: CompoundButton) {
        val st = getState(view)
        val target = if (view.isChecked) 1f else 0f
        if (!st.initialized) {
            st.initialized = true
            st.lastChecked = view.isChecked
            st.thumbProgress = target
            view.invalidate()
            return
        }
        if (st.lastChecked == view.isChecked && st.dragProgress == null) return
        st.lastChecked = view.isChecked

        val recentlyAttached = (SystemClock.uptimeMillis() - st.attachTime) < 220L
        if (!view.isAttachedToWindow || !view.isLaidOut || recentlyAttached) {
            st.thumbAnimator?.cancel()
            st.thumbProgress = target
            st.glassAmount = 0f
            view.invalidate()
            return
        }

        animateThumb(view, st, target)
        if (!st.isTouching) {
            pulseGlass(view, st)
        }
    }

    fun onTouch(view: CompoundButton, event: MotionEvent) {
        val st = getState(view)
        if (!view.isEnabled) return
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                st.releaseRunnable?.let { view.removeCallbacks(it) }
                st.isTouching = true
                st.isDragging = false
                st.downX = event.x
                st.dragProgress = null
                animateGlass(view, st, 1f, 130L)
            }
            MotionEvent.ACTION_MOVE -> {
                if (st.isTouching) {
                    if (!st.isDragging && abs(event.x - st.downX) > slop * 0.35f) {
                        st.isDragging = true
                    }
                    if (st.isDragging && view.width > 0) {
                        val w = view.width.toFloat()
                        val pad = w * 0.18f
                        val p = ((event.x - pad) / max(1f, w - pad * 2f)).coerceIn(0f, 1f)
                        val isRtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
                        st.dragProgress = if (isRtl) 1f - p else p
                        view.invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                st.isTouching = false
                st.isDragging = false
                st.dragProgress = null
                val r = Runnable {
                    if (!st.isTouching) {
                        animateGlass(view, st, 0f, 220L)
                    }
                }
                st.releaseRunnable = r
                view.postDelayed(r, 110L)
                view.invalidate()
            }
        }
    }

    private fun animateThumb(view: View, st: SwitchState, target: Float) {
        st.thumbAnimator?.cancel()
        st.thumbAnimator = ValueAnimator.ofFloat(st.thumbProgress, target).apply {
            duration = 260L
            interpolator = OvershootInterpolator(0.85f)
            addUpdateListener { anim ->
                st.thumbProgress = (anim.animatedValue as Float).coerceIn(-0.04f, 1.04f)
                view.invalidate()
            }
            start()
        }
    }

    private fun animateGlass(view: View, st: SwitchState, target: Float, dur: Long) {
        st.glassAnimator?.cancel()
        st.glassAnimator = ValueAnimator.ofFloat(st.glassAmount, target).apply {
            duration = dur
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                st.glassAmount = (anim.animatedValue as Float).coerceIn(0f, 1f)
                view.invalidate()
            }
            start()
        }
    }

    private fun pulseGlass(view: View, st: SwitchState) {
        st.releaseRunnable?.let { view.removeCallbacks(it) }
        animateGlass(view, st, 1f, 110L)
        val r = Runnable {
            if (!st.isTouching) {
                animateGlass(view, st, 0f, 230L)
            }
        }
        st.releaseRunnable = r
        view.postDelayed(r, 150L)
    }

    fun draw(view: CompoundButton, canvas: Canvas) {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 4f || h <= 4f) return

        val st = getState(view)
        if (!st.initialized) {
            st.initialized = true
            st.lastChecked = view.isChecked
            st.thumbProgress = if (view.isChecked) 1f else 0f
        } else if (st.thumbAnimator?.isRunning != true && st.dragProgress == null) {
            val expected = if (view.isChecked) 1f else 0f
            if (abs(st.thumbProgress - expected) > 0.01f) {
                st.thumbProgress = expected
                st.lastChecked = view.isChecked
            }
        }

        val isDark = (view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isRtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val progress = (st.dragProgress ?: st.thumbProgress).coerceIn(0f, 1f)
        val visualProgress = if (isRtl) 1f - progress else progress
        val glass = st.glassAmount.coerceIn(0f, 1f)

        val saveCount = if (!view.isEnabled) {
            canvas.saveLayerAlpha(0f, 0f, w, h, 118)
        } else {
            canvas.save()
        }

        // Proportions calibrated for iOS 26/27 pill switch inside 135x89 HyperOS bounds
        val trackW = min(w * 0.94f, h * 1.66f)
        val trackH = min(h * 0.84f, trackW / 1.72f)
        val trackLeft = (w - trackW) * 0.5f
        val trackTop = (h - trackH) * 0.5f
        val trackRadius = trackH * 0.5f
        st.trackRect.set(trackLeft, trackTop, trackLeft + trackW, trackTop + trackH)

        // Authentic Apple iOS Green (#34C759 light / #30D158 dark)
        val offColor = if (isDark) Color.parseColor("#39393D") else Color.parseColor("#E5E5EA")
        val onColorTop = if (isDark) Color.parseColor("#28BD4F") else Color.parseColor("#2BBC50")
        val onColorBot = if (isDark) Color.parseColor("#30D158") else Color.parseColor("#34C759")
        val currentTop = argbEvaluator.evaluate(progress, offColor, onColorTop) as Int
        val currentBot = argbEvaluator.evaluate(progress, offColor, onColorBot) as Int

        st.trackPaint.shader = LinearGradient(
            trackLeft, trackTop, trackLeft, trackTop + trackH,
            currentTop, currentBot, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(st.trackRect, trackRadius, trackRadius, st.trackPaint)

        // Subtle recessed track inner stroke
        st.innerShadowPaint.strokeWidth = max(1f, trackH * 0.025f)
        st.innerShadowPaint.color = if (isDark) Color.argb(38, 255, 255, 255) else Color.argb(24, 0, 0, 0)
        canvas.drawRoundRect(st.trackRect, trackRadius, trackRadius, st.innerShadowPaint)

        // iOS 26/27 Elongated Pill Thumb that expands into Liquid Glass when active
        val inset = trackH * 0.085f
        val restH = trackH - inset * 2f
        val restW = restH * 1.44f

        val thumbH = restH * (1f + 0.16f * glass)
        val thumbW = restW * (1f + 0.13f * glass)
        val travel = max(0f, (trackW - inset * 2f) - restW)
        val restCenterX = trackLeft + inset + restW * 0.5f + travel * visualProgress
        val clampedCenterX = restCenterX.coerceIn(
            thumbW * 0.5f + 1.5f,
            w - thumbW * 0.5f - 1.5f
        )
        val centerY = h * 0.5f

        val thumbLeft = clampedCenterX - thumbW * 0.5f
        val thumbTop = centerY - thumbH * 0.5f
        val thumbRadius = thumbH * 0.5f
        st.thumbRect.set(thumbLeft, thumbTop, thumbLeft + thumbW, thumbTop + thumbH)

        // Soft physical elevation shadow
        val shadowOffsetY = trackH * (0.045f + 0.025f * glass)
        st.shadowRect.set(
            thumbLeft - 1f,
            thumbTop + shadowOffsetY,
            thumbLeft + thumbW + 1f,
            thumbTop + thumbH + shadowOffsetY
        )
        st.shadowPaint.color = Color.argb(if (isDark) 78 else 46, 0, 0, 0)
        canvas.drawRoundRect(st.shadowRect, thumbRadius, thumbRadius, st.shadowPaint)

        // Render thumb via AGSL RuntimeShader (Android 13-17) with safe Canvas fallback
        var drewShader = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                if (!st.shaderInitTried) {
                    st.shaderInitTried = true
                    st.runtimeShader = RuntimeShader(AGSL_LIQUID_GLASS)
                }
                val rs = st.runtimeShader as? RuntimeShader
                if (rs != null) {
                    rs.setFloatUniform("uOrigin", thumbLeft, thumbTop)
                    rs.setFloatUniform("uSize", thumbW, thumbH)
                    rs.setFloatUniform(
                        "uTrackColor",
                        Color.red(currentBot) / 255f,
                        Color.green(currentBot) / 255f,
                        Color.blue(currentBot) / 255f,
                        1f
                    )
                    rs.setFloatUniform("uGlass", glass)
                    rs.setFloatUniform("uDark", if (isDark) 1f else 0f)
                    st.thumbPaint.shader = rs
                    canvas.drawRoundRect(st.thumbRect, thumbRadius, thumbRadius, st.thumbPaint)
                    drewShader = true
                }
            } catch (_: Throwable) {
                st.runtimeShader = null
            }
        }

        if (!drewShader) {
            st.thumbPaint.shader = null
            val alpha = (255f * (1f - 0.62f * glass)).toInt().coerceIn(70, 255)
            st.thumbPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawRoundRect(st.thumbRect, thumbRadius, thumbRadius, st.thumbPaint)
        }

        // Crisp Fresnel Specular Glass Rim when active/pressed
        if (glass > 0.04f) {
            val rimAlphaTop = (235f * glass).toInt().coerceIn(0, 255)
            val rimAlphaMid = (85f * glass).toInt().coerceIn(0, 255)
            val rimAlphaBot = (175f * glass).toInt().coerceIn(0, 255)
            st.rimPaint.strokeWidth = max(1.6f, trackH * 0.032f)
            st.rimPaint.shader = LinearGradient(
                thumbLeft, thumbTop, thumbLeft + thumbW * 0.35f, thumbTop + thumbH,
                intArrayOf(
                    Color.argb(rimAlphaTop, 255, 255, 255),
                    Color.argb(rimAlphaMid, 255, 255, 255),
                    Color.argb(rimAlphaBot, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(st.thumbRect, thumbRadius, thumbRadius, st.rimPaint)
        }

        canvas.restoreToCount(saveCount)
    }
}
