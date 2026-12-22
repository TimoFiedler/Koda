package com.skodadash.ultra

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun View.paint(color: Int, stroke: Float? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    if (stroke != null) {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
}

private fun View.textPaint(size: Float, colorRes: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = ContextCompat.getColor(context, colorRes)
    textSize = sp(size)
    textAlign = Paint.Align.CENTER
    isFakeBoldText = bold
    fontFeatureSettings = "tnum"
}

/** Ring mit Füllstand für Tank oder Akku. */
class RingGauge @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val base = paint(ContextCompat.getColor(context, R.color.surface_high), dp(12f))
    private val fill = paint(accentColor(), dp(12f))
    private val valuePaint = textPaint(30f, R.color.text, bold = true)
    private val labelPaint = textPaint(13f, R.color.text_muted)
    private val box = RectF()
    private var percent: Int? = null
    private var label = ""

    fun show(percent: Int?, label: String) {
        this.percent = percent
        this.label = label
        fill.color = when {
            percent == null -> base.color
            percent <= 10 -> ContextCompat.getColor(context, R.color.danger)
            percent <= 20 -> ContextCompat.getColor(context, R.color.warning)
            else -> accentColor()
        }
        contentDescription = "$label ${percent?.let { "$it Prozent" } ?: "unbekannt"}"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = min(width, height) / 2f - dp(8f)
        val cx = width / 2f
        val cy = height / 2f
        box.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(box, 135f, 270f, false, base)
        percent?.let { if (it > 0) canvas.drawArc(box, 135f, 270f * it.coerceIn(0, 100) / 100, false, fill) }
        canvas.drawText(percent?.let { "$it%" } ?: "--", cx, cy + dp(8f), valuePaint)
        canvas.drawText(label, cx, cy + dp(28f), labelPaint)
    }
}

/** Tacho für das Cockpit. */
class SpeedometerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val base = paint(ContextCompat.getColor(context, R.color.surface_high), dp(14f))
    private val fill = paint(accentColor(), dp(14f))
    private val tick = paint(ContextCompat.getColor(context, R.color.text_muted), dp(1.5f))
    private val tickText = textPaint(11f, R.color.text_muted)
    private val valuePaint = textPaint(64f, R.color.text, bold = true)
    private val unitPaint = textPaint(14f, R.color.text_muted)
    private val box = RectF()
    private var speed = 0.0
    private var scale = 160

    fun show(speedKmh: Double) {
        speed = speedKmh
        // Skala wächst bei Bedarf, springt während der Fahrt aber nicht zurück
        if (speedKmh > 150) scale = 260
        fill.color = if (speedKmh < 1) accentColor() else SpeedColor.of(speedKmh)
        contentDescription = "${speedKmh.roundToInt()} Kilometer pro Stunde"
        invalidate()
    }

    fun reset() {
        scale = 160
        show(0.0)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = min(width / 2f, height * 0.56f) - dp(10f)
        val cx = width / 2f
        val cy = radius + dp(10f)
        box.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(box, START, SWEEP, false, base)
        val share = (speed / scale).coerceIn(0.0, 1.0).toFloat()
        if (share > 0.004f) canvas.drawArc(box, START, SWEEP * share, false, fill)

        val step = if (scale > 200) 40 else 20
        for (value in 0..scale step step) {
            val angle = Math.toRadians((START + SWEEP * value / scale).toDouble())
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            canvas.drawLine(cx + x * (radius - dp(13f)), cy + y * (radius - dp(13f)), cx + x * (radius - dp(18f)), cy + y * (radius - dp(18f)), tick)
            canvas.drawText("$value", cx + x * (radius - dp(32f)), cy + y * (radius - dp(32f)) + dp(4f), tickText)
        }
        canvas.drawText("${speed.roundToInt()}", cx, cy + dp(18f), valuePaint)
        canvas.drawText("km/h", cx, cy + dp(42f), unitPaint)
    }

    private companion object {
        const val START = 150f
        const val SWEEP = 240f
    }
}

/** Balken für Strecke je Tag, Monat oder Jahr. Antippen zeigt den Wert. */
class BarChartView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val base = paint(ContextCompat.getColor(context, R.color.surface_high))
    private val fill = paint(accentColor())
    private val labelPaint = textPaint(11f, R.color.text_muted)
    private val valuePaint = textPaint(12f, R.color.text, bold = true)
    private var bars: List<ChartBar> = emptyList()
    private var selected = -1

    fun show(bars: List<ChartBar>) {
        this.bars = bars
        selected = -1
        contentDescription = bars.joinToString(", ") { "${it.label}: ${it.value.roundToInt()} Kilometer" }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (bars.isEmpty()) return
        val top = dp(22f)
        val bottom = height - dp(22f)
        val slot = width.toFloat() / bars.size
        val barWidth = min(slot * 0.62f, dp(34f))
        val radius = min(barWidth / 2, dp(8f))
        val highest = max(bars.maxOf { it.value }, 1.0)
        val marked = if (selected >= 0) selected else bars.indexOfLast { it.value == highest }
        // Bei vielen Balken nur jede n-te Beschriftung, sonst laufen sie ineinander
        val every = ((labelPaint.measureText("Mmm") + dp(6f)) / slot).toInt() + 1
        bars.forEachIndexed { i, bar ->
            val x = slot * (i + 0.5f)
            canvas.drawRoundRect(x - barWidth / 2, top, x + barWidth / 2, bottom, radius, radius, base)
            if (bar.value > 0) {
                val y = bottom - ((bottom - top) * bar.value / highest).toFloat().coerceAtLeast(dp(4f))
                fill.alpha = if (selected < 0 || selected == i) 255 else 110
                canvas.drawRoundRect(x - barWidth / 2, y, x + barWidth / 2, bottom, radius, radius, fill)
            }
            if ((bars.size - 1 - i) % every == 0) canvas.drawText(bar.label, x, height - dp(5f), labelPaint)
        }
        bars.getOrNull(marked)?.takeIf { it.value > 0 || selected >= 0 }?.let { bar ->
            val text = TripFormat.distance(bar.value * 1000)
            val half = valuePaint.measureText(text) / 2
            canvas.drawText(text, (slot * (marked + 0.5f)).coerceIn(half, width - half), dp(14f), valuePaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // Die Werte stehen vollständig in contentDescription
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bars.isEmpty() || event.action != MotionEvent.ACTION_DOWN) return super.onTouchEvent(event)
        val hit = (event.x / (width.toFloat() / bars.size)).toInt().coerceIn(bars.indices)
        selected = if (hit == selected) -1 else hit
        invalidate()
        return true
    }
}

/** Tempo und Höhe über die Fahrt. Mit dem Finger entlangfahren zeigt die Stelle auf der Karte. */
class TripChartView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val line = paint(accentColor(), dp(2.5f))
    private val area = Paint(Paint.ANTI_ALIAS_FLAG)
    private val altitude = paint(ContextCompat.getColor(context, R.color.text_muted), dp(1.5f)).apply { alpha = 150 }
    private val grid = paint(ContextCompat.getColor(context, R.color.outline), dp(1f))
    private val cursor = paint(ContextCompat.getColor(context, R.color.text), dp(1.5f))
    private val dot = paint(ContextCompat.getColor(context, R.color.text))
    private val labelPaint = textPaint(11f, R.color.text_muted).apply { textAlign = Paint.Align.LEFT }
    private val speedPath = Path()
    private val areaPath = Path()
    private val altitudePath = Path()
    private var points: List<TripPoint> = emptyList()
    private var topSpeed = 50
    private var selected = -1

    var onSelect: ((TripPoint?) -> Unit)? = null

    fun show(points: List<TripPoint>) {
        this.points = points
        topSpeed = (((points.maxOfOrNull { it.speedKmh } ?: 0.0) / 25).toInt() + 1) * 25
        buildPaths()
        invalidate()
    }

    fun select(index: Int) {
        selected = index
        invalidate()
    }

    private val left get() = dp(30f)
    private val top get() = dp(10f)
    private val bottom get() = height - dp(8f)

    private fun x(index: Int): Float {
        val span = (points.last().time - points.first().time).coerceAtLeast(1)
        return left + (width - left - dp(4f)) * (points[index].time - points.first().time) / span
    }

    private fun y(speed: Double): Float = bottom - ((bottom - top) * speed / topSpeed).toFloat()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = buildPaths()

    private fun buildPaths() {
        speedPath.reset()
        areaPath.reset()
        altitudePath.reset()
        if (points.size < 2 || width == 0) return
        points.indices.forEach { i -> if (i == 0) speedPath.moveTo(x(0), y(points[0].speedKmh)) else speedPath.lineTo(x(i), y(points[i].speedKmh)) }
        areaPath.addPath(speedPath)
        areaPath.lineTo(x(points.lastIndex), bottom)
        areaPath.lineTo(x(0), bottom)
        areaPath.close()
        area.shader = LinearGradient(0f, top, 0f, bottom, ColorUtils.setAlphaComponent(line.color, 90), ColorUtils.setAlphaComponent(line.color, 0), Shader.TileMode.CLAMP)

        val heights = points.map { it.altitude }
        if (heights.any { it != 0.0 }) {
            val low = heights.min()
            val span = max(heights.max() - low, 20.0)
            points.indices.forEach { i ->
                val y = bottom - ((bottom - top) * 0.6 * (heights[i] - low) / span).toFloat()
                if (i == 0) altitudePath.moveTo(x(0), y) else altitudePath.lineTo(x(i), y)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (points.size < 2) return
        for (part in 0..2) {
            val value = topSpeed * part / 2.0
            canvas.drawLine(left, y(value), width.toFloat(), y(value), grid)
            canvas.drawText("${value.roundToInt()}", 0f, y(value) + dp(4f), labelPaint)
        }
        canvas.drawPath(areaPath, area)
        canvas.drawPath(altitudePath, altitude)
        canvas.drawPath(speedPath, line)
        if (selected in points.indices) {
            canvas.drawLine(x(selected), top, x(selected), bottom, cursor)
            canvas.drawCircle(x(selected), y(points[selected].speedKmh), dp(5f), dot)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // Reine Zusatzanzeige, die Werte stehen auch als Text daneben
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.size < 2) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent.requestDisallowInterceptTouchEvent(true)
                selected = points.indices.minBy { kotlin.math.abs(x(it) - event.x) }
                onSelect?.invoke(points[selected])
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                selected = -1
                onSelect?.invoke(null)
            }
        }
        invalidate()
        return true
    }
}

/** Kleine Skizze der Route für die Liste, ohne Kartendaten. */
class RoutePreviewView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val background = paint(ContextCompat.getColor(context, R.color.surface_high))
    private val line = paint(accentColor(), dp(2.5f))
    private val end = paint(ContextCompat.getColor(context, R.color.text))
    private val path = Path()
    private var route: List<GeoPosition> = emptyList()

    fun show(route: List<GeoPosition>) {
        this.route = route
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dp(14f), dp(14f), background)
        if (route.isEmpty()) return
        // Längengrade sind weiter nördlich schmaler, sonst wirkt die Route verzerrt
        val shrink = cos(Math.toRadians(route.first().lat)).toFloat()
        val xs = route.map { (it.lon * shrink).toFloat() - (route.first().lon * shrink).toFloat() }
        val ys = route.map { (it.lat - route.first().lat).toFloat() }
        val span = max(max(xs.max() - xs.min(), ys.max() - ys.min()), 0.0005f)
        val scale = (min(width, height) - dp(20f)) / span
        fun px(i: Int) = width / 2f + (xs[i] - (xs.max() + xs.min()) / 2) * scale
        fun py(i: Int) = height / 2f - (ys[i] - (ys.max() + ys.min()) / 2) * scale
        path.reset()
        route.indices.forEach { if (it == 0) path.moveTo(px(0), py(0)) else path.lineTo(px(it), py(it)) }
        canvas.drawPath(path, line)
        canvas.drawCircle(px(route.lastIndex), py(route.lastIndex), dp(3.5f), end)
    }
}
