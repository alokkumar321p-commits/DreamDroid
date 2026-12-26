package com.dreamdroid.app.ui

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.dreamdroid.app.R
import com.dreamdroid.app.engine.ExportConfig
import com.dreamdroid.app.engine.ExportFormat
import com.dreamdroid.app.engine.ExportScaleMode
import com.dreamdroid.app.model.CanvasAspectRatio
import com.dreamdroid.app.model.DimensionCalculator
import com.dreamdroid.app.model.ResolutionTier

class ExportDialog(
    context: Context,
    private val projectWidth: Int,
    private val projectHeight: Int,
    private val projectFps: Int,
    private val onStartExport: (ExportConfig) -> Unit
) : Dialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_export_options)
        window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.90f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val tvSummary = findViewById<TextView>(R.id.tvExportSummary)
        val spFormat = findViewById<Spinner>(R.id.spinnerExportFormat)
        val spQuality = findViewById<Spinner>(R.id.spinnerExportQuality)
        val spRatio = findViewById<Spinner>(R.id.spinnerExportRatio)
        val customRow = findViewById<LinearLayout>(R.id.customExportRow)
        val etW = findViewById<EditText>(R.id.etExportWidth)
        val etH = findViewById<EditText>(R.id.etExportHeight)
        val spScaleMode = findViewById<Spinner>(R.id.spinnerExportScaleMode)

        etW.setText(projectWidth.toString())
        etH.setText(projectHeight.toString())

        val ratioLabels = listOf("Match Canvas (${projectWidth}x${projectHeight})") +
            CanvasAspectRatio.entries.map { it.label }

        spFormat.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            ExportFormat.entries.map { it.label }
        )
        spQuality.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            ResolutionTier.entries.map { it.label }
        )
        spRatio.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            ratioLabels
        )
        spScaleMode.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            ExportScaleMode.entries.map { it.label }
        )

        val inferredQual = DimensionCalculator.inferQualityLabel(projectWidth, projectHeight)
        val qIdx = ResolutionTier.entries.indexOfFirst { it.shortLabel == inferredQual }.takeIf { it >= 0 } ?: 1
        spQuality.setSelection(qIdx)

        fun buildConfig(): ExportConfig {
            val fmt = ExportFormat.entries[spFormat.selectedItemPosition]
            val tier = ResolutionTier.entries[spQuality.selectedItemPosition]
            val ratioPos = spRatio.selectedItemPosition
            val scaleMode = ExportScaleMode.entries[spScaleMode.selectedItemPosition]

            val (w, h) = if (ratioPos == 0) {
                // Match canvas aspect ratio at chosen quality tier
                val canvasRatio = projectWidth.toFloat() / projectHeight.coerceAtLeast(1).toFloat()
                val base = tier.shortEdgePx.toFloat()
                val rawW = if (canvasRatio >= 1f) base * canvasRatio else base
                val rawH = if (canvasRatio >= 1f) base else base / canvasRatio
                val maxE = maxOf(rawW, rawH)
                val sc = if (maxE > 3840f) 3840f / maxE else 1f
                Pair(
                    DimensionCalculator.align16((rawW * sc).toInt().coerceIn(256, 3840)),
                    DimensionCalculator.align16((rawH * sc).toInt().coerceIn(256, 3840))
                )
            } else {
                val chosenRatio = CanvasAspectRatio.entries[ratioPos - 1]
                val cw = etW.text.toString().toIntOrNull() ?: projectWidth
                val ch = etH.text.toString().toIntOrNull() ?: projectHeight
                DimensionCalculator.resolve(chosenRatio, tier, cw, ch)
            }

            return ExportConfig(
                format = fmt,
                width = w,
                height = h,
                fps = projectFps,
                bitrateBps = tier.bitrateBps,
                scaleMode = scaleMode
            )
        }

        fun refreshSummary() {
            val isCustom = spRatio.selectedItemPosition == ratioLabels.lastIndex
            customRow.visibility = if (isCustom) View.VISIBLE else View.GONE
            val cfg = buildConfig()
            val mbps = cfg.bitrateBps / 1_000_000
            tvSummary.text = if (cfg.format == ExportFormat.MP4_VIDEO) {
                "${cfg.width} x ${cfg.height} • ${cfg.fps} FPS • ${mbps} Mbps MP4"
            } else {
                "${cfg.width} x ${cfg.height} • ${cfg.format.label}"
            }
        }

        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refreshSummary()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        spFormat.onItemSelectedListener = listener
        spQuality.onItemSelectedListener = listener
        spRatio.onItemSelectedListener = listener
        spScaleMode.onItemSelectedListener = listener

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refreshSummary()
            override fun afterTextChanged(s: Editable?) {}
        }
        etW.addTextChangedListener(watcher)
        etH.addTextChangedListener(watcher)

        refreshSummary()

        findViewById<Button>(R.id.btnExportCancel).setOnClickListener { dismiss() }
        findViewById<Button>(R.id.btnExportStart).setOnClickListener {
            val cfg = buildConfig()
            dismiss()
            onStartExport(cfg)
        }
    }
}
