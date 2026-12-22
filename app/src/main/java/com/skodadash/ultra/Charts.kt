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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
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
        // Schrift und Skala wachsen mit, der Tacho steht mal allein und mal neben der G-Anzeige
        val unit = radius / dp(100f)
        valuePaint.textSize = sp(60f) * unit
        unitPaint.textSize = sp(14f) * unit.coerceAtLeast(0.8f)
        canvas.drawArc(box, START, SWEEP, false, base)
        val share = (speed / scale).coerceIn(0.0, 1.0).toFloat()
        if (share > 0.004f) canvas.drawArc(box, START, SWEEP * share, false, fill)

        val step = if (scale > 200) 40 else 20
        for (value in 0..scale step (if (unit < 0.85f) step * 2 else step)) {
            val angle = Math.toRadians((START + SWEEP * value / scale).toDouble())
            val x = cos(angle).toFloat()
            val y = sin(angle).toFloat()
            canvas.drawLine(cx + x * (radius - dp(13f)), cy + y * (radius - dp(13f)), cx + x * (radius - dp(18f)), cy + y * (radius - dp(18f)), tick)
            canvas.drawText("$value", cx + x * (radius - dp(32f)), cy + y * (radius - dp(32f)) + dp(4f), tickText)
        }
        canvas.drawText("${speed.roundToInt()}", cx, cy + dp(18f) * unit, valuePaint)
        canvas.drawText("km/h", cx, cy + dp(40f) * unit, unitPaint)
    }

    private companion object {
        const val START = 150f
        const val SWEEP = 240f
    }
}

/** Balken je Tag, Monat oder Jahr. Antippen zeigt den Wert. */
class BarChartView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val base = paint(ContextCompat.getColor(context, R.color.surface_high))
    private val fill = paint(accentColor())
    private val labelPaint = textPaint(11f, R.color.text_muted)
    private val valuePaint = textPaint(12f, R.color.text, bold = true)
    private var bars: List<ChartBar> = emptyList()
    private var selected = -1

    private var format: (Double) -> String = { "" }

    fun show(bars: List<ChartBar>, format: (Double) -> String) {
        this.bars = bars
        this.format = format
        selected = -1
        contentDescription = bars.joinToString(", ") { "${it.label}: ${format(it.value)}" }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (bars.isEmpty()) return
        val top = dp(22f)
        val bottom = height - dp(22f)
        val slot = width.toFloat() / bars.size
        val barWidth = min(slot * 0.62f, dp(34f))
        val radius = min(barWidth / 2, dp(8f))
        val highest = bars.maxOf { it.value }.takeIf { it > 0 } ?: 1.0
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
            val text = format(bar.value)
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

/** Verlauf eines Werts über die Fahrt. Mit dem Finger entlangfahren zeigt die Stelle auf der Karte. */
class LineChartView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val line = paint(accentColor(), dp(2f))
    private val area = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = paint(ContextCompat.getColor(context, R.color.outline), dp(1f))
    private val cursor = paint(ContextCompat.getColor(context, R.color.text), dp(1.5f))
    private val dot = paint(ContextCompat.getColor(context, R.color.text))
    private val labelPaint = textPaint(11f, R.color.text_muted).apply { textAlign = Paint.Align.LEFT }
    private val linePath = Path()
    private val areaPath = Path()
    private var points: List<TripPoint> = emptyList()
    private var values: List<Double> = emptyList()
    private var low = 0.0
    private var high = 1.0
    private var selected = -1

    var onSelect: ((Int) -> Unit)? = null

    /** @param step Abstand der Skala, nach dem die Grenzen gerundet werden */
    fun show(points: List<TripPoint>, step: Int, fromZero: Boolean, value: (TripPoint) -> Double) {
        this.points = points
        values = points.map(value)
        low = if (fromZero) 0.0 else floor((values.minOrNull() ?: 0.0) / step) * step
        high = ceil((values.maxOrNull() ?: 0.0) / step) * step
        if (high <= low) high = low + step
        buildPaths()
        invalidate()
    }

    fun select(index: Int) {
        selected = index
        invalidate()
    }

    private val left get() = dp(34f)
    private val top get() = dp(8f)
    private val bottom get() = height - dp(8f)

    private fun x(index: Int): Float {
        val span = (points.last().time - points.first().time).coerceAtLeast(1)
        return left + (width - left - dp(5f)) * (points[index].time - points.first().time) / span
    }

    private fun y(value: Double): Float = bottom - ((bottom - top) * (value - low) / (high - low)).toFloat()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = buildPaths()

    private fun buildPaths() {
        linePath.reset()
        areaPath.reset()
        if (points.size < 2 || width == 0) return
        points.indices.forEach { i -> if (i == 0) linePath.moveTo(x(0), y(values[0])) else linePath.lineTo(x(i), y(values[i])) }
        areaPath.addPath(linePath)
        areaPath.lineTo(x(points.lastIndex), bottom)
        areaPath.lineTo(x(0), bottom)
        areaPath.close()
        area.shader = LinearGradient(0f, top, 0f, bottom, ColorUtils.setAlphaComponent(line.color, 80), ColorUtils.setAlphaComponent(line.color, 0), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (points.size < 2) return
        for (part in 0..2) {
            val value = low + (high - low) * part / 2
            canvas.drawLine(left, y(value), width.toFloat(), y(value), grid)
            canvas.drawText("${value.roundToInt()}", 0f, y(value) + dp(4f), labelPaint)
        }
        canvas.drawPath(areaPath, area)
        canvas.drawPath(linePath, line)
        if (selected in points.indices) {
            canvas.drawLine(x(selected), top, x(selected), bottom, cursor)
            canvas.drawCircle(x(selected), y(values[selected]), dp(5f), dot)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // Reine Zusatzanzeige, die Eckwerte stehen auch als Text daneben
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.size < 2) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent.requestDisallowInterceptTouchEvent(true)
                onSelect?.invoke(points.indices.minBy { abs(x(it) - event.x) })
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onSelect?.invoke(-1)
        }
        return true
    }
}

/** Tempo der letzten Minuten im Cockpit. */
class SpeedTrailView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val line = paint(accentColor(), dp(2f))
    private val area = paint(ColorUtils.setAlphaComponent(accentColor(), 40))
    private val base = paint(ContextCompat.getColor(context, R.color.outline), dp(1f))
    private val path = Path()
    private val areaPath = Path()
    private var speeds: List<Float> = emptyList()

    fun show(speeds: List<Float>) {
        this.speeds = speeds
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bottom = height - dp(1f)
        canvas.drawLine(0f, bottom, width.toFloat(), bottom, base)
        if (speeds.size < 2) return
        val top = max(speeds.max(), 50f)
        // Die Gegenwart steht rechts, die Kurve wächst nach links bis zur vollen Breite
        val step = width.toFloat() / (SECONDS - 1)
        val offset = width - (speeds.size - 1) * step
        path.reset()
        speeds.forEachIndexed { i, speed ->
            val y = bottom - (bottom - dp(4f)) * speed / top
            if (i == 0) path.moveTo(offset, y) else path.lineTo(offset + i * step, y)
        }
        areaPath.set(path)
        areaPath.lineTo(width.toFloat(), bottom)
        areaPath.lineTo(offset, bottom)
        areaPath.close()
        canvas.drawPath(areaPath, area)
        canvas.drawPath(path, line)
    }

    private companion object {
        const val SECONDS = 180
    }
}

/** Beschleunigung als Punkt: oben Gas, unten Bremsen, seitlich Kurven. Ringe bei 0,25 und 0,5 G. */
class GForceView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val ring = paint(ContextCompat.getColor(context, R.color.outline), dp(1.5f))
    private val cross = paint(ContextCompat.getColor(context, R.color.surface_high), dp(1f))
    private val dot = paint(accentColor())
    private val trail = paint(ColorUtils.setAlphaComponent(accentColor(), 70))
    private val textPaint = textPaint(13f, R.color.text)
    private val history = ArrayDeque<Pair<Float, Float>>()
    private var now = 0f to 0f

    fun show(lateral: Double, longitudinal: Double) {
        // Sanft nachführen, sonst zittert der Punkt
        now = now.first + (lateral.toFloat() - now.first) * 0.4f to now.second + (longitudinal.toFloat() - now.second) * 0.4f
        history.addLast(now)
        while (history.size > 12) history.removeFirst()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = min(width / 2f, (height - dp(20f)) / 2f) - dp(4f)
        val cx = width / 2f
        val cy = radius + dp(4f)
        canvas.drawLine(cx - radius, cy, cx + radius, cy, cross)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, cross)
        canvas.drawCircle(cx, cy, radius, ring)
        canvas.drawCircle(cx, cy, radius / 2, ring)
        fun place(g: Pair<Float, Float>): Pair<Float, Float> {
            val length = hypot(g.first, g.second)
            val scale = radius / FULL_G * if (length > FULL_G) FULL_G / length else 1f
            return cx + g.first * scale to cy - g.second * scale
        }
        history.forEach { val (x, y) = place(it); canvas.drawCircle(x, y, dp(3.5f), trail) }
        val (x, y) = place(now)
        canvas.drawCircle(x, y, dp(7f), dot)
        canvas.drawText("${TripFormat.decimal(hypot(now.first, now.second).toDouble(), 2)} G", cx, height - dp(3f), textPaint)
    }

    private companion object {
        const val FULL_G = 0.5f
    }
}

/** Ein Ganzes, aufgeteilt in Abschnitte. Namen und Werte stehen in der Liste darunter. */
class SegmentBarView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val fill = paint(0)
    private val clip = Path()
    private var parts: List<Pair<Int, Double>> = emptyList()

    fun show(parts: List<Pair<Int, Double>>) {
        this.parts = parts.filter { it.second > 0 }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val total = parts.sumOf { it.second }
        if (total <= 0) return
        clip.reset()
        clip.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dp(4f), dp(4f), Path.Direction.CW)
        canvas.clipPath(clip)
        val gap = dp(2f)
        val usable = width - gap * (parts.size - 1)
        var x = 0f
        for ((color, value) in parts) {
            val w = (usable * value / total).toFloat()
            fill.color = color
            canvas.drawRect(x, 0f, x + w, height.toFloat(), fill)
            x += w + gap
        }
    }
}

/** Wochentag gegen Uhrzeit. Je kräftiger die Farbe, desto mehr Kilometer. */
class HeatmapView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val cell = paint(0)
    private val empty = ContextCompat.getColor(context, R.color.surface_high)
    private val labelPaint = textPaint(11f, R.color.text_muted)
    private var values: Array<DoubleArray> = emptyArray()

    fun show(values: Array<DoubleArray>) {
        this.values = values
        val best = values.indices.flatMap { d -> values[d].indices.map { h -> Triple(d, h, values[d][h]) } }.maxByOrNull { it.third }
        contentDescription = if (best == null || best.third == 0.0) "Keine Fahrten" else "Meiste Kilometer: ${DAYS[best.first]} ab ${best.second * 3} Uhr"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (values.isEmpty()) return
        val left = dp(28f)
        val bottom = height - dp(18f)
        val columns = values[0].size
        val w = (width - left) / columns
        val h = bottom / values.size
        val gap = dp(1.5f)
        val highest = values.maxOf { it.max() }
        for (day in values.indices) {
            canvas.drawText(DAYS[day], dp(10f), h * day + h / 2 + dp(4f), labelPaint)
            for (block in 0 until columns) {
                val value = values[day][block]
                cell.color = if (value <= 0) empty else ColorUtils.blendARGB(empty, accentColor(), (0.25 + 0.75 * value / highest).toFloat())
                val x = left + w * block
                canvas.drawRoundRect(x + gap, h * day + gap, x + w - gap, h * (day + 1) - gap, dp(4f), dp(4f), cell)
            }
        }
        for (block in 0 until columns step 2) canvas.drawText("${block * 3} Uhr", left + w * block + w / 2, height - dp(4f), labelPaint)
    }

    private companion object {
        val DAYS = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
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
