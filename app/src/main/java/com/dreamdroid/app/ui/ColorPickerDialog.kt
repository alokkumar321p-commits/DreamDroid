package com.dreamdroid.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.GridLayout
import android.widget.SeekBar
import android.widget.TextView
import com.dreamdroid.app.R

class ColorPickerDialog(
    context: Context,
    private val initialColor: Int,
    private val onColorSelected: (Int) -> Unit
) : Dialog(context) {

    private val hsv = FloatArray(3)
    private var selectedColor = initialColor

    private val presets = listOf(
        "#111111", "#FFFFFF", "#EF4444", "#F97316", "#FACC15", "#22C55E",
        "#06B6D4", "#3B82F6", "#8B5CF6", "#EC4899", "#A855F7", "#78716C"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_color_picker)
        window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.88f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        Color.colorToHSV(initialColor, hsv)

        val preview = findViewById<View>(R.id.viewColorPreview)
        val tvHex = findViewById<TextView>(R.id.tvHexColor)
        val seekHue = findViewById<SeekBar>(R.id.seekHue)
        val seekSat = findViewById<SeekBar>(R.id.seekSat)
        val seekVal = findViewById<SeekBar>(R.id.seekVal)
        val swatchGrid = findViewById<GridLayout>(R.id.swatchGrid)

        fun updatePreview() {
            selectedColor = Color.HSVToColor(hsv)
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(selectedColor)
                setStroke(4, Color.WHITE)
            }
            preview.background = drawable
            tvHex.text = String.format("#%06X", 0xFFFFFF and selectedColor)
        }

        seekHue.progress = hsv[0].toInt()
        seekSat.progress = (hsv[1] * 100).toInt()
        seekVal.progress = (hsv[2] * 100).toInt()
        updatePreview()

        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                hsv[0] = seekHue.progress.toFloat()
                hsv[1] = seekSat.progress / 100f
                hsv[2] = seekVal.progress / 100f
                updatePreview()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }

        seekHue.setOnSeekBarChangeListener(listener)
        seekSat.setOnSeekBarChangeListener(listener)
        seekVal.setOnSeekBarChangeListener(listener)

        val sizePx = (36 * context.resources.displayMetrics.density).toInt()
        for (hex in presets) {
            val c = Color.parseColor(hex)
            val swatch = View(context).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = sizePx
                    height = sizePx
                    setMargins(8, 8, 8, 8)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(3, Color.parseColor("#55FFFFFF"))
                }
                setOnClickListener {
                    Color.colorToHSV(c, hsv)
                    seekHue.progress = hsv[0].toInt()
                    seekSat.progress = (hsv[1] * 100).toInt()
                    seekVal.progress = (hsv[2] * 100).toInt()
                    updatePreview()
                }
            }
            swatchGrid.addView(swatch)
        }

        findViewById<Button>(R.id.btnCancelColor).setOnClickListener { dismiss() }
        findViewById<Button>(R.id.btnApplyColor).setOnClickListener {
            onColorSelected(selectedColor)
            dismiss()
        }
    }
}
