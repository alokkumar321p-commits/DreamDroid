package com.dreamdroid.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.dreamdroid.app.R
import com.dreamdroid.app.model.CanvasAspectRatio
import com.dreamdroid.app.model.DimensionCalculator
import com.dreamdroid.app.model.ResolutionTier

class CanvasSetupDialog(
    context: Context,
    private val currentWidth: Int,
    private val currentHeight: Int,
    private val currentFps: Int,
    private val currentBgColor: Int,
    private val onApply: (width: Int, height: Int, fps: Int, bgColor: Int) -> Unit
) : Dialog(context) {

    private val fpsList = listOf(8, 12, 16, 24, 30, 60)
    private val bgOptions = listOf(
        "White Paper" to Color.WHITE,
        "Dark Studio (#181820)" to Color.parseColor("#181820"),
        "Pure Black (#000000)" to Color.BLACK,
        "Green Screen (#00FF00)" to Color.parseColor("#00FF00"),
        "Warm Cream (#FDF6E3)" to Color.parseColor("#FDF6E3")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_canvas_setup)
        window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.90f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val tvResolved = findViewById<TextView>(R.id.tvCanvasResolvedSize)
        val spRatio = findViewById<Spinner>(R.id.spinnerCanvasRatio)
        val spQuality = findViewById<Spinner>(R.id.spinnerCanvasQuality)
        val customRow = findViewById<LinearLayout>(R.id.customCanvasRow)
        val etW = findViewById<EditText>(R.id.etCanvasWidth)
        val etH = findViewById<EditText>(R.id.etCanvasHeight)
        val spFps = findViewById<Spinner>(R.id.spinnerCanvasFps)
        val spBg = findViewById<Spinner>(R.id.spinnerCanvasBg)

        etW.setText(currentWidth.toString())
        etH.setText(currentHeight.toString())

        spRatio.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            CanvasAspectRatio.entries.map { it.label }
        )
        spQuality.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            ResolutionTier.entries.map { it.label }
        )
        spFps.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            fpsList.map { "$it FPS" }
        )
        spBg.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            bgOptions.map { it.first }
        )

        // Pre-select closest current values
        val inferredRatio = DimensionCalculator.inferRatioLabel(currentWidth, currentHeight)
        val rIdx = CanvasAspectRatio.entries.indexOfFirst { it.shortLabel == inferredRatio }.takeIf { it >= 0 } ?: 0
        spRatio.setSelection(rIdx)

        val inferredQual = DimensionCalculator.inferQualityLabel(currentWidth, currentHeight)
        val qIdx = ResolutionTier.entries.indexOfFirst { it.shortLabel == inferredQual }.takeIf { it >= 0 } ?: 1
        spQuality.setSelection(qIdx)

        val fIdx = fpsList.indexOf(currentFps).takeIf { it >= 0 } ?: 1
        spFps.setSelection(fIdx)

        val bIdx = bgOptions.indexOfFirst { it.second == currentBgColor }.takeIf { it >= 0 } ?: 0
        spBg.setSelection(bIdx)

        fun computeCurrent(): Pair<Int, Int> {
            val ratio = CanvasAspectRatio.entries[spRatio.selectedItemPosition]
            val tier = ResolutionTier.entries[spQuality.selectedItemPosition]
            val cw = etW.text.toString().toIntOrNull() ?: currentWidth
            val ch = etH.text.toString().toIntOrNull() ?: currentHeight
            return DimensionCalculator.resolve(ratio, tier, cw, ch)
        }

        fun refreshPreview() {
            val ratio = CanvasAspectRatio.entries[spRatio.selectedItemPosition]
            customRow.visibility = if (ratio == CanvasAspectRatio.CUSTOM) View.VISIBLE else View.GONE
            val (w, h) = computeCurrent()
            val fps = fpsList[spFps.selectedItemPosition]
            tvResolved.text = "$w x $h px • ${ratio.shortLabel} • $fps FPS"
        }

        val itemListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refreshPreview()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        spRatio.onItemSelectedListener = itemListener
        spQuality.onItemSelectedListener = itemListener
        spFps.onItemSelectedListener = itemListener

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refreshPreview()
            override fun afterTextChanged(s: Editable?) {}
        }
        etW.addTextChangedListener(watcher)
        etH.addTextChangedListener(watcher)

        refreshPreview()

        findViewById<Button>(R.id.btnCanvasCancel).setOnClickListener { dismiss() }
        findViewById<Button>(R.id.btnCanvasApply).setOnClickListener {
            val (w, h) = computeCurrent()
            val fps = fpsList[spFps.selectedItemPosition]
            val bg = bgOptions[spBg.selectedItemPosition].second
            onApply(w, h, fps, bg)
            dismiss()
        }
    }
}
