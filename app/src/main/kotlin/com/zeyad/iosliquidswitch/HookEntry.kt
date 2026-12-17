package com.zeyad.iosliquidswitch

import android.graphics.Canvas
import android.view.MotionEvent
import android.widget.CompoundButton
import android.widget.SeekBar
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class HookEntry : IXposedHookLoadPackage {

    companion object {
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

        // 1. Universal iOS 27 Liquid Glass Switches
        for (className in SWITCH_CLASSES) {
            val clazz = XposedHelpers.findClassIfExists(className, lpparam.classLoader) ?: continue
            hookSwitchClass(clazz, className)
        }

        // 2. iOS 27 Liquid Glass Horizontal Sliders
        for (className in SLIDER_CLASSES) {
            val clazz = XposedHelpers.findClassIfExists(className, lpparam.classLoader) ?: continue
            hookSliderClass(clazz)
        }

        // 3. iOS 27 Liquid Glass Floating Toast Pills
        IosLiquidToastHook.install()

        // 4. iOS 27 Liquid Glass Text Selection Copy/Paste Menu
        IosGlassTextMenuHook.install(lpparam.classLoader)
    }

    private fun hookSwitchClass(clazz: Class<*>, className: String) {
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
            XposedBridge.log("IosLiquidSwitch: onDraw skip $className: ${t.message}")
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

        try {
            XposedHelpers.findAndHookMethod(
                clazz, "onAttachedToWindow",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val cb = param.thisObject as? CompoundButton ?: return
                        IosLiquidSwitchRenderer.onAttached(cb)
                    }
                }
            )
        } catch (_: Throwable) {}
    }

    private fun hookSliderClass(clazz: Class<*>) {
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
