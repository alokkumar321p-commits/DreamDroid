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

class NewMovieDialog(
    context: Context,
    private val onCreateMovie: (
        name: String,
        width: Int,
        height: Int,
        fps: Int,
        bgColor: Int,
        startAsFlipbook: Boolean
    ) -> Unit
) : Dialog(context) {

    private val fpsList = listOf(8, 12, 16, 24, 30, 60)
    private val bgOptions = listOf(
        "White Paper" to Color.WHITE,
        "Dark Studio" to Color.parseColor("#181820"),
        "Pure Black" to Color.BLACK,
        "Green Screen" to Color.parseColor("#00FF00"),
        "Warm Cream" to Color.parseColor("#FDF6E3")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.dialog_new_movie)
        window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.90f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val tvResolved = findViewById<TextView>(R.id.tvNewMovieResolved)
        val etName = findViewById<EditText>(R.id.etNewMovieName)
        val spRatio = findViewById<Spinner>(R.id.spNewRatio)
        val spQuality = findViewById<Spinner>(R.id.spNewQuality)
        val customRow = findViewById<LinearLayout>(R.id.newCustomSizeRow)
        val etW = findViewById<EditText>(R.id.etNewW)
        val etH = findViewById<EditText>(R.id.etNewH)
        val spFps = findViewById<Spinner>(R.id.spNewFps)
        val spBg = findViewById<Spinner>(R.id.spNewBg)

        spRatio.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, CanvasAspectRatio.entries.map { it.label })
        spQuality.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, ResolutionTier.entries.map { it.label })
        spFps.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, fpsList.map { "$it FPS" })
        spBg.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, bgOptions.map { it.first })

        spRatio.setSelection(0) // 16:9
        spQuality.setSelection(1) // 1080p
        spFps.setSelection(1) // 12 FPS
        spBg.setSelection(0) // White

        fun computeDims(): Pair<Int, Int> {
            val ratio = CanvasAspectRatio.entries[spRatio.selectedItemPosition]
            val tier = ResolutionTier.entries[spQuality.selectedItemPosition]
            val cw = etW.text.toString().toIntOrNull() ?: 1920
            val ch = etH.text.toString().toIntOrNull() ?: 1080
            return DimensionCalculator.resolve(ratio, tier, cw, ch)
        }

        fun refresh() {
            val ratio = CanvasAspectRatio.entries[spRatio.selectedItemPosition]
            customRow.visibility = if (ratio == CanvasAspectRatio.CUSTOM) View.VISIBLE else View.GONE
            val (w, h) = computeDims()
            val fps = fpsList[spFps.selectedItemPosition]
            tvResolved.text = "$w x $h px • ${ratio.shortLabel} • $fps FPS"
        }

        val itemL = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refresh()
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        spRatio.onItemSelectedListener = itemL
        spQuality.onItemSelectedListener = itemL
        spFps.onItemSelectedListener = itemL

        val tw = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh()
            override fun afterTextChanged(s: Editable?) {}
        }
        etW.addTextChangedListener(tw)
        etH.addTextChangedListener(tw)
        refresh()

        fun launch(asFlipbook: Boolean) {
            val name = etName.text.toString().trim().ifBlank { "Untitled Dream" }
            val (w, h) = computeDims()
            val fps = fpsList[spFps.selectedItemPosition]
            val bg = bgOptions[spBg.selectedItemPosition].second
            dismiss()
            onCreateMovie(name, w, h, fps, bg, asFlipbook)
        }

        findViewById<Button>(R.id.btnCreateEmpty).setOnClickListener { launch(false) }
        findViewById<Button>(R.id.btnCreateFlipbook).setOnClickListener { launch(true) }
    }
}
