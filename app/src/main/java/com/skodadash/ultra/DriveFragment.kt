package com.skodadash.ultra

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.skodadash.ultra.databinding.FragmentDriveBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Cockpit während der Fahrt: Karte, Tacho und die wichtigsten Werte. */
class DriveFragment : Fragment(R.layout.fragment_drive) {
    private var ui: FragmentDriveBinding? = null
    private var shownPoints = -1

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentDriveBinding.bind(view).also { this.ui = it }
        val map = TripMap(ui.map)
        map.zoomTo(16.0)
        shownPoints = -1

        ui.mapStyle.setOnClickListener {
            map.style = MapStyle.entries[(map.style.ordinal + 1) % MapStyle.entries.size]
            ui.attribution.text = if (map.style == MapStyle.SATELLITE) "© Esri" else "© OpenStreetMap"
        }
        ui.tripButton.setOnClickListener { if (TripService.isRunning) TripControl.stopTrip(requireContext()) else main.startTrip() }

        val settings = SettingsRepository(requireContext().applicationContext)
        viewLifecycleOwner.lifecycleScope.launch {
            val threshold = settings.getAutoTripThreshold()
            ui.autoInfo.text = "Ab $threshold km/h, Ende nach 2 Minuten Stillstand"
            ui.autoSwitch.isChecked = settings.getAutoTripEnabled()
            ui.autoSwitch.setOnCheckedChangeListener { _, checked -> lifecycleScope.launch { main.setAuto(checked) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            // Ohne laufende Fahrt zeigt die Karte den Parkplatz
            VehicleLocation.last(requireContext())?.let { if (!TripService.isRunning) map.showPosition(it.lat, it.lon, follow = true) }
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { TripService.live.collect { show(ui, map, it) } }
                launch {
                    while (true) {
                        TripService.live.value?.let { ui.liveDuration.value = TripFormat.stopwatch((System.currentTimeMillis() - it.startTime) / 1000) }
                        delay(1000)
                    }
                }
            }
        }
    }

    private fun show(ui: FragmentDriveBinding, map: TripMap, live: LiveTrip?) {
        val window = requireActivity().window
        if (live != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        ui.tripButton.text = if (live == null) "Fahrt starten" else "Fahrt beenden"
        ui.tripButton.setIconResource(if (live == null) R.drawable.ic_play else R.drawable.ic_stop)
        ui.tripButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (live == null) ui.root.accentColor() else ContextCompat.getColor(requireContext(), R.color.danger)
        )
        if (live == null) {
            ui.speedometer.reset()
            listOf(ui.liveDistance, ui.liveDuration, ui.liveAverage, ui.liveMax).forEach { it.value = VehicleText.UNKNOWN }
            ui.gpsQuality.text = "Bereit"
            ui.gpsIcon.setColorFilter(ContextCompat.getColor(requireContext(), R.color.text_muted))
            return
        }
        ui.speedometer.show(live.speedKmh)
        ui.liveDistance.value = TripFormat.distance(live.distanceMeters)
        ui.liveAverage.value = "${live.movingAverageKmh.roundToInt()}"
        ui.liveMax.value = "${live.maxSpeedKmh.roundToInt()}"

        val accuracy = live.accuracyMeters
        ui.gpsQuality.text = if (accuracy == null) "Suche Signal" else "GPS ± ${accuracy.roundToInt()} m"
        ui.gpsIcon.setColorFilter(ContextCompat.getColor(requireContext(), when {
            accuracy == null || accuracy > 30 -> R.color.danger
            accuracy > 12 -> R.color.warning
            else -> R.color.good
        }))

        if (live.track.size != shownPoints) {
            shownPoints = live.track.size
            map.showRoute(live.track)
            live.track.lastOrNull()?.let { map.showPosition(it.lat, it.lon, follow = true) }
        }
    }

    override fun onResume() {
        super.onResume()
        ui?.map?.onResume()
    }

    override fun onPause() {
        ui?.map?.onPause()
        super.onPause()
    }

    override fun onDestroyView() {
        requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui?.map?.onDetach()
        ui = null
        super.onDestroyView()
    }
}
