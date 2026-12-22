package com.skodadash.ultra

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

enum class MapStyle(val label: String) { DARK("Dunkel"), LIGHT("Karte"), SATELLITE("Satellit") }

/** Karte mit nach Tempo gefärbter Route. Für Cockpit und Detailansicht. */
class TripMap(private val map: MapView) {
    private var position: Marker? = null
    private val routeLines = ArrayList<Polyline>()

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

    init {
        map.setUseDataConnection(useNetwork)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.setBackgroundColor(ContextCompat.getColor(map.context, R.color.surface))
        map.minZoomLevel = 3.0
        style = MapStyle.DARK
        keepGestures()
    }

    /** Sonst scrollt die Seite statt der Karte. */
    @SuppressLint("ClickableViewAccessibility")
    private fun keepGestures() = map.setOnTouchListener { view, event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN) view.parent.requestDisallowInterceptTouchEvent(true)
        false
    }

    fun showRoute(points: List<TripPoint>) {
        map.overlays.removeAll(routeLines)
        routeLines.clear()
        SpeedColor.segments(points).forEach { (color, part) ->
            routeLines.add(Polyline(map).apply {
                outlinePaint.color = color
                outlinePaint.strokeWidth = map.dp(5f)
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
                setPoints(part.map { GeoPoint(it.lat, it.lon) })
                infoWindow = null
            })
        }
        map.overlays.addAll(0, routeLines)
        map.invalidate()
    }

    fun addMarker(lat: Double, lon: Double, icon: Int, onClick: (() -> Unit)? = null): Marker = Marker(map).apply {
        position = GeoPoint(lat, lon)
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        this.icon = ContextCompat.getDrawable(map.context, icon)
        infoWindow = null
        setOnMarkerClickListener { _, _ -> onClick?.invoke(); true }
        map.overlays.add(this)
    }

    fun showPosition(lat: Double, lon: Double, follow: Boolean) {
        val marker = position ?: addMarker(lat, lon, R.drawable.marker_position).also { position = it }
        marker.position = GeoPoint(lat, lon)
        if (follow) map.controller.setCenter(marker.position)
        map.invalidate()
    }

    fun hidePosition() {
        position?.let { map.overlays.remove(it) }
        position = null
        map.invalidate()
    }

    fun zoomTo(level: Double) = map.controller.setZoom(level)

    fun fit(points: List<TripPoint>) {
        if (points.isEmpty()) return
        // Erst nach dem Aufbau der Ansicht kennt die Karte ihre Größe
        map.post {
            if (points.maxOf { it.lat } - points.minOf { it.lat } < 0.0005 && points.maxOf { it.lon } - points.minOf { it.lon } < 0.0005) {
                map.controller.setZoom(17.0)
                map.controller.setCenter(GeoPoint(points.first().lat, points.first().lon))
            } else {
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points.map { GeoPoint(it.lat, it.lon) }), false, map.dp(52f).toInt())
            }
        }
    }

    companion object {
        /** Tests laden keine Karten aus dem Netz. */
        @androidx.annotation.VisibleForTesting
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
