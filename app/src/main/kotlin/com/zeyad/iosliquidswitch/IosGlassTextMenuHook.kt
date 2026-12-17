package com.zeyad.iosliquidswitch

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

object IosGlassTextMenuHook {

    private val ACTION_KEYWORDS = listOf(
        "copy", "cut", "paste", "select all", "share", "autofill",
        "نسخ", "قص", "لصق", "تحديد الكل", "مشاركة"
    )

    fun install(loader: ClassLoader) {
        try {
            val hook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val pw = param.thisObject as? PopupWindow ?: return
                    val content = pw.contentView ?: return
                    if (looksLikeTextActionMenu(content)) {
                        applyIosGlassMenuStyle(content)
                    }
                }
            }
            XposedBridge.hookAllMethods(PopupWindow::class.java, "showAtLocation", hook)
            XposedBridge.hookAllMethods(PopupWindow::class.java, "showAsDropDown", hook)
            XposedBridge.hookAllMethods(PopupWindow::class.java, "update", hook)
        } catch (_: Throwable) {}

        val cls = XposedHelpers.findClassIfExists(
            "com.android.internal.widget.floatingtoolbar.LocalFloatingToolbarPopup", loader
        )
        if (cls != null) {
            try {
                XposedBridge.hookAllMethods(
                    cls, "show",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val container = try {
                                XposedHelpers.getObjectField(param.thisObject, "mContentContainer") as? ViewGroup
                            } catch (_: Throwable) { null } ?: return
                            applyIosGlassMenuStyle(container)
                        }
                    }
                )
            } catch (_: Throwable) {}
        }
    }

    private fun looksLikeTextActionMenu(root: View): Boolean {
        val clsName = root.javaClass.name.lowercase()
        if (clsName.contains("floatingtoolbar") || clsName.contains("textaction")) return true

        var matches = 0
        fun scan(v: View, depth: Int) {
            if (depth > 5 || matches >= 2) return
            if (v is TextView) {
                val t = v.text?.toString()?.trim()?.lowercase() ?: ""
                if (t.isNotEmpty() && ACTION_KEYWORDS.any { t == it || t.contains(it) }) {
                    matches++
                }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    scan(v.getChildAt(i), depth + 1)
                }
            }
        }
        scan(root, 0)
        return matches >= 2
    }

    private fun applyIosGlassMenuStyle(root: View) {
        try {
            val ctx = root.context ?: return
            val d = ctx.resources.displayMetrics.density
            val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

            val targetBar = findVisibleBar(root) ?: root

            val bgColors = if (isDark) {
                intArrayOf(Color.parseColor("#EC2B2D35"), Color.parseColor("#E01A1B20"))
            } else {
                intArrayOf(Color.parseColor("#EE22242A"), Color.parseColor("#E215161B"))
            }

            targetBar.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, bgColors
            ).apply {
                cornerRadius = 26f * d
                setStroke((1.15f * d).toInt().coerceAtLeast(1), Color.argb(120, 255, 255, 255))
            }
            targetBar.elevation = 18f * d
            targetBar.clipToOutline = true

            styleButtonsAndDividers(targetBar, d)

            targetBar.scaleX = 0.88f
            targetBar.scaleY = 0.88f
            targetBar.alpha = 0.72f
            targetBar.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(220L)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()
        } catch (_: Throwable) {}
    }

    private fun findVisibleBar(v: View): View? {
        if (v is ViewGroup && v.childCount == 1) {
            val child = v.getChildAt(0)
            if (child is ViewGroup && child.background != null) return child
        }
        return v
    }

    private fun styleButtonsAndDividers(v: View, d: Float) {
        if (v is LinearLayout && v.orientation == LinearLayout.HORIZONTAL && v.childCount >= 2) {
            v.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            v.dividerPadding = (10f * d).toInt()
            v.dividerDrawable = GradientDrawable().apply {
                setSize((0.8f * d).toInt().coerceAtLeast(1), 1)
                setColor(Color.argb(65, 255, 255, 255))
            }
        }
        if (v is TextView) {
            v.setTextColor(Color.WHITE)
            v.textSize = 13.5f
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                styleButtonsAndDividers(v.getChildAt(i), d)
            }
        }
    }
}
