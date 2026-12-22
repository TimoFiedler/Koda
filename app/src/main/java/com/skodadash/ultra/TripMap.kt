package com.skodadash.ultra

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.MotionEvent
import android.view.animation.LinearInterpolator
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.gestures.RotationGestureOverlay

enum class MapStyle { DARK, LIGHT, SATELLITE }

/**
 * Karte mit nach Tempo gefärbter Route. Für Cockpit und Detailansicht.
 * Mit einem Finger verschieben, mit zweien zoomen und drehen.
 */
class TripMap(private val map: MapView) {
    private var position: Marker? = null
    private val routeLines = ArrayList<Polyline>()
    private var animation: ValueAnimator? = null

    /** Der Nutzer hat die Karte angefasst. */
    var onTouched: () -> Unit = {}

    /** Karte folgt der Position. Endet, sobald der Nutzer sie selbst bewegt. */
    var following = true

    /** Fahrtrichtung zeigt nach oben, sonst Norden. */
    var courseUp = false

    val isRotated: Boolean get() = map.mapOrientation % 360 != 0f

    var style = MapStyle.DARK
        set(value) {
            field = value
            map.setTileSource(if (value == MapStyle.SATELLITE) EsriTileSource() else OsmTileSource())
            val tiles = map.overlayManager.tilesOverlay
            tiles.setColorFilter(if (value == MapStyle.DARK) DARK_FILTER else null)
            // Der Filter dreht auch die Farben fehlender Kacheln um, im dunklen Stil müssen sie deshalb hell sein
            tiles.loadingBackgroundColor = if (value == MapStyle.DARK) 0xFFEFF1EF.toInt() else ContextCompat.getColor(map.context, R.color.surface)
            tiles.loadingLineColor = if (value == MapStyle.DARK) 0xFFDDE1DE.toInt() else ContextCompat.getColor(map.context, R.color.outline)
            map.invalidate()
        }

    val attribution: String get() = if (style == MapStyle.SATELLITE) "© Esri" else "© OpenStreetMap"

    init {
        map.setUseDataConnection(useNetwork)
        map.setMultiTouchControls(true)
        // Ohne das sind Straßennamen auf heutigen Bildschirmen winzig
        map.isTilesScaledToDpi = true
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.setBackgroundColor(ContextCompat.getColor(map.context, R.color.surface))
        map.minZoomLevel = 3.0
        map.overlays.add(RotationGestureOverlay(map).apply { isEnabled = true })
        style = MapStyle.DARK
        listenForTouch()
    }

    @SuppressLint("ClickableViewAccessibility") // Beobachtet nur, die Karte verarbeitet die Geste selbst
    private fun listenForTouch() = map.setOnTouchListener { view, event ->
        when (event.actionMasked) {
            // Sonst scrollt die Seite statt der Karte
            MotionEvent.ACTION_DOWN -> view.parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                following = false
                onTouched()
            }
        }
        false
    }

    fun nextStyle() {
        style = MapStyle.entries[(style.ordinal + 1) % MapStyle.entries.size]
    }

    fun showRoute(points: List<TripPoint>) {
        map.overlays.removeAll(routeLines.toSet())
        routeLines.clear()
        // Dunkler Rand darunter, damit helle Abschnitte auch auf heller Karte zu sehen sind
        if (points.size > 1) routeLines.add(routeLine(points, ContextCompat.getColor(map.context, R.color.background), 9f))
        SpeedColor.segments(points).forEach { (color, part) -> routeLines.add(routeLine(part, color, 5.5f)) }
        map.overlays.addAll(0, routeLines)
        map.invalidate()
    }

    private fun routeLine(points: List<TripPoint>, color: Int, width: Float) = Polyline(map).apply {
        outlinePaint.color = color
        outlinePaint.strokeWidth = map.dp(width)
        outlinePaint.strokeCap = Paint.Cap.ROUND
        outlinePaint.strokeJoin = Paint.Join.ROUND
        setPoints(points.map { GeoPoint(it.lat, it.lon) })
        infoWindow = null
        // Antippen soll die Karte bewegen und nicht an der Linie hängen bleiben
        setOnClickListener { _, _, _ -> false }
    }

    fun addMarker(lat: Double, lon: Double, icon: Int, onClick: (() -> Unit)? = null): Marker = Marker(map).apply {
        position = GeoPoint(lat, lon)
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        this.icon = ContextCompat.getDrawable(map.context, icon)
        infoWindow = null
        setOnMarkerClickListener { _, _ -> onClick?.invoke(); true }
        map.overlays.add(this)
    }

    /** Stelle in einer gespeicherten Fahrt. */
    fun showPosition(lat: Double, lon: Double) {
        marker(R.drawable.marker_position, lat, lon).position = GeoPoint(lat, lon)
        map.invalidate()
    }

    /** Eigenes Auto während der Fahrt. Gleitet zur neuen Position, statt jede Sekunde zu springen. */
    fun moveCar(lat: Double, lon: Double, bearing: Double?) {
        val car = marker(R.drawable.marker_arrow, lat, lon)
        car.isFlat = true
        val from = car.position
        val fromTurn = -car.rotation
        val turn = shortestTurn(fromTurn, (bearing ?: fromTurn.toDouble()).toFloat())
        val fromMap = map.mapOrientation
        val mapTurn = shortestTurn(fromMap, if (courseUp && bearing != null) -bearing.toFloat() else if (courseUp) fromMap else 0f)
        val turnMap = following && (courseUp || isRotated)
        animation?.cancel()
        animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MOVE_MS
            interpolator = LinearInterpolator()
            addUpdateListener {
                val share = it.animatedFraction
                car.position = GeoPoint(from.latitude + (lat - from.latitude) * share, from.longitude + (lon - from.longitude) * share)
                car.rotation = -(fromTurn + turn * share)
                if (following) {
                    if (turnMap) map.mapOrientation = fromMap + mapTurn * share
                    map.controller.setCenter(car.position)
                }
                map.invalidate()
            }
            start()
        }
    }

    private fun shortestTurn(from: Float, to: Float): Float = ((to - from) % 360 + 540) % 360 - 180

    private fun marker(icon: Int, lat: Double, lon: Double): Marker = position ?: addMarker(lat, lon, icon).also { position = it }

    fun centerOn(lat: Double, lon: Double) = map.controller.setCenter(GeoPoint(lat, lon))

    fun hidePosition() {
        animation?.cancel()
        position?.let { map.overlays.remove(it) }
        position = null
        map.invalidate()
    }

    fun faceNorth() {
        map.mapOrientation = 0f
    }

    fun zoomTo(level: Double) = map.controller.setZoom(level)

    fun fit(points: List<TripPoint>) {
        if (points.isEmpty()) return
        // Erst nach dem Aufbau der Ansicht kennt die Karte ihre Größe
        map.post {
            faceNorth()
            if (points.maxOf { it.lat } - points.minOf { it.lat } < 0.0005 && points.maxOf { it.lon } - points.minOf { it.lon } < 0.0005) {
                map.controller.setZoom(17.0)
                centerOn(points.first().lat, points.first().lon)
            } else {
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points.map { GeoPoint(it.lat, it.lon) }), false, map.dp(44f).toInt())
            }
        }
    }

    fun close() {
        animation?.cancel()
        map.onDetach()
    }

    companion object {
        private const val MOVE_MS = 950L

        /** Tests laden keine Karten aus dem Netz. */
        @VisibleForTesting
        var useNetwork = true

        /** Macht aus der hellen OpenStreetMap-Karte eine dunkle: umkehren und Farben zurücknehmen. */
        private val DARK_FILTER = ColorMatrixColorFilter(ColorMatrix().apply {
            setSaturation(0.15f)
            postConcat(ColorMatrix(floatArrayOf(
                -0.80f, 0f, 0f, 0f, 215f,
                0f, -0.78f, 0f, 0f, 215f,
                0f, 0f, -0.76f, 0f, 212f,
                0f, 0f, 0f, 1f, 0f
            )))
        })

        /** Vor dem Aufbau der ersten Karte aufrufen. */
        fun configure(context: Context) {
            val config = Configuration.getInstance()
            config.userAgentValue = context.packageName
            config.osmdroidBasePath = context.filesDir.resolve("osmdroid")
            config.osmdroidTileCache = context.cacheDir.resolve("tiles")
        }
    }
}
