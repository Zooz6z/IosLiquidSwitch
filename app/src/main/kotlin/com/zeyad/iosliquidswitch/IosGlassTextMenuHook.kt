package com.zeyad.iosliquidswitch

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

object IosGlassTextMenuHook {

    private val ACTION_KEYWORDS = listOf(
        "copy", "cut", "paste", "select all", "share", "autofill", "search",
        "نسخ", "قص", "لصق", "تحديد الكل", "مشاركة", "بحث"
    )

    fun install(loader: ClassLoader) {
        try {
            val hook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val pw = param.thisObject as? PopupWindow ?: return
                    val content = pw.contentView ?: return
                    content.post {
                        if (looksLikeTextActionMenu(content)) {
                            applyIosGlassMenuStyle(content)
                        }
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
            val ftHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val container = try {
                        XposedHelpers.getObjectField(param.thisObject, "mContentContainer") as? ViewGroup
                    } catch (_: Throwable) { null } ?: return
                    container.post { applyIosGlassMenuStyle(container) }
                }
            }
            for (method in listOf("show", "layoutMainPanelItems", "openOverflow", "closeOverflow")) {
                try { XposedBridge.hookAllMethods(cls, method, ftHook) } catch (_: Throwable) {}
            }
        }
    }

    private fun looksLikeTextActionMenu(root: View): Boolean {
        val clsName = root.javaClass.name.lowercase()
        if (clsName.contains("floatingtoolbar") || clsName.contains("textaction")) return true

        var matches = 0
        fun scan(v: View, depth: Int) {
            if (depth > 6 || matches >= 2) return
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

            val pillHost = findPillHost(root)

            // Strip solid white backgrounds on ALL descendants (including clickable buttons!)
            stripOpaqueChildBackgrounds(pillHost, isRoot = true)

            // Apply studio-grade AGSL Liquid Glass Surface Drawable (adaptive Light / Dark)
            val cornerR = if (pillHost.height > (72f * d)) 22f * d else 26f * d
            pillHost.background = LiquidGlassSurfaceDrawable(isDark, cornerR, d)
            pillHost.elevation = 20f * d
            pillHost.clipToOutline = true

            val textColor = if (isDark) Color.WHITE else Color.parseColor("#111318")
            val dividerColor = if (isDark) Color.argb(65, 255, 255, 255) else Color.argb(38, 0, 0, 0)
            styleButtonsAndDividers(pillHost, d, textColor, dividerColor)

            pillHost.scaleX = 0.90f
            pillHost.scaleY = 0.90f
            pillHost.alpha = 0.80f
            pillHost.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(220L)
                .setInterpolator(OvershootInterpolator(1.08f))
                .start()
        } catch (_: Throwable) {}
    }

    private fun findPillHost(root: View): View {
        if (root is ViewGroup && root.background == null && root.childCount >= 1) {
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i)
                if (c is ViewGroup && c.visibility == View.VISIBLE && c.background != null) {
                    return c
                }
            }
        }
        return root
    }

    private fun stripOpaqueChildBackgrounds(v: View, isRoot: Boolean) {
        if (!isRoot && v !is ImageView) {
            v.background = null
            try {
                val setCardBg = v.javaClass.getMethod("setCardBackgroundColor", Int::class.javaPrimitiveType)
                setCardBg.invoke(v, Color.TRANSPARENT)
            } catch (_: Throwable) {}
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                stripOpaqueChildBackgrounds(v.getChildAt(i), isRoot = false)
            }
        }
    }

    private fun styleButtonsAndDividers(v: View, d: Float, textColor: Int, dividerColor: Int) {
        if (v is LinearLayout && v.orientation == LinearLayout.HORIZONTAL && v.childCount >= 2) {
            v.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            v.dividerPadding = (11f * d).toInt()
            v.dividerDrawable = GradientDrawable().apply {
                setSize((0.8f * d).toInt().coerceAtLeast(1), 1)
                setColor(dividerColor)
            }
        }
        if (v is TextView) {
            v.setTextColor(textColor)
            v.textSize = 13.5f
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                styleButtonsAndDividers(v.getChildAt(i), d, textColor, dividerColor)
            }
        }
    }
}
