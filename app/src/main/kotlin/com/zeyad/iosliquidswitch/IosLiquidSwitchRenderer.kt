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
import android.view.ViewGroup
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

    // Authentic iOS 26.5 / iOS 27 Beta 2 Quarter-Circle Optical Refraction + Double-Fold Rim + Dispersion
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
            return 1.0 - smoothstep(-1.1, 1.1, d);
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = max(uThumbSize * 0.5, float2(1.0));
            float2 center = uThumbOrigin + halfSize;
            float r = min(halfSize.x, halfSize.y);
            float2 p = fragCoord - center;

            float d = sdCapsule(p, halfSize);
            if (d > 1.2) return half4(0.0);
            float aa = 1.0 - smoothstep(-0.9, 0.9, d);

            float2 uv = p / halfSize;

            // Resting pure Apple white pill
            float3 solidCol = mix(
                float3(1.0, 1.0, 1.0),
                float3(0.955, 0.965, 0.98),
                clamp((uv.y + 1.0) * 0.5, 0.0, 1.0)
            );

            // Analytical bevel surface normal
            float2 grad = float2(
                sdCapsule(p + float2(1.0, 0.0), halfSize) - sdCapsule(p - float2(1.0, 0.0), halfSize),
                sdCapsule(p + float2(0.0, 1.0), halfSize) - sdCapsule(p - float2(0.0, 1.0), halfSize)
            );
            float2 n = grad / max(length(grad), 0.001);

            // Quarter-circle iOS 27 bevel profile (steep refractive fold packed into outer rim)
            float rimWidth = max(r * 0.38, 2.5);
            float bevel = clamp(1.0 + d / rimWidth, 0.0, 1.0);
            float quarterCircle = 1.0 - sqrt(max(0.0, 1.0 - bevel * bevel));
            float steepFold = pow(quarterCircle, 1.25);

            // Strong inward ray bend (>1x rimWidth creates the signature iOS 27 mirrored/folded green ring!)
            float refractDist = r * 0.96 * steepFold;
            float mR = trackMask(fragCoord - n * (refractDist * 0.84));
            float mG = trackMask(fragCoord - n * refractDist);
            float mB = trackMask(fragCoord - n * (refractDist * 1.18));
            float mAvg = (mR + mG + mB) * 0.3333;

            float3 vividTrack = clamp(uTrackColor.rgb * (uDark > 0.5 ? 1.24 : 1.08), float3(0.0), float3(1.0));
            float3 refractedBand = float3(
                vividTrack.r * mR,
                vividTrack.g * mG,
                vividTrack.b * mB
            );

            float contourLine = smoothstep(0.74, 0.97, bevel) * (1.0 - smoothstep(0.97, 1.0, bevel));
            float innerBevelShadow = smoothstep(0.18, 0.72, bevel) * (1.0 - smoothstep(0.72, 0.95, bevel));

            float topGlint = smoothstep(0.12, -0.95, n.y) * smoothstep(0.18, 0.90, bevel);
            float botGlint = smoothstep(-0.18, 0.95, n.y) * smoothstep(0.40, 0.96, bevel);
            float sideGlint = smoothstep(0.45, 0.98, abs(n.x)) * smoothstep(0.45, 0.96, bevel);

            float3 neutralGlass = uDark > 0.5 ? float3(0.90, 0.94, 0.99) : float3(0.14, 0.18, 0.22);
            float3 glassCol = mix(neutralGlass, refractedBand, clamp(mAvg * 1.28, 0.0, 1.0));

            if (uDark < 0.5) {
                glassCol = mix(glassCol, float3(0.06, 0.14, 0.09), contourLine * (0.34 + 0.25 * mAvg));
                glassCol = mix(glassCol, float3(0.12, 0.22, 0.16), innerBevelShadow * 0.18);
            } else {
                glassCol = mix(glassCol, float3(1.0), contourLine * 0.42);
            }

            glassCol = mix(glassCol, float3(1.0), clamp(topGlint * 0.82 + botGlint * 0.45 + sideGlint * 0.38, 0.0, 0.92));

            float faceGloss = smoothstep(0.15, -0.95, uv.y) * (1.0 - bevel) * (uDark > 0.5 ? 0.14 : 0.18);
            glassCol = clamp(glassCol + float3(faceGloss), float3(0.0), float3(1.0));

            float centerAlpha = uDark > 0.5 ? 0.05 : 0.035;
            float rimAlpha = clamp(
                smoothstep(0.15, 0.92, bevel) * mAvg * 0.94 +
                contourLine * (uDark > 0.5 ? 0.84 : 0.56) +
                innerBevelShadow * (uDark > 0.5 ? 0.24 : 0.18) +
                topGlint * 0.72 +
                botGlint * 0.44 +
                faceGloss,
                0.0, 0.97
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
        var prevProgress = 0f
        var velocity = 0f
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
        val innerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val trackRect = RectF()
        val thumbRect = RectF()
        val shadowRect = RectF()
        var runtimeShader: Any? = null
        var shaderInitTried = false
    }

    fun getState(view: View): SwitchState = synchronized(states) {
        states.getOrPut(view) { SwitchState() }
    }

    private fun disableParentClipping(view: View) {
        try {
            var p = view.parent
            var depth = 0
            while (p is ViewGroup && depth < 3) {
                if (p.clipChildren) p.clipChildren = false
                if (p.clipToPadding) p.clipToPadding = false
                p = p.parent
                depth++
            }
        } catch (_: Throwable) {}
    }

    fun onAttached(view: CompoundButton) {
        disableParentClipping(view)
        val st = getState(view)
        st.attachTime = SystemClock.uptimeMillis()
        st.thumbProgress = if (view.isChecked) 1f else 0f
        st.prevProgress = st.thumbProgress
        st.lastChecked = view.isChecked
        st.glassAmount = 0f
        st.velocity = 0f
        st.initialized = true
    }

    fun onCheckedChanged(view: CompoundButton) {
        val st = getState(view)
        val target = if (view.isChecked) 1f else 0f
        if (!st.initialized) {
            st.initialized = true
            st.lastChecked = view.isChecked
            st.thumbProgress = target
            st.prevProgress = target
            view.invalidate()
            return
        }
        if (st.lastChecked == view.isChecked && st.dragProgress == null) return
        st.lastChecked = view.isChecked

        val recentlyAttached = (SystemClock.uptimeMillis() - st.attachTime) < 220L
        if (!view.isAttachedToWindow || !view.isLaidOut || recentlyAttached) {
            st.thumbAnimator?.cancel()
            st.thumbProgress = target
            st.prevProgress = target
            st.velocity = 0f
            st.glassAmount = 0f
            view.invalidate()
            return
        }

        disableParentClipping(view)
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
                disableParentClipping(view)
                st.releaseRunnable?.let { view.removeCallbacks(it) }
                st.isTouching = true
                st.isDragging = false
                st.downX = event.x
                st.dragProgress = null
                animateGlass(view, st, 1f, 130L, overshoot = true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (st.isTouching) {
                    if (!st.isDragging && abs(event.x - st.downX) > slop * 0.25f) {
                        st.isDragging = true
                    }
                    if (st.isDragging && view.width > 0) {
                        val w = view.width.toFloat()
                        val pad = w * 0.14f
                        val p = ((event.x - pad) / max(1f, w - pad * 2f)).coerceIn(0f, 1f)
                        val isRtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
                        val nextP = if (isRtl) 1f - p else p
                        st.velocity = ((nextP - (st.dragProgress ?: st.thumbProgress)) * 6f).coerceIn(-1f, 1f)
                        st.dragProgress = nextP
                        view.invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                st.isTouching = false
                st.isDragging = false
                st.dragProgress = null
                st.velocity = 0f
                val r = Runnable {
                    if (!st.isTouching) {
                        animateGlass(view, st, 0f, 270L, overshoot = false)
                    }
                }
                st.releaseRunnable = r
                view.postDelayed(r, 180L)
                view.invalidate()
            }
        }
    }

    private fun animateThumb(view: View, st: SwitchState, target: Float) {
        st.thumbAnimator?.cancel()
        st.thumbAnimator = ValueAnimator.ofFloat(st.thumbProgress, target).apply {
            duration = 360L
            interpolator = OvershootInterpolator(1.15f)
            addUpdateListener { anim ->
                val v = (anim.animatedValue as Float).coerceIn(-0.05f, 1.05f)
                st.velocity = ((v - st.prevProgress) * 9f).coerceIn(-1f, 1f)
                st.prevProgress = v
                st.thumbProgress = v
                view.invalidate()
            }
            start()
        }
    }

    private fun animateGlass(view: View, st: SwitchState, target: Float, dur: Long, overshoot: Boolean) {
        st.glassAnimator?.cancel()
        st.glassAnimator = ValueAnimator.ofFloat(st.glassAmount, target).apply {
            duration = dur
            interpolator = if (overshoot) OvershootInterpolator(1.1f) else DecelerateInterpolator(1.7f)
            addUpdateListener { anim ->
                st.glassAmount = (anim.animatedValue as Float).coerceIn(0f, 1.10f)
                view.invalidate()
            }
            start()
        }
    }

    private fun pulseGlass(view: View, st: SwitchState) {
        st.releaseRunnable?.let { view.removeCallbacks(it) }
        animateGlass(view, st, 1f, 130L, overshoot = true)
        val r = Runnable {
            if (!st.isTouching) {
                animateGlass(view, st, 0f, 270L, overshoot = false)
            }
        }
        st.releaseRunnable = r
        view.postDelayed(r, 260L)
    }

    fun draw(view: CompoundButton, canvas: Canvas) {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 4f || h <= 4f) return

        val st = getState(view)
        if (!st.initialized) {
            disableParentClipping(view)
            st.initialized = true
            st.lastChecked = view.isChecked
            st.thumbProgress = if (view.isChecked) 1f else 0f
            st.prevProgress = st.thumbProgress
        } else if (st.thumbAnimator?.isRunning != true && st.dragProgress == null) {
            val expected = if (view.isChecked) 1f else 0f
            if (abs(st.thumbProgress - expected) > 0.01f) {
                st.thumbProgress = expected
                st.prevProgress = expected
                st.lastChecked = view.isChecked
            }
            st.velocity *= 0.7f
        }

        val d = view.resources.displayMetrics.density
        val isDark = (view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isRtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val progress = (st.dragProgress ?: st.thumbProgress).coerceIn(0f, 1f)
        val visualProgress = if (isRtl) 1f - progress else progress
        val glassRaw = st.glassAmount.coerceIn(0f, 1.10f)
        val glass = glassRaw.coerceIn(0f, 1f)
        val speed = abs(st.velocity).coerceIn(0f, 1f)

        val saveCount = if (!view.isEnabled) {
            canvas.saveLayerAlpha(-24f * d, -24f * d, w + 24f * d, h + 24f * d, 118)
        } else {
            canvas.save()
        }

        // Strictly inside [0..w, 0..h] so left/right rounded tips NEVER clip, with full vertical overhang room!
        val trackW = min(w * 0.88f, h * 1.62f)
        val trackH = min(h * 0.64f, trackW / 2.02f)
        val trackLeft = (w - trackW) * 0.5f
        val trackTop = (h - trackH) * 0.5f
        val trackRadius = trackH * 0.5f
        st.trackRect.set(trackLeft, trackTop, trackLeft + trackW, trackTop + trackH)

        val offColor = if (isDark) Color.parseColor("#39393D") else Color.parseColor("#E5E5EA")
        val onColorTop = if (isDark) Color.parseColor("#24C64E") else Color.parseColor("#26C44E")
        val onColorBot = if (isDark) Color.parseColor("#30D158") else Color.parseColor("#34C759")
        val currentTop = argbEvaluator.evaluate(progress, offColor, onColorTop) as Int
        val currentBot = argbEvaluator.evaluate(progress, offColor, onColorBot) as Int

        st.trackPaint.shader = LinearGradient(
            trackLeft, trackTop, trackLeft, trackTop + trackH,
            currentTop, currentBot, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(st.trackRect, trackRadius, trackRadius, st.trackPaint)

        if (progress < 0.5f) {
            st.innerShadowPaint.strokeWidth = max(1f, 0.8f * d)
            st.innerShadowPaint.color = if (isDark) Color.argb(38, 255, 255, 255) else Color.argb(24, 0, 0, 0)
            canvas.drawRoundRect(st.trackRect, trackRadius, trackRadius, st.innerShadowPaint)
        }

        val inset = trackH * 0.072f
        val restH = trackH - inset * 2f
        val restW = restH * 1.56f

        val jellyStretchX = 1f + speed * 0.12f * glass
        val jellySquashY = 1f - speed * 0.05f * glass

        val thumbH = min(h - 4f, restH * (1f + 0.54f * glassRaw) * jellySquashY)
        val thumbW = min(w - 4f, restW * (1f + 0.34f * glassRaw) * jellyStretchX)

        val travel = max(0f, (trackW - inset * 2f) - restW)
        val restCenterX = trackLeft + inset + restW * 0.5f + travel * visualProgress

        val overhangShift = (visualProgress - 0.5f) * 2f * (trackW * 0.065f) * glass
        val centerX = (restCenterX + overhangShift).coerceIn(thumbW * 0.5f + 2f, w - thumbW * 0.5f - 2f)
        val centerY = h * 0.5f

        val thumbLeft = centerX - thumbW * 0.5f
        val thumbTop = centerY - thumbH * 0.5f
        val thumbRadius = thumbH * 0.5f
        st.thumbRect.set(thumbLeft, thumbTop, thumbLeft + thumbW, thumbTop + thumbH)

        val shadowOffsetY = trackH * (0.06f + 0.05f * glass)
        st.shadowRect.set(
            thumbLeft - 1.5f,
            thumbTop + shadowOffsetY,
            thumbLeft + thumbW + 1.5f,
            thumbTop + thumbH + shadowOffsetY
        )
        val shadowAlpha = if (isDark) (82 - 30 * glass).toInt() else (48 - 18 * glass).toInt()
        st.shadowPaint.color = Color.argb(shadowAlpha.coerceIn(14, 92), 0, 0, 0)
        canvas.drawRoundRect(st.shadowRect, thumbRadius, thumbRadius, st.shadowPaint)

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
            val alpha = (255f * (1f - 0.90f * glass)).toInt().coerceIn(22, 255)
            st.thumbPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawRoundRect(st.thumbRect, thumbRadius, thumbRadius, st.thumbPaint)
        }

        if (glass > 0.04f) {
            val rimAlphaTop = (240f * glass).toInt().coerceIn(0, 255)
            val rimAlphaMid = (45f * glass).toInt().coerceIn(0, 255)
            val rimAlphaBot = (205f * glass).toInt().coerceIn(0, 255)
            st.rimPaint.strokeWidth = max(1.6f, 1.15f * d)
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
