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

    // True iOS 26.5 / iOS 27 Beta 2 Crystal-Clear Liquid Glass lens shader
    private const val AGSL_LIQUID_GLASS = """
        uniform float2 uThumbOrigin;
        uniform float2 uThumbSize;
        uniform float2 uTrackOrigin;
        uniform float2 uTrackSize;
        uniform float4 uTrackColor;
        uniform float uGlass;
        uniform float uDark;

        float sdCapsule(float2 p, float2 halfSize) {
            float r = min(halfSize.x, halfSize.y);
            float2 q = abs(p) - (halfSize - float2(r));
            return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
        }

        float trackMask(float2 pos) {
            float2 tHalf = max(uTrackSize * 0.5, float2(1.0));
            float2 tCenter = uTrackOrigin + tHalf;
            float d = sdCapsule(pos - tCenter, tHalf);
            return 1.0 - smoothstep(-1.0, 1.0, d);
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = max(uThumbSize * 0.5, float2(1.0));
            float2 center = uThumbOrigin + halfSize;
            float r = min(halfSize.x, halfSize.y);
            float2 p = fragCoord - center;

            float d = sdCapsule(p, halfSize);
            if (d > 1.2) return half4(0.0);
            float aa = 1.0 - smoothstep(-0.85, 0.85, d);

            float2 uv = p / halfSize;

            // Resting solid white capsule (iOS 26/27)
            float3 solidCol = mix(
                float3(1.0, 1.0, 1.0),
                float3(0.96, 0.97, 0.985),
                clamp((uv.y + 1.0) * 0.5, 0.0, 1.0)
            );

            // Analytical bevel normal for optical refraction
            float2 grad = float2(
                sdCapsule(p + float2(1.0, 0.0), halfSize) - sdCapsule(p - float2(1.0, 0.0), halfSize),
                sdCapsule(p + float2(0.0, 1.0), halfSize) - sdCapsule(p - float2(0.0, 1.0), halfSize)
            );
            float2 n = grad / max(length(grad), 0.001);

            // Curved outer glass bevel band (~34% of radius)
            float rimWidth = max(r * 0.34, 2.0);
            float bevel = clamp(1.0 + d / rimWidth, 0.0, 1.0);
            float bevelCurve = pow(bevel, 1.85);
            float outerEdge = smoothstep(0.62, 1.0, bevel);

            // Real inward ray-bending refraction of the green/gray track + subtle chromatic split
            float refractDist = r * 0.56 * bevelCurve;
            float mR = trackMask(fragCoord - n * (refractDist * 0.90));
            float mG = trackMask(fragCoord - n * refractDist);
            float mB = trackMask(fragCoord - n * (refractDist * 1.10));
            float mAvg = (mR + mG + mB) * 0.3333;

            // Refracted track color trapped inside the curved glass rim
            float3 trackVivid = clamp(uTrackColor.rgb * (uDark > 0.5 ? 1.18 : 1.06), float3(0.0), float3(1.0));
            float3 refractedRim = float3(
                trackVivid.r * mR,
                trackVivid.g * mG,
                trackVivid.b * mB
            );

            // Glossy top & bottom optical specular reflections
            float topSpec = smoothstep(0.20, -0.95, n.y) * smoothstep(0.15, 0.88, bevel);
            float botSpec = smoothstep(-0.20, 0.95, n.y) * smoothstep(0.35, 0.96, bevel);
            float sideSpec = smoothstep(0.35, 0.98, abs(n.x)) * smoothstep(0.45, 0.96, bevel);

            // Crystal-clear glass interior + vivid refracted rim + glossy Fresnel sheen
            float rimStrength = smoothstep(0.22, 0.95, bevel) * mAvg;
            float3 neutralRim = uDark > 0.5 ? float3(0.88, 0.91, 0.96) : float3(0.18, 0.22, 0.26);
            float3 glassCol = mix(neutralRim, refractedRim, clamp(mAvg * 1.15, 0.0, 1.0));

            // Add crisp white specular shine on curved bevel
            glassCol = mix(glassCol, float3(1.0), clamp(topSpec * 0.72 + botSpec * 0.38 + sideSpec * 0.35, 0.0, 0.88));
            // Subtle glossy surface sheen across top curve
            float topGloss = smoothstep(0.0, -0.95, uv.y) * (1.0 - bevel) * 0.16;
            glassCol = clamp(glassCol + float3(topGloss), float3(0.0), float3(1.0));

            // Crystal clear center (~0.06 alpha) -> strong refractive rim (~0.92 alpha)
            float centerAlpha = uDark > 0.5 ? 0.07 : 0.05;
            float rimAlpha = clamp(
                rimStrength * 0.88 +
                outerEdge * (uDark > 0.5 ? 0.78 : 0.42) +
                topSpec * 0.65 +
                botSpec * 0.40 +
                topGloss,
                0.0, 0.96
            );
            float glassAlpha = max(centerAlpha, rimAlpha);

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
                animateGlass(view, st, 1f, 150L, overshoot = true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (st.isTouching) {
                    if (!st.isDragging && abs(event.x - st.downX) > slop * 0.3f) {
                        st.isDragging = true
                    }
                    if (st.isDragging && view.width > 0) {
                        val w = view.width.toFloat()
                        val pad = w * 0.20f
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
                        animateGlass(view, st, 0f, 260L, overshoot = false)
                    }
                }
                st.releaseRunnable = r
                view.postDelayed(r, 170L)
                view.invalidate()
            }
        }
    }

    private fun animateThumb(view: View, st: SwitchState, target: Float) {
        st.thumbAnimator?.cancel()
        st.thumbAnimator = ValueAnimator.ofFloat(st.thumbProgress, target).apply {
            duration = 340L
            interpolator = OvershootInterpolator(1.05f)
            addUpdateListener { anim ->
                st.thumbProgress = (anim.animatedValue as Float).coerceIn(-0.04f, 1.04f)
                view.invalidate()
            }
            start()
        }
    }

    private fun animateGlass(view: View, st: SwitchState, target: Float, dur: Long, overshoot: Boolean) {
        st.glassAnimator?.cancel()
        st.glassAnimator = ValueAnimator.ofFloat(st.glassAmount, target).apply {
            duration = dur
            interpolator = if (overshoot) OvershootInterpolator(0.95f) else DecelerateInterpolator(1.7f)
            addUpdateListener { anim ->
                st.glassAmount = (anim.animatedValue as Float).coerceIn(0f, 1.08f)
                view.invalidate()
            }
            start()
        }
    }

    private fun pulseGlass(view: View, st: SwitchState) {
        st.releaseRunnable?.let { view.removeCallbacks(it) }
        animateGlass(view, st, 1f, 140L, overshoot = true)
        val r = Runnable {
            if (!st.isTouching) {
                animateGlass(view, st, 0f, 260L, overshoot = false)
            }
        }
        st.releaseRunnable = r
        view.postDelayed(r, 230L)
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
        val glassRaw = st.glassAmount.coerceIn(0f, 1.08f)
        val glass = glassRaw.coerceIn(0f, 1f)

        val saveCount = if (!view.isEnabled) {
            canvas.saveLayerAlpha(0f, 0f, w, h, 118)
        } else {
            canvas.save()
        }

        // Sleek iOS 26/27 track proportions (~2.05:1) leaving genuine overhang room for the expanding glass lens
        val trackW = min(w * 0.85f, h * 1.48f)
        val trackH = min(h * 0.62f, trackW / 2.02f)
        val trackLeft = (w - trackW) * 0.5f
        val trackTop = (h - trackH) * 0.5f
        val trackRadius = trackH * 0.5f
        st.trackRect.set(trackLeft, trackTop, trackLeft + trackW, trackTop + trackH)

        // Authentic Apple iOS Green (#2FD158 / #34C759)
        val offColor = if (isDark) Color.parseColor("#39393D") else Color.parseColor("#E5E5EA")
        val onColorTop = if (isDark) Color.parseColor("#24C44E") else Color.parseColor("#26C24E")
        val onColorBot = if (isDark) Color.parseColor("#30D158") else Color.parseColor("#34C759")
        val currentTop = argbEvaluator.evaluate(progress, offColor, onColorTop) as Int
        val currentBot = argbEvaluator.evaluate(progress, offColor, onColorBot) as Int

        st.trackPaint.shader = LinearGradient(
            trackLeft, trackTop, trackLeft, trackTop + trackH,
            currentTop, currentBot, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(st.trackRect, trackRadius, trackRadius, st.trackPaint)

        // Subtle inner edge definition on OFF track
        if (progress < 0.5f) {
            st.innerShadowPaint.strokeWidth = max(1f, trackH * 0.028f)
            st.innerShadowPaint.color = if (isDark) Color.argb(36, 255, 255, 255) else Color.argb(22, 0, 0, 0)
            canvas.drawRoundRect(st.trackRect, trackRadius, trackRadius, st.innerShadowPaint)
        }

        // Resting iOS 26/27 wide white pill -> Dramatic expanding Crystal Liquid Glass lens (+42% height, +34% width)
        val inset = trackH * 0.075f
        val restH = trackH - inset * 2f
        val restW = restH * 1.46f

        val thumbH = min(h * 0.90f, restH * (1f + 0.52f * glassRaw))
        val thumbW = min(w * 0.72f, restW * (1f + 0.34f * glassRaw))
        val travel = max(0f, (trackW - inset * 2f) - restW)
        val restCenterX = trackLeft + inset + restW * 0.5f + travel * visualProgress

        // Slightly shift outward when expanded so the rounded end of the green track sits visibly inside the glass lens
        val overhangShift = (visualProgress - 0.5f) * 2f * (trackW * 0.055f) * glass
        val clampedCenterX = (restCenterX + overhangShift).coerceIn(
            thumbW * 0.5f + 1.5f,
            w - thumbW * 0.5f - 1.5f
        )
        val centerY = h * 0.5f

        val thumbLeft = clampedCenterX - thumbW * 0.5f
        val thumbTop = centerY - thumbH * 0.5f
        val thumbRadius = thumbH * 0.5f
        st.thumbRect.set(thumbLeft, thumbTop, thumbLeft + thumbW, thumbTop + thumbH)

        // Soft ambient elevation shadow
        val shadowOffsetY = trackH * (0.05f + 0.04f * glass)
        st.shadowRect.set(
            thumbLeft - 1.2f,
            thumbTop + shadowOffsetY,
            thumbLeft + thumbW + 1.2f,
            thumbTop + thumbH + shadowOffsetY
        )
        val shadowAlpha = if (isDark) (76 - 24 * glass).toInt() else (44 - 16 * glass).toInt()
        st.shadowPaint.color = Color.argb(shadowAlpha.coerceIn(14, 90), 0, 0, 0)
        canvas.drawRoundRect(st.shadowRect, thumbRadius, thumbRadius, st.shadowPaint)

        // Render Crystal-Clear Liquid Glass Lens via AGSL RuntimeShader
        var drewShader = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                if (!st.shaderInitTried) {
                    st.shaderInitTried = true
                    st.runtimeShader = RuntimeShader(AGSL_LIQUID_GLASS)
                }
                val rs = st.runtimeShader as? RuntimeShader
                if (rs != null) {
                    rs.setFloatUniform("uThumbOrigin", thumbLeft, thumbTop)
                    rs.setFloatUniform("uThumbSize", thumbW, thumbH)
                    rs.setFloatUniform("uTrackOrigin", trackLeft, trackTop)
                    rs.setFloatUniform("uTrackSize", trackW, trackH)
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
            val alpha = (255f * (1f - 0.88f * glass)).toInt().coerceIn(24, 255)
            st.thumbPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawRoundRect(st.thumbRect, thumbRadius, thumbRadius, st.thumbPaint)
        }

        // Ultra-crisp specular outer glass rim
        if (glass > 0.04f) {
            val rimAlphaTop = (230f * glass).toInt().coerceIn(0, 255)
            val rimAlphaMid = (55f * glass).toInt().coerceIn(0, 255)
            val rimAlphaBot = (195f * glass).toInt().coerceIn(0, 255)
            st.rimPaint.strokeWidth = max(1.6f, trackH * 0.036f)
            st.rimPaint.shader = LinearGradient(
                thumbLeft, thumbTop, thumbLeft + thumbW * 0.25f, thumbTop + thumbH,
                intArrayOf(
                    Color.argb(rimAlphaTop, 255, 255, 255),
                    Color.argb(rimAlphaMid, 255, 255, 255),
                    Color.argb(rimAlphaBot, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(st.thumbRect, thumbRadius, thumbRadius, st.rimPaint)
        }

        canvas.restoreToCount(saveCount)
    }
}
