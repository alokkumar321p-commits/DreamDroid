package com.dreamdroid.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.dreamdroid.app.R
import com.dreamdroid.app.model.Layer

class LayersAdapter(
    private val layersProvider: () -> List<Layer>,
    private val activeIndexProvider: () -> Int,
    private val onLayerSelected: (Int) -> Unit,
    private val onToggleVisibility: (Int) -> Unit
) : RecyclerView.Adapter<LayersAdapter.LayerViewHolder>() {

    inner class LayerViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: LinearLayout = view.findViewById(R.id.layerItemRoot)
        val clipArrow: TextView = view.findViewById(R.id.tvClipArrow)
        val thumb: ImageView = view.findViewById(R.id.ivLayerThumb)
        val name: TextView = view.findViewById(R.id.tvLayerName)
        val meta: TextView = view.findViewById(R.id.tvLayerMeta)
        val btnVis: ImageButton = view.findViewById(R.id.btnLayerVisibility)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LayerViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_layer, parent, false)
        return LayerViewHolder(view)
    }

    override fun onBindViewHolder(holder: LayerViewHolder, position: Int) {
        val layers = layersProvider()
        val actualIndex = layers.lastIndex - position
        if (actualIndex !in layers.indices) return

        val layer = layers[actualIndex]
        val isSelected = actualIndex == activeIndexProvider()

        holder.root.setBackgroundResource(
            if (isSelected) R.drawable.bg_layer_item_selected else R.drawable.bg_layer_item_normal
        )
        holder.clipArrow.visibility = if (layer.isClippingMask) View.VISIBLE else View.GONE
        holder.thumb.setImageBitmap(layer.thumbnail)
        holder.name.text = layer.name

        val opacityPct = (layer.opacity * 100).toInt()
        val badges = buildString {
            append("${layer.blendMode.shortCode} • $opacityPct%")
            if (layer.isAlphaLocked) append(" • Alpha")
            if (layer.isClippingMask) append(" • Clip")
        }
        holder.meta.text = badges

        holder.btnVis.setImageResource(if (layer.isVisible) R.drawable.ic_eye_on else R.drawable.ic_eye_off)
        holder.btnVis.alpha = if (layer.isVisible) 1.0f else 0.4f

        holder.itemView.setOnClickListener { onLayerSelected(actualIndex) }
        holder.btnVis.setOnClickListener { onToggleVisibility(actualIndex) }
    }

    override fun getItemCount(): Int = layersProvider().size
}
