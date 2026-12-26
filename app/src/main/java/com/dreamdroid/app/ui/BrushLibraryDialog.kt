package com.dreamdroid.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.dreamdroid.app.R
import com.dreamdroid.app.model.BrushPreset

class BrushLibraryDialog(
    context: Context,
    private val currentPreset: BrushPreset,
    private val onPresetSelected: (BrushPreset) -> Unit
) : Dialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_brush_library)
        window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.82f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val container = findViewById<LinearLayout>(R.id.brushListContainer)
        val density = context.resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val padV = (10 * density).toInt()
        val marginB = (8 * density).toInt()

        for (preset in BrushPreset.entries) {
            val isSelected = preset == currentPreset
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(padH, padV, padH, padV)
                setBackgroundResource(
                    if (isSelected) R.drawable.bg_layer_item_selected else R.drawable.bg_layer_item_normal
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = marginB
                }
                setOnClickListener {
                    onPresetSelected(preset)
                    dismiss()
                }
            }

            val title = TextView(context).apply {
                text = preset.label
                setTextColor(Color.parseColor("#F3F4F6"))
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val sub = TextView(context).apply {
                text = preset.subtitle
                setTextColor(Color.parseColor("#9CA3AF"))
                textSize = 11f
            }

            card.addView(title)
            card.addView(sub)
            container.addView(card)
        }
    }
}
