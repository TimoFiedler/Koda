package com.skodadash.ultra

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.LinearLayout
import com.skodadash.ultra.databinding.ViewStatTileBinding

/** Kachel mit Symbol, Wert und Beschriftung. */
class StatTile @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    private val binding = ViewStatTileBinding.inflate(LayoutInflater.from(context), this)

    var value: CharSequence
        get() = binding.tileValue.text
        set(value) { binding.tileValue.text = value }

    init {
        orientation = VERTICAL
        val values = context.obtainStyledAttributes(attrs, R.styleable.StatTile)
        binding.tileIcon.setImageDrawable(values.getDrawable(R.styleable.StatTile_tileIcon))
        binding.tileLabel.text = values.getString(R.styleable.StatTile_tileLabel)
        values.recycle()
        value = VehicleText.UNKNOWN
    }
}
