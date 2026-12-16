package com.zeyad.iosliquidswitch

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.TextView

class PreviewActivity : Activity() {

    private class DemoLiquidSwitch(ctx: Context) : CompoundButton(ctx) {
        init {
            isClickable = true
            isFocusable = true
            buttonDrawable = null
            background = null
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val d = resources.displayMetrics.density
            setMeasuredDimension((58f * d).toInt(), (38f * d).toInt())
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            IosLiquidSwitchRenderer.onAttached(this)
        }

        override fun setChecked(checked: Boolean) {
            super.setChecked(checked)
            IosLiquidSwitchRenderer.onCheckedChanged(this)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            IosLiquidSwitchRenderer.onTouch(this, event)
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            IosLiquidSwitchRenderer.draw(this, canvas)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val pad = (24f * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, (64f * d).toInt(), pad, pad)
            setBackgroundColor(Color.parseColor("#0E0F12"))
        }

        val title = TextView(this).apply {
            text = "iOS 27 Liquid Glass Switch"
            textSize = 22f
            setTextColor(Color.WHITE)
        }

        val subtitle = TextView(this).apply {
            text = "اضغط مطولاً أو اسحب الزرار عشان تشوف الانكسار الزجاجي\nوفعّل الموديول في Vector على الإعدادات (com.android.settings)"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#A1A6B3"))
            setPadding(0, (10f * d).toInt(), 0, (28f * d).toInt())
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((20f * d).toInt(), (18f * d).toInt(), (20f * d).toInt(), (18f * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1D22"))
                cornerRadius = 22f * d
                setStroke((1f * d).toInt(), Color.parseColor("#2E313A"))
            }
        }

        val label = TextView(this).apply {
            text = "Wi-Fi  (Live Preview)"
            textSize = 17f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val demoSwitch = DemoLiquidSwitch(this).apply { isChecked = true }
        card.addView(label)
        card.addView(demoSwitch)
        card.setOnClickListener { demoSwitch.toggle() }

        root.addView(title)
        root.addView(subtitle)
        root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        setContentView(root)
    }
}
