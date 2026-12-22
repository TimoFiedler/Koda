package com.skodadash.ultra

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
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

/** Cockpit während der Fahrt: Karte, Tacho, G-Kräfte und die wichtigsten Werte. */
class DriveFragment : Fragment(R.layout.fragment_drive) {
    private var ui: FragmentDriveBinding? = null
    private var map: TripMap? = null
    private var shownPoints = -1

    private val leaveFullscreen = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setFullscreen(false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentDriveBinding.bind(view).also { this.ui = it }
        val map = TripMap(ui.map).also { this.map = it }
        map.zoomTo(17.0)
        shownPoints = -1
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, leaveFullscreen)

        map.onTouched = { ui.mapFollow.isVisible = true }
        ui.mapFollow.setOnClickListener {
            map.following = true
            ui.mapFollow.isVisible = false
            TripService.live.value?.let { moveCar(map, it) } ?: showParking(map)
        }
        ui.mapStyle.setOnClickListener {
            map.nextStyle()
            ui.attribution.text = map.attribution
        }
        ui.mapRotate.setOnClickListener {
            map.courseUp = !map.courseUp
            if (!map.courseUp) map.faceNorth()
            ui.mapRotate.iconTint = ColorStateList.valueOf(if (map.courseUp) ui.root.accentColor() else ContextCompat.getColor(requireContext(), R.color.text))
            map.following = true
            ui.mapFollow.isVisible = false
            TripService.live.value?.let { moveCar(map, it) }
        }
        ui.mapFull.setOnClickListener { setFullscreen(ui.panel.isVisible) }
        ui.tripButton.setOnClickListener { if (TripService.isRunning) TripControl.stopTrip(requireContext()) else main.startTrip() }

        val settings = SettingsRepository(requireContext().applicationContext)
        viewLifecycleOwner.lifecycleScope.launch {
            ui.autoSwitch.isChecked = settings.getAutoTripEnabled()
            ui.autoSwitch.setOnCheckedChangeListener { _, checked -> lifecycleScope.launch { main.setAuto(checked) } }
        }
        if (!TripService.isRunning) showParking(map)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { TripService.live.collect { show(ui, map, it) } }
                launch {
                    while (true) {
                        val live = TripService.live.value
                        if (live != null) TripService.gNow.let { (lateral, longitudinal) -> ui.gforce.show(lateral, longitudinal) }
                        delay(66)
                    }
                }
                launch {
                    while (true) {
                        TripService.live.value?.let { showDuration(ui, it) }
                        delay(1000)
                    }
                }
            }
        }
    }

    /** Ohne laufende Fahrt zeigt die Karte, wo das Auto steht. */
    private fun showParking(map: TripMap) {
        viewLifecycleOwner.lifecycleScope.launch {
            VehicleLocation.last(requireContext())?.let {
                if (TripService.isRunning) return@let
                map.showPosition(it.lat, it.lon)
                map.centerOn(it.lat, it.lon)
            }
        }
    }

    private fun setFullscreen(full: Boolean) {
        val ui = ui ?: return
        ui.panel.isVisible = !full
        ui.compact.isVisible = full && TripService.live.value != null
        ui.mapFull.setIconResource(if (full) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen)
        leaveFullscreen.isEnabled = full
    }

    private fun showDuration(ui: FragmentDriveBinding, live: LiveTrip) {
        val text = TripFormat.stopwatch((System.currentTimeMillis() - live.startTime) / 1000)
        ui.liveDuration.value = text
        ui.compactDuration.text = text
    }

    private fun moveCar(map: TripMap, live: LiveTrip) {
        live.position?.let { map.moveCar(it.lat, it.lon, live.bearingDeg) }
    }

    private fun show(ui: FragmentDriveBinding, map: TripMap, live: LiveTrip?) {
        val window = requireActivity().window
        if (live != null) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        ui.live.isVisible = live != null
        ui.autoRow.isVisible = live == null
        ui.compact.isVisible = live != null && !ui.panel.isVisible
        ui.tripButton.text = if (live == null) "Fahrt starten" else "Fahrt beenden"
        ui.tripButton.setIconResource(if (live == null) R.drawable.ic_play else R.drawable.ic_stop)
        ui.tripButton.backgroundTintList = ColorStateList.valueOf(if (live == null) ui.root.accentColor() else color(R.color.danger))
        if (live == null) {
            ui.gpsQuality.text = "Bereit"
            ui.gpsIcon.setColorFilter(color(R.color.text_muted))
            if (shownPoints >= 0) {
                // Fahrt eben beendet
                map.showRoute(emptyList())
                map.hidePosition()
                map.faceNorth()
                shownPoints = -1
                setFullscreen(false)
                ui.speedometer.reset()
                showParking(map)
            }
            return
        }
        ui.speedometer.show(live.speedKmh)
        ui.trail.show(live.recentSpeeds)
        ui.liveDistance.value = TripFormat.distance(live.distanceMeters)
        ui.liveAverage.value = "${live.movingAverageKmh.roundToInt()}"
        ui.liveMax.value = "${live.maxSpeedKmh.roundToInt()}"
        ui.liveAltitude.value = live.altitude?.let { "${it.roundToInt()} m" } ?: VehicleText.UNKNOWN
        ui.liveSlope.value = live.slopePercent?.let { "${it.roundToInt()} %" } ?: VehicleText.UNKNOWN
        ui.liveBrakes.value = "${live.brakes}"
        ui.liveCurves.value = "${live.curves}"
        ui.compactSpeed.text = "${live.speedKmh.roundToInt()}"
        ui.compactDistance.text = TripFormat.distance(live.distanceMeters)
        showDuration(ui, live)

        val accuracy = live.accuracyMeters
        ui.gpsQuality.text = if (accuracy == null) "Suche Signal" else "± ${accuracy.roundToInt()} m"
        ui.gpsIcon.setColorFilter(color(when {
            accuracy == null || accuracy > 30 -> R.color.danger
            accuracy > 12 -> R.color.warning
            else -> R.color.good
        }))

        if (shownPoints < 0) {
            // Der Parkplatz-Punkt weicht dem Auto
            map.hidePosition()
            shownPoints = 0
        }
        if (live.track.size != shownPoints) {
            shownPoints = live.track.size
            map.showRoute(live.track)
        }
        moveCar(map, live)
    }

    private fun color(id: Int) = ContextCompat.getColor(requireContext(), id)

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
        map?.close()
        map = null
        ui = null
        super.onDestroyView()
    }
}
