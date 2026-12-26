package com.dreamdroid.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.dreamdroid.app.R

class TheaterAdapter(
    private val itemsProvider: () -> List<String>,
    private val onOpen: (String) -> Unit,
    private val onLongPress: (String) -> Unit
) : RecyclerView.Adapter<TheaterAdapter.VH>() {

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvName: TextView = v.findViewById(R.id.tvProjectName)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_theater_project, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val name = itemsProvider()[position]
        holder.tvName.text = name
        holder.itemView.setOnClickListener { onOpen(name) }
        holder.itemView.setOnLongClickListener {
            onLongPress(name)
            true
        }
    }

    override fun getItemCount(): Int = itemsProvider().size
}
