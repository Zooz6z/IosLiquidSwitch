package com.zeyad.iosliquidswitch

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

object IosGlassTextMenuHook {

    private val POPUP_CLASSES = listOf(
        "com.android.internal.widget.floatingtoolbar.LocalFloatingToolbarPopup",
        "android.widget.FloatingToolbar\$FloatingToolbarPopup"
    )

    fun install(loader: ClassLoader) {
        for (clsName in POPUP_CLASSES) {
            val clazz = XposedHelpers.findClassIfExists(clsName, loader) ?: continue
            try {
                XposedBridge.hookAllMethods(
                    clazz, "show",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            styleContainer(param.thisObject)
                        }
                    }
                )
            } catch (_: Throwable) {}
        }
    }

    private fun styleContainer(popupObj: Any) {
        try {
            val container = XposedHelpers.getObjectField(popupObj, "mContentContainer") as? ViewGroup ?: return
            val ctx = container.context ?: return
            val d = ctx.resources.displayMetrics.density
            val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

            container.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isDark) intArrayOf(Color.parseColor("#E8262830"), Color.parseColor("#DC181A20"))
                else intArrayOf(Color.parseColor("#F2FFFFFF"), Color.parseColor("#E6F2F4F9"))
            ).apply {
                cornerRadius = 24f * d
                setStroke(
                    (1.2f * d).toInt().coerceAtLeast(1),
                    if (isDark) Color.argb(115, 255, 255, 255) else Color.argb(190, 255, 255, 255)
                )
            }
            container.elevation = 16f * d
            container.clipToOutline = true
            container.scaleX = 0.92f
            container.scaleY = 0.92f
            container.alpha = 0.85f
            container.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(200L)
                .setInterpolator(OvershootInterpolator(1.05f))
                .start()
        } catch (_: Throwable) {}
    }
}
