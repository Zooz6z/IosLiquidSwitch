package com.zeyad.iosliquidswitch

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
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
            setMeasuredDimension((68f * d).toInt(), (44f * d).toInt())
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

    private class DemoLiquidSlider(ctx: Context) : SeekBar(ctx) {
        init {
            max = 100
            progress = 68
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            IosLiquidSliderRenderer.onTouch(this, event)
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            if (!IosLiquidSliderRenderer.draw(this, canvas)) {
                super.onDraw(canvas)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val pad = (22f * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(pad, (54f * d).toInt(), pad, pad)
            setBackgroundColor(Color.parseColor("#0D0E12"))
        }

        val title = TextView(this).apply {
            text = "iOS 27 Liquid Glass Suite v3.2"
            textSize = 22f
            setTextColor(Color.WHITE)
        }

        val subtitle = TextView(this).apply {
            text = "فعّل الموديول في Vector على الإعدادات + اللانشر (com.miui.home) وأي تطبيق عايز فيه السويتشات والسلايدرات والـ Toast وقائمة النسخ"
            textSize = 13.5f
            setTextColor(Color.parseColor("#9DA3B0"))
            setPadding(0, (8f * d).toInt(), 0, (22f * d).toInt())
        }

        fun makeCard(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding((18f * d).toInt(), (16f * d).toInt(), (18f * d).toInt(), (16f * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1D22"))
                cornerRadius = 22f * d
                setStroke((1f * d).toInt(), Color.parseColor("#2E313A"))
            }
        }

        val switchCard = makeCard()
        val swLabel = TextView(this).apply {
            text = "iOS 27 Liquid Glass Switch"
            textSize = 16f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val demoSwitch = DemoLiquidSwitch(this).apply { isChecked = true }
        switchCard.addView(swLabel)
        switchCard.addView(demoSwitch)
        switchCard.setOnClickListener { demoSwitch.toggle() }

        val sliderCard = makeCard().apply { orientation = LinearLayout.VERTICAL }
        val slLabel = TextView(this).apply {
            text = "iOS 27 Liquid Glass Slider (اسحب وشوف الانكسار)"
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, (12f * d).toInt())
        }
        val demoSlider = DemoLiquidSlider(this)
        sliderCard.addView(slLabel)
        sliderCard.addView(demoSlider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (46f * d).toInt()))

        val toastBtn = Button(this).apply {
            text = "جرّب iOS 27 AGSL Liquid Glass Toast"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0A84FF"))
                cornerRadius = 20f * d
            }
            setOnClickListener {
                IosLiquidToastHook.showGlassToast(this@PreviewActivity, "iOS 27 Optical Liquid Glass ✨", false)
            }
        }

        val editSample = EditText(this).apply {
            setText("حدد النص ده لتجربة قائمة النسخ الزجاجية")
            setTextColor(Color.WHITE)
            setPadding((16f * d).toInt(), (14f * d).toInt(), (16f * d).toInt(), (14f * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1D22"))
                cornerRadius = 18f * d
                setStroke((1f * d).toInt(), Color.parseColor("#2E313A"))
            }
        }

        val gap = (16f * d).toInt()
        root.addView(title)
        root.addView(subtitle)
        root.addView(switchCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = gap })
        root.addView(sliderCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = gap })
        root.addView(toastBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (50f * d).toInt()).apply { bottomMargin = gap })
        root.addView(editSample, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        setContentView(root)
    }
}
