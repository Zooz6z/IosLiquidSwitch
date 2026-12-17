package com.zeyad.iosliquidswitch

import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.SeekBar
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object IosLiquidSliderRenderer {

    private val states = WeakHashMap<View, SliderState>()

    // Authentic iOS 27 Quarter-Circle Optical Refraction for Slider Lens (refracts both blue fill & gray track!)
    private const val AGSL_SLIDER_GLASS = """
        uniform float2 uThumbOrigin;
        uniform float2 uThumbSize;
        uniform float2 uTrackOrigin;
        uniform float2 uTrackSize;
        uniform float uSplitX;
        uniform float uRtl;
        uniform float4 uAccentColor;
        uniform float4 uInactiveColor;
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

        float3 sampleTrackColor(float2 pos) {
            float isFilled = uRtl > 0.5 ? step(uSplitX, pos.x) : step(pos.x, uSplitX);
            return mix(uInactiveColor.rgb, uAccentColor.rgb, isFilled);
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

            float3 solidCol = mix(
                float3(1.0, 1.0, 1.0),
                float3(0.955, 0.965, 0.98),
                clamp((uv.y + 1.0) * 0.5, 0.0, 1.0)
            );

            float2 grad = float2(
                sdCapsule(p + float2(1.0, 0.0), halfSize) - sdCapsule(p - float2(1.0, 0.0), halfSize),
                sdCapsule(p + float2(0.0, 1.0), halfSize) - sdCapsule(p - float2(0.0, 1.0), halfSize)
            );
            float2 n = grad / max(length(grad), 0.001);

            float rimWidth = max(r * 0.40, 2.5);
            float bevel = clamp(1.0 + d / rimWidth, 0.0, 1.0);
            float quarterCircle = 1.0 - sqrt(max(0.0, 1.0 - bevel * bevel));
            float steepFold = pow(quarterCircle, 1.2);

            float refractDist = r * 0.95 * steepFold;
            float2 pR = fragCoord - n * (refractDist * 0.84);
            float2 pG = fragCoord - n * refractDist;
            float2 pB = fragCoord - n * (refractDist * 1.18);

            float mR = trackMask(pR);
            float mG = trackMask(pG);
            float mB = trackMask(pB);
            float mAvg = (mR + mG + mB) * 0.3333;

            float3 colR = sampleTrackColor(pR);
            float3 colG = sampleTrackColor(pG);
            float3 colB = sampleTrackColor(pB);
            float boost = uDark > 0.5 ? 1.22 : 1.08;
            float3 refractedBand = clamp(float3(colR.r * mR, colG.g * mG, colB.b * mB) * boost, float3(0.0), float3(1.0));

            float contourLine = smoothstep(0.74, 0.97, bevel) * (1.0 - smoothstep(0.97, 1.0, bevel));
            float innerBevelShadow = smoothstep(0.18, 0.72, bevel) * (1.0 - smoothstep(0.72, 0.95, bevel));

            float topGlint = smoothstep(0.12, -0.95, n.y) * smoothstep(0.18, 0.90, bevel);
            float botGlint = smoothstep(-0.18, 0.95, n.y) * smoothstep(0.40, 0.96, bevel);
            float sideGlint = smoothstep(0.45, 0.98, abs(n.x)) * smoothstep(0.45, 0.96, bevel);

            float3 neutralGlass = uDark > 0.5 ? float3(0.90, 0.94, 0.99) : float3(0.16, 0.20, 0.26);
            float3 glassCol = mix(neutralGlass, refractedBand, clamp(mAvg * 1.28, 0.0, 1.0));

            if (uDark < 0.5) {
                glassCol = mix(glassCol, float3(0.06, 0.11, 0.18), contourLine * (0.34 + 0.22 * mAvg));
                glassCol = mix(glassCol, float3(0.10, 0.16, 0.24), innerBevelShadow * 0.18);
            } else {
                glassCol = mix(glassCol, float3(1.0), contourLine * 0.44);
            }

            glassCol = mix(glassCol, float3(1.0), clamp(topGlint * 0.84 + botGlint * 0.46 + sideGlint * 0.40, 0.0, 0.92));
            float faceGloss = smoothstep(0.15, -0.95, uv.y) * (1.0 - bevel) * (uDark > 0.5 ? 0.14 : 0.18);
            glassCol = clamp(glassCol + float3(faceGloss), float3(0.0), float3(1.0));

            float centerAlpha = uDark > 0.5 ? 0.05 : 0.035;
            float rimAlpha = clamp(
                smoothstep(0.15, 0.92, bevel) * mAvg * 0.94 +
                contourLine * (uDark > 0.5 ? 0.85 : 0.56) +
                innerBevelShadow * (uDark > 0.5 ? 0.24 : 0.18) +
                topGlint * 0.74 +
                botGlint * 0.45 +
                faceGloss,
                0.0, 0.97
            );
            float glassAlpha = max(centerAlpha, rimAlpha);

            float3 finalCol = mix(solidCol, glassCol, uGlass);
            float finalAlpha = mix(1.0, glassAlpha, uGlass) * aa;

            return half4(finalCol * finalAlpha, finalAlpha);
        }
    """

    class SliderState {
        var glassAmount = 0f
        var isTouching = false
        var lastFraction = 0f
        var velocity = 0f
        var animator: ValueAnimator? = null
        val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val trackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val bgRect = RectF()
        val fillRect = RectF()
        val thumbRect = RectF()
        val shadowRect = RectF()
        var runtimeShader: Any? = null
        var shaderTried = false
        var clipDisabled = false
        var shadowBlurInit = false
    }

    private fun getState(view: View): SliderState = synchronized(states) {
        states.getOrPut(view) { SliderState() }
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

    fun shouldHook(seekBar: SeekBar): Boolean {
        val w = seekBar.width
        val h = seekBar.height
        return w > 48 && h >= 18 && w > h * 1.8f
    }

    fun onTouch(seekBar: SeekBar, event: MotionEvent) {
        if (!seekBar.isEnabled) return
        val st = getState(seekBar)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                disableParentClipping(seekBar)
                st.isTouching = true
                animateGlass(seekBar, st, 1f, 135L, true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                st.isTouching = false
                st.velocity = 0f
                animateGlass(seekBar, st, 0f, 250L, false)
            }
        }
    }

    private fun animateGlass(view: View, st: SliderState, target: Float, dur: Long, overshoot: Boolean) {
        st.animator?.cancel()
        st.animator = ValueAnimator.ofFloat(st.glassAmount, target).apply {
            duration = dur
            interpolator = if (overshoot) OvershootInterpolator(1.05f) else DecelerateInterpolator(1.65f)
            addUpdateListener {
                st.glassAmount = (it.animatedValue as Float).coerceIn(0f, 1.10f)
                view.invalidate()
            }
            start()
        }
    }

    fun draw(seekBar: SeekBar, canvas: Canvas): Boolean {
        if (!shouldHook(seekBar)) return false
        val w = seekBar.width.toFloat()
        val h = seekBar.height.toFloat()
        val d = seekBar.resources.displayMetrics.density
        val st = getState(seekBar)
        if (!st.clipDisabled) {
            st.clipDisabled = true
            disableParentClipping(seekBar)
        }
        if (!st.shadowBlurInit) {
            st.shadowBlurInit = true
            st.shadowPaint.maskFilter = BlurMaskFilter(max(3f, 3.6f * d), BlurMaskFilter.Blur.NORMAL)
        }

        val isDark = (seekBar.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isRtl = seekBar.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val glassRaw = st.glassAmount.coerceIn(0f, 1.10f)
        val glass = glassRaw.coerceIn(0f, 1f)

        val minVal = seekBar.min
        val range = max(1, seekBar.max - minVal)
        val fraction = ((seekBar.progress - minVal).toFloat() / range).coerceIn(0f, 1f)
        val visualFraction = if (isRtl) 1f - fraction else fraction

        st.velocity = if (st.isTouching) {
            ((visualFraction - st.lastFraction) * 14f).coerceIn(-1f, 1f)
        } else {
            st.velocity * 0.7f
        }
        st.lastFraction = visualFraction
        val speed = abs(st.velocity).coerceIn(0f, 1f)

        val saveCount = if (!seekBar.isEnabled) {
            canvas.saveLayerAlpha(-24f * d, -24f * d, w + 24f * d, h + 24f * d, 118)
        } else {
            canvas.save()
        }

        // Exact iPhone iOS 27 Slider Dimensions: sleek 6dp track -> 7.5dp active, 36x22dp pill -> 52x34dp glass lens
        val restThumbH = 22f * d
        val restThumbW = 36f * d
        val jellyX = 1f + speed * 0.14f * glass
        val jellyY = 1f - speed * 0.06f * glass
        val thumbH = restThumbH * (1f + 0.54f * glassRaw) * jellyY
        val thumbW = restThumbW * (1f + 0.44f * glassRaw) * jellyX

        val trackPad = max(restThumbW * 0.52f, max(seekBar.paddingLeft, seekBar.paddingRight).toFloat())
        val trackLeft = trackPad
        val trackRight = max(trackLeft + 4f, w - trackPad)
        val trackH = (6f * d) * (1f + 0.25f * glass)
        val cy = h * 0.5f
        val trackR = trackH * 0.5f

        val inactiveColor = if (isDark) Color.parseColor("#3E3F45") else Color.parseColor("#DCDCE2")
        val accentColor = if (isDark) Color.parseColor("#0A84FF") else Color.parseColor("#007AFF")

        st.bgRect.set(trackLeft, cy - trackR, trackRight, cy + trackR)
        st.trackBgPaint.color = inactiveColor
        canvas.drawRoundRect(st.bgRect, trackR, trackR, st.trackBgPaint)

        val thumbCx = trackLeft + (trackRight - trackLeft) * visualFraction
        st.trackFillPaint.color = accentColor
        if (isRtl) {
            st.fillRect.set(thumbCx, cy - trackR, trackRight, cy + trackR)
        } else {
            st.fillRect.set(trackLeft, cy - trackR, thumbCx, cy + trackR)
        }
        canvas.drawRoundRect(st.fillRect, trackR, trackR, st.trackFillPaint)

        val tLeft = thumbCx - thumbW * 0.5f
        val tTop = cy - thumbH * 0.5f
        val tR = thumbH * 0.5f
        st.thumbRect.set(tLeft, tTop, tLeft + thumbW, tTop + thumbH)

        val shadowOff = (2.2f + 1.4f * glass) * d
        st.shadowRect.set(tLeft - 1.5f, tTop + shadowOff, tLeft + thumbW + 1.5f, tTop + thumbH + shadowOff)
        val shadowAlpha = if (isDark) (82 - 28 * glass).toInt() else (48 - 18 * glass).toInt()
        st.shadowPaint.color = Color.argb(shadowAlpha.coerceIn(14, 90), 0, 0, 0)
        canvas.drawRoundRect(st.shadowRect, tR, tR, st.shadowPaint)

        var drewShader = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                if (!st.shaderTried) {
                    st.shaderTried = true
                    st.runtimeShader = RuntimeShader(AGSL_SLIDER_GLASS)
                }
                val rs = st.runtimeShader as? RuntimeShader
                if (rs != null) {
                    rs.setFloatUniform("uThumbOrigin", tLeft, tTop)
                    rs.setFloatUniform("uThumbSize", thumbW, thumbH)
                    rs.setFloatUniform("uTrackOrigin", trackLeft, cy - trackR)
                    rs.setFloatUniform("uTrackSize", trackRight - trackLeft, trackH)
                    rs.setFloatUniform("uSplitX", thumbCx)
                    rs.setFloatUniform("uRtl", if (isRtl) 1f else 0f)
                    rs.setFloatUniform(
                        "uAccentColor",
                        Color.red(accentColor) / 255f,
                        Color.green(accentColor) / 255f,
                        Color.blue(accentColor) / 255f,
                        1f
                    )
                    rs.setFloatUniform(
                        "uInactiveColor",
                        Color.red(inactiveColor) / 255f,
                        Color.green(inactiveColor) / 255f,
                        Color.blue(inactiveColor) / 255f,
                        1f
                    )
                    rs.setFloatUniform("uGlass", glass)
                    rs.setFloatUniform("uDark", if (isDark) 1f else 0f)
                    st.thumbPaint.shader = rs
                    canvas.drawRoundRect(st.thumbRect, tR, tR, st.thumbPaint)
                    drewShader = true
                }
            } catch (_: Throwable) {
                st.runtimeShader = null
            }
        }

        if (!drewShader) {
            st.thumbPaint.shader = null
            st.thumbPaint.color = Color.argb((255f * (1f - 0.88f * glass)).toInt().coerceIn(26, 255), 255, 255, 255)
            canvas.drawRoundRect(st.thumbRect, tR, tR, st.thumbPaint)
        }

        if (glass > 0.04f) {
            st.rimPaint.strokeWidth = max(1.6f, 1.15f * d)
            st.rimPaint.shader = LinearGradient(
                tLeft, tTop, tLeft + thumbW * 0.28f, tTop + thumbH,
                intArrayOf(
                    Color.argb((240 * glass).toInt(), 255, 255, 255),
                    Color.argb((48 * glass).toInt(), 255, 255, 255),
                    Color.argb((205 * glass).toInt(), 255, 255, 255)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(st.thumbRect, tR, tR, st.rimPaint)
        }

        canvas.restoreToCount(saveCount)
        return true
    }
}
