package com.zeyad.iosliquidswitch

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
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.SeekBar
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

object IosLiquidSliderRenderer {

    private val states = WeakHashMap<View, SliderState>()

    private const val AGSL_SLIDER_GLASS = """
        uniform float2 uThumbOrigin;
        uniform float2 uThumbSize;
        uniform float4 uAccentColor;
        uniform float uGlass;
        uniform float uDark;

        float sdCapsule(float2 p, float2 halfSize) {
            float r = min(halfSize.x, halfSize.y);
            float2 q = abs(p) - (halfSize - float2(r));
            return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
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

            float3 solidCol = mix(float3(1.0), float3(0.95, 0.96, 0.98), clamp((uv.y + 1.0) * 0.5, 0.0, 1.0));

            float rim = clamp(1.0 + d / max(r * 0.38, 2.0), 0.0, 1.0);
            float fresnel = pow(rim, 1.85);
            float topSpec = smoothstep(0.25, -0.92, uv.y) * smoothstep(0.15, 0.85, rim);
            float botCaustic = smoothstep(-0.1, 0.95, uv.y) * fresnel;

            float3 rimTint = mix(uDark > 0.5 ? float3(0.85, 0.90, 0.98) : float3(0.20, 0.25, 0.32), uAccentColor.rgb * 1.15, 0.65);
            float3 glassCol = mix(rimTint, float3(1.0), clamp(topSpec * 0.78 + fresnel * 0.45, 0.0, 0.90));
            glassCol += uAccentColor.rgb * botCaustic * 0.28;
            glassCol = clamp(glassCol, float3(0.0), float3(1.0));

            float glassAlpha = max(uDark > 0.5 ? 0.08 : 0.06, clamp(fresnel * 0.88 + topSpec * 0.55, 0.0, 0.95));
            float3 finalCol = mix(solidCol, glassCol, uGlass);
            float finalAlpha = mix(1.0, glassAlpha, uGlass) * aa;

            return half4(finalCol * finalAlpha, finalAlpha);
        }
    """

    class SliderState {
        var glassAmount = 0f
        var isTouching = false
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
    }

    private fun getState(view: View): SliderState = synchronized(states) {
        states.getOrPut(view) { SliderState() }
    }

    fun shouldHook(seekBar: SeekBar): Boolean {
        val w = seekBar.width
        val h = seekBar.height
        return w > 40 && h >= 18 && w > h * 1.8f
    }

    fun onTouch(seekBar: SeekBar, event: MotionEvent) {
        if (!seekBar.isEnabled) return
        val st = getState(seekBar)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                st.isTouching = true
                animateGlass(seekBar, st, 1f, 140L, true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                st.isTouching = false
                animateGlass(seekBar, st, 0f, 240L, false)
            }
        }
    }

    private fun animateGlass(view: View, st: SliderState, target: Float, dur: Long, overshoot: Boolean) {
        st.animator?.cancel()
        st.animator = ValueAnimator.ofFloat(st.glassAmount, target).apply {
            duration = dur
            interpolator = if (overshoot) OvershootInterpolator(0.9f) else DecelerateInterpolator(1.6f)
            addUpdateListener {
                st.glassAmount = (it.animatedValue as Float).coerceIn(0f, 1.06f)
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

        val isDark = (seekBar.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isRtl = seekBar.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val glassRaw = st.glassAmount.coerceIn(0f, 1.06f)
        val glass = glassRaw.coerceIn(0f, 1f)

        val minVal = seekBar.min
        val range = max(1, seekBar.max - minVal)
        val fraction = ((seekBar.progress - minVal).toFloat() / range).coerceIn(0f, 1f)
        val visualFraction = if (isRtl) 1f - fraction else fraction

        val saveCount = if (!seekBar.isEnabled) canvas.saveLayerAlpha(0f, 0f, w, h, 118) else canvas.save()

        val restThumbH = min(h * 0.62f, 22f * d)
        val restThumbW = restThumbH * 1.48f
        val thumbH = min(h * 0.90f, restThumbH * (1f + 0.38f * glassRaw))
        val thumbW = min(w * 0.35f, restThumbW * (1f + 0.28f * glassRaw))

        val trackPad = max(thumbW * 0.52f, max(seekBar.paddingLeft, seekBar.paddingRight).toFloat())
        val trackLeft = trackPad
        val trackRight = max(trackLeft + 4f, w - trackPad)
        val trackH = min(h * 0.24f, 6.5f * d) * (1f + 0.28f * glass)
        val cy = h * 0.5f
        val trackR = trackH * 0.5f

        st.bgRect.set(trackLeft, cy - trackR, trackRight, cy + trackR)
        st.trackBgPaint.color = if (isDark) Color.argb(66, 255, 255, 255) else Color.argb(38, 0, 0, 0)
        canvas.drawRoundRect(st.bgRect, trackR, trackR, st.trackBgPaint)

        val thumbCx = trackLeft + (trackRight - trackLeft) * visualFraction
        val accentColor = if (isDark) Color.parseColor("#0A84FF") else Color.parseColor("#007AFF")
        st.trackFillPaint.color = accentColor
        if (isRtl) {
            st.fillRect.set(thumbCx, cy - trackR, trackRight, cy + trackR)
        } else {
            st.fillRect.set(trackLeft, cy - trackR, thumbCx, cy + trackR)
        }
        canvas.drawRoundRect(st.fillRect, trackR, trackR, st.trackFillPaint)

        val tLeft = (thumbCx - thumbW * 0.5f).coerceIn(1.5f, w - thumbW - 1.5f)
        val tTop = cy - thumbH * 0.5f
        val tR = thumbH * 0.5f
        st.thumbRect.set(tLeft, tTop, tLeft + thumbW, tTop + thumbH)

        val shadowOff = 2f * d
        st.shadowRect.set(tLeft - 1f, tTop + shadowOff, tLeft + thumbW + 1f, tTop + thumbH + shadowOff)
        st.shadowPaint.color = Color.argb(if (isDark) 74 else 42, 0, 0, 0)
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
                    rs.setFloatUniform(
                        "uAccentColor",
                        Color.red(accentColor) / 255f,
                        Color.green(accentColor) / 255f,
                        Color.blue(accentColor) / 255f,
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
            st.thumbPaint.color = Color.argb((255f * (1f - 0.85f * glass)).toInt().coerceIn(30, 255), 255, 255, 255)
            canvas.drawRoundRect(st.thumbRect, tR, tR, st.thumbPaint)
        }

        if (glass > 0.04f) {
            st.rimPaint.strokeWidth = max(1.5f, 1.3f * d)
            st.rimPaint.shader = LinearGradient(
                tLeft, tTop, tLeft + thumbW * 0.3f, tTop + thumbH,
                intArrayOf(
                    Color.argb((235 * glass).toInt(), 255, 255, 255),
                    Color.argb((60 * glass).toInt(), 255, 255, 255),
                    Color.argb((190 * glass).toInt(), 255, 255, 255)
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
