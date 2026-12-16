package com.zeyad.iosliquidswitch

import android.graphics.Canvas
import android.view.MotionEvent
import android.widget.CompoundButton
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class HookEntry : IXposedHookLoadPackage {

    companion object {
        private val TARGET_CLASSES = listOf(
            "miuix.slidingwidget.widget.SlidingButton",
            "miuix.slidingwidget.widget.SlidingSwitch",
            "androidx.appcompat.widget.SwitchCompat",
            "com.google.android.material.materialswitch.MaterialSwitch"
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == "com.zeyad.iosliquidswitch") return

        for (className in TARGET_CLASSES) {
            val clazz = XposedHelpers.findClassIfExists(className, lpparam.classLoader) ?: continue
            hookSwitchClass(clazz, className)
        }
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
            XposedBridge.log("IosLiquidSwitch: onDraw hook skipped for $className: ${t.message}")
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
}
