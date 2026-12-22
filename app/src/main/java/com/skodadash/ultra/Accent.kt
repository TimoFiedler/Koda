package com.skodadash.ultra

import android.app.Activity
import android.content.Context
import android.view.View
import androidx.annotation.AttrRes
import com.google.android.material.color.MaterialColors

/** Akzentfarbe der App. Muss vor dem Aufbau der Ansicht gesetzt sein und liegt deshalb nicht im DataStore. */
enum class Accent(val key: String, val label: String, val style: Int, val color: Int) {
    GREEN("green", "Grün", R.style.Accent_Green, R.color.accent_green),
    TEAL("teal", "Türkis", R.style.Accent_Teal, R.color.accent_teal),
    BLUE("blue", "Blau", R.style.Accent_Blue, R.color.accent_blue),
    ORANGE("orange", "Orange", R.style.Accent_Orange, R.color.accent_orange),
    VIOLET("violet", "Violett", R.style.Accent_Violet, R.color.accent_violet);

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        fun current(context: Context): Accent = prefs(context).getString("accent", null).let { key -> entries.find { it.key == key } ?: GREEN }
        fun save(context: Context, accent: Accent) = prefs(context).edit().putString("accent", accent.key).apply()
        fun applyTo(activity: Activity) = activity.theme.applyStyle(current(activity).style, true)
    }
}

fun View.themeColor(@AttrRes attr: Int): Int = MaterialColors.getColor(this, attr)
fun View.accentColor(): Int = themeColor(com.google.android.material.R.attr.colorPrimary)
fun View.dp(value: Float): Float = value * resources.displayMetrics.density
fun View.sp(value: Float): Float = value * resources.displayMetrics.scaledDensity
