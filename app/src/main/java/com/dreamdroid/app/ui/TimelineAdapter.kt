package com.dreamdroid.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.dreamdroid.app.R
import com.dreamdroid.app.model.AnimationFrame

class TimelineAdapter(
    private val frames: List<AnimationFrame>,
    private val onFrameSelected: (Int) -> Unit
) : RecyclerView.Adapter<TimelineAdapter.FrameViewHolder>() {

    var selectedIndex: Int = 0
        set(value) {
            val old = field
            field = value
            if (old in frames.indices) notifyItemChanged(old)
            if (value in frames.indices) notifyItemChanged(value)
        }

    inner class FrameViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: FrameLayout = view.findViewById(R.id.frameCardRoot)
        val thumb: ImageView = view.findViewById(R.id.ivFrameThumb)
        val number: TextView = view.findViewById(R.id.tvFrameNumber)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FrameViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_timeline_frame, parent, false)
        return FrameViewHolder(view)
    }

    override fun onBindViewHolder(holder: FrameViewHolder, position: Int) {
        val frame = frames[position]
        holder.number.text = (position + 1).toString()
        holder.thumb.setImageBitmap(frame.thumbnail)
        holder.root.setBackgroundResource(
            if (position == selectedIndex) R.drawable.bg_frame_selected else R.drawable.bg_frame_normal
        )
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                onFrameSelected(pos)
            }
        }
    }

    override fun getItemCount(): Int = frames.size
}
