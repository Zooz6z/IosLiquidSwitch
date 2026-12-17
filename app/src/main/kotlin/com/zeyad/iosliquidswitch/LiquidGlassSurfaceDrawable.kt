package com.zeyad.iosliquidswitch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import kotlin.math.max
import kotlin.math.min

class LiquidGlassSurfaceDrawable(
    private val isDark: Boolean,
    private val cornerRadiusPx: Float,
    private val density: Float
) : Drawable() {

    companion object {
        private const val AGSL_SURFACE_GLASS = """
            uniform float2 uSize;
            uniform float uRadius;
            uniform float uDark;

            float sdRoundedBox(float2 p, float2 halfSize, float r) {
                float cr = min(r, min(halfSize.x, halfSize.y));
                float2 q = abs(p) - (halfSize - float2(cr));
                return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - cr;
            }

            half4 main(float2 fragCoord) {
                float2 halfSize = max(uSize * 0.5, float2(1.0));
                float2 p = fragCoord - halfSize;
                float r = min(uRadius, min(halfSize.x, halfSize.y));
                float d = sdRoundedBox(p, halfSize, r);
                if (d > 1.2) return half4(0.0);
                float aa = 1.0 - smoothstep(-0.9, 0.9, d);

                float2 uv = p / halfSize;
                float2 grad = float2(
                    sdRoundedBox(p + float2(1.0, 0.0), halfSize, r) - sdRoundedBox(p - float2(1.0, 0.0), halfSize, r),
                    sdRoundedBox(p + float2(0.0, 1.0), halfSize, r) - sdRoundedBox(p - float2(0.0, 1.0), halfSize, r)
                );
                float2 n = grad / max(length(grad), 0.001);

                // Curved iOS 27 optical bevel
                float rimW = clamp(r * 0.45, 5.0, 16.0);
                float bevel = clamp(1.0 + d / rimW, 0.0, 1.0);
                float quarter = 1.0 - sqrt(max(0.0, 1.0 - bevel * bevel));

                // Top-left studio reflection + bottom internal caustic + subtle prism
                float topArc = smoothstep(0.18, -0.95, n.y) * smoothstep(0.15, 0.92, bevel);
                float botArc = smoothstep(-0.20, 0.95, n.y) * smoothstep(0.35, 0.96, bevel);
                float faceSheen = smoothstep(0.35, -0.95, uv.y) * (1.0 - bevel) * (uDark > 0.5 ? 0.09 : 0.14);

                float3 prism = float3(
                    0.028 * smoothstep(0.1, 1.0, -n.x),
                    0.012,
                    0.036 * smoothstep(0.1, 1.0, n.x)
                ) * quarter;

                float3 baseCol = uDark > 0.5
                    ? mix(float3(0.15, 0.16, 0.20), float3(0.09, 0.10, 0.13), clamp((uv.y + 1.0) * 0.5, 0.0, 1.0))
                    : mix(float3(0.99, 0.995, 1.0), float3(0.935, 0.95, 0.975), clamp((uv.y + 1.0) * 0.5, 0.0, 1.0));

                float3 col = baseCol + prism + float3(faceSheen);
                if (uDark < 0.5) {
                    // Subtle optical dark glass thickness contour on light surfaces
                    float contour = smoothstep(0.78, 0.98, bevel);
                    col = mix(col, float3(0.74, 0.78, 0.84), contour * 0.35);
                }
                col = mix(col, float3(1.0), clamp(topArc * (uDark > 0.5 ? 0.55 : 0.85) + botArc * 0.32, 0.0, 0.88));
                col = clamp(col, float3(0.0), float3(1.0));

                float alpha = (uDark > 0.5 ? 0.82 : 0.86) + quarter * 0.11;
                alpha = clamp(alpha, 0.0, 0.97) * aa;
                return half4(col * alpha, alpha);
            }
        """
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private var shader: Any? = null
    private var shaderTried = false

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 2f || h <= 2f) return
        val r = min(cornerRadiusPx, min(w, h) * 0.5f)
        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())

        var drew = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                if (!shaderTried) {
                    shaderTried = true
                    shader = RuntimeShader(AGSL_SURFACE_GLASS)
                }
                val rs = shader as? RuntimeShader
                if (rs != null) {
                    rs.setFloatUniform("uSize", w, h)
                    rs.setFloatUniform("uRadius", r)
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
            bgPaint.color = if (isDark) Color.parseColor("#D81B1D24") else Color.parseColor("#E8F7F9FC")
            canvas.drawRoundRect(rect, r, r, bgPaint)
        }

        // Specular Fresnel Rim
        rimPaint.strokeWidth = max(1.4f, 1.05f * density)
        rimPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left + w * 0.25f, rect.bottom,
            if (isDark) intArrayOf(
                Color.argb(195, 255, 255, 255),
                Color.argb(42, 255, 255, 255),
                Color.argb(135, 255, 255, 255)
            ) else intArrayOf(
                Color.argb(245, 255, 255, 255),
                Color.argb(85, 190, 200, 215),
                Color.argb(210, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        val inset = rimPaint.strokeWidth * 0.5f
        rect.inset(inset, inset)
        canvas.drawRoundRect(rect, max(0f, r - inset), max(0f, r - inset), rimPaint)
    }

    override fun setAlpha(alpha: Int) {
        bgPaint.alpha = alpha
        rimPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
