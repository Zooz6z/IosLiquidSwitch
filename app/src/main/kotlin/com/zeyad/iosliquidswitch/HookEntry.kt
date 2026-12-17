package com.zeyad.iosliquidswitch

import android.graphics.Canvas
import android.view.MotionEvent
import android.widget.CompoundButton
import android.widget.SeekBar
import android.widget.Switch
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.ConcurrentHashMap

class HookEntry : IXposedHookLoadPackage {

    companion object {
        private val HOOKED_SWITCH_CLASSES = ConcurrentHashMap<Class<*>, Boolean>()
        private val HOOKED_SLIDER_CLASSES = ConcurrentHashMap<Class<*>, Boolean>()

        private val SWITCH_CLASSES = listOf(
            "miuix.slidingwidget.widget.SlidingButton",
            "miuix.slidingwidget.widget.SlidingSwitch",
            "miui.widget.SlidingButton",
            "android.widget.Switch",
            "androidx.appcompat.widget.SwitchCompat",
            "com.google.android.material.materialswitch.MaterialSwitch"
        )

        private val SLIDER_CLASSES = listOf(
            "miuix.androidbasewidget.widget.SeekBar",
            "android.widget.SeekBar",
            "androidx.appcompat.widget.AppCompatSeekBar"
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == "com.zeyad.iosliquidswitch") return

        // 1. Pre-hook known switch classes
        for (className in SWITCH_CLASSES) {
            val clazz = XposedHelpers.findClassIfExists(className, lpparam.classLoader) ?: continue
            hookSwitchClass(clazz)
        }

        // 1b. Dynamic Switch Discovery (catches custom/renamed Switch & SlidingButton subclasses!)
        try {
            XposedHelpers.findAndHookMethod(
                CompoundButton::class.java, "onAttachedToWindow",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val cb = param.thisObject as? CompoundButton ?: return
                        if (isSwitchLike(cb)) {
                            hookSwitchClass(cb.javaClass)
                            IosLiquidSwitchRenderer.onAttached(cb)
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        // 2. Pre-hook known slider classes + Dynamic SeekBar Discovery
        for (className in SLIDER_CLASSES) {
            val clazz = XposedHelpers.findClassIfExists(className, lpparam.classLoader) ?: continue
            hookSliderClass(clazz)
        }
        try {
            XposedHelpers.findAndHookMethod(
                SeekBar::class.java, "onAttachedToWindow",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val sb = param.thisObject as? SeekBar ?: return
                        hookSliderClass(sb.javaClass)
                    }
                }
            )
        } catch (_: Throwable) {}

        // 3. Floating AGSL Liquid Glass Toast Pills
        IosLiquidToastHook.install()

        // 4. Universal iOS Liquid Glass Copy/Paste Floating Menu
        IosGlassTextMenuHook.install(lpparam.classLoader)
    }

    private fun isSwitchLike(cb: CompoundButton): Boolean {
        if (cb is Switch) return true
        val name = cb.javaClass.name
        return name.contains("SlidingButton", ignoreCase = true) ||
            name.contains("SlidingSwitch", ignoreCase = true) ||
            name.contains("SwitchCompat", ignoreCase = true) ||
            name.contains("MaterialSwitch", ignoreCase = true) ||
            name.endsWith("Switch")
    }

    private fun hookSwitchClass(clazz: Class<*>) {
        if (HOOKED_SWITCH_CLASSES.putIfAbsent(clazz, true) != null) return

        try {
            XposedHelpers.findAndHookMethod(
                clazz, "onDraw", Canvas::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cb = param.thisObject as? CompoundButton ?: return
                        val canvas = param.args[0] as? Canvas ?: return
                        IosLiquidSwitchRenderer.draw(cb, canvas)
                        param.result = null
                    }
                }
            )
        } catch (t: Throwable) {
            XposedBridge.log("IosLiquidSwitch: onDraw skip ${clazz.name}: ${t.message}")
        }

        try {
            XposedHelpers.findAndHookMethod(
                clazz, "onTouchEvent", MotionEvent::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val cb = param.thisObject as? CompoundButton ?: return
                        val ev = param.args[0] as? MotionEvent ?: return
                        IosLiquidSwitchRenderer.onTouch(cb, ev)
                    }
                }
            )
        } catch (_: Throwable) {}

        try {
            XposedHelpers.findAndHookMethod(
                clazz, "setChecked", Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val cb = param.thisObject as? CompoundButton ?: return
                        IosLiquidSwitchRenderer.onCheckedChanged(cb)
                    }
                }
            )
        } catch (_: Throwable) {}

        // Gently zoom HyperOS SlidingButton/SlidingSwitch to authentic iPhone switch footprint (~64dp x 40dp)
        if (clazz.name.contains("Sliding", ignoreCase = true)) {
            try {
                XposedHelpers.findAndHookMethod(
                    clazz, "onMeasure", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val cb = param.thisObject as? CompoundButton ?: return
                            val d = cb.resources.displayMetrics.density
                            val mw = cb.measuredWidth
                            val mh = cb.measuredHeight
                            val targetMinW = (62f * d).toInt()
                            val targetMinH = (38f * d).toInt()
                            if (mw in 1 until targetMinW || mh in 1 until targetMinH) {
                                val newW = maxOf(mw, targetMinW)
                                val newH = maxOf(mh, targetMinH)
                                XposedHelpers.callMethod(cb, "setMeasuredDimension", newW, newH)
                            }
                        }
                    }
                )
            } catch (_: Throwable) {}
        }
    }

    private fun hookSliderClass(clazz: Class<*>) {
        if (HOOKED_SLIDER_CLASSES.putIfAbsent(clazz, true) != null) return

        try {
            XposedHelpers.findAndHookMethod(
                clazz, "onDraw", Canvas::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val sb = param.thisObject as? SeekBar ?: return
                        val canvas = param.args[0] as? Canvas ?: return
                        if (IosLiquidSliderRenderer.draw(sb, canvas)) {
                            param.result = null
                        }
                    }
                }
            )
        } catch (_: Throwable) {}

        try {
            XposedHelpers.findAndHookMethod(
                clazz, "onTouchEvent", MotionEvent::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val sb = param.thisObject as? SeekBar ?: return
                        val ev = param.args[0] as? MotionEvent ?: return
                        IosLiquidSliderRenderer.onTouch(sb, ev)
                    }
                }
            )
        } catch (_: Throwable) {}
    }
}
