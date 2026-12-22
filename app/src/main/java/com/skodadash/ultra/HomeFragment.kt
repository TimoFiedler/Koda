package com.skodadash.ultra

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.skodadash.ultra.databinding.FragmentHomeBinding
import com.skodadash.ultra.databinding.ItemTripBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

/** Übersicht über die Fahrten. Fahrzeugdaten kommen nur dazu, wenn ein Skoda verbunden ist. */
class HomeFragment : Fragment(R.layout.fragment_home) {
    private val settings by lazy { SettingsRepository(requireContext().applicationContext) }
    private val vehicles by lazy { VehicleRepository.get(requireContext()) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentHomeBinding.bind(view)
        ui.refresh.setOnClickListener { viewLifecycleOwner.lifecycleScope.launch { loadVehicle(ui, force = true) } }
        ui.drive.setOnClickListener { if (TripService.isRunning || main.startTrip()) main.openTab(MainActivity.TAB_DRIVE) }
        ui.profileImage.setOnClickListener { main.openTab(MainActivity.TAB_SETTINGS) }

        viewLifecycleOwner.lifecycleScope.launch {
            val connected = settings.isConnected()
            ui.screenTitle.text = if (connected) settings.getCarModel() else "Übersicht"
            ui.vehicleCard.isVisible = connected
            ui.refresh.isVisible = connected
            ui.status.isVisible = connected
            val image = settings.getProfileImageUri()
            ui.profileImage.isVisible = image.isNotEmpty()
            // Nicht lesbare Bilder meldet setImageURI selbst im Log und zeigt nichts an
            if (image.isNotEmpty()) ui.profileImage.setImageURI(Uri.parse(image))
            if (connected) loadVehicle(ui, force = false)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Nach dem Ende einer Fahrt sind Werte und Parkplatz neu
                TripService.live.map { it != null }.distinctUntilChanged().collect { running ->
                    ui.drive.text = if (running) "Zur laufenden Fahrt" else "Fahrt starten"
                    ui.drive.setIconResource(if (running) R.drawable.ic_nav_drive else R.drawable.ic_play)
                    loadTrips(ui)
                }
            }
        }
    }

    private suspend fun loadTrips(ui: FragmentHomeBinding) {
        val storage = TripStorage.get(requireContext())
        val trips = try {
            withContext(Dispatchers.IO) { storage.getTrips() }
        } catch (e: IOException) {
            Log.e("HomeFragment", "Fahrten nicht lesbar", e)
            emptyList()
        }
        TripSummary.update(requireContext(), trips)
        val today = trips.filter { TripFormat.isToday(it.startTime) }
        ui.todayDistance.value = TripFormat.distance(today.sumOf { it.distanceMeters })
        ui.todayTime.value = TripFormat.duration(today.sumOf { it.durationSec })
        ui.todayTrips.value = "${today.size}"

        val week = PeriodStats.of(trips, StatsPeriod.WEEK)
        ui.weekDistance.text = TripFormat.distance(week.stats.totalKm * 1000)
        ui.weekChange.text = week.changePercent?.let { "${if (it > 0) "+" else ""}$it %" }
        ui.weekChart.show(week.bars, StatsMetric.DISTANCE::format)

        ui.lastTripsTitle.isVisible = trips.isNotEmpty()
        ui.lastTrips.removeAllViews()
        trips.takeLast(3).reversed().forEach { ItemTripBinding.inflate(layoutInflater, ui.lastTrips, true).show(it) }

        val last = trips.lastOrNull()
        val parked = last?.preview?.lastOrNull()
        ui.parkingCard.isVisible = parked != null && !TripService.isRunning
        if (last != null && parked != null) {
            ui.parkingInfo.text = TripFormat.dayAndClock(last.endTime ?: last.startTime)
            ui.parkingNavigate.setOnClickListener { navigateTo(parked) }
        }
    }

    private fun navigateTo(place: GeoPosition) {
        val position = String.format(Locale.US, "%.6f,%.6f", place.lat, place.lon)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$position?q=$position(Mein Auto)")))
        } catch (e: ActivityNotFoundException) {
            Log.w("HomeFragment", "Keine Karten-App", e)
            main.toast("Keine Karten-App gefunden")
        }
    }

    private suspend fun loadVehicle(ui: FragmentHomeBinding, force: Boolean) {
        showVehicle(ui, vehicles.cached())
        if (!vehicles.needsRefresh(force) && !vehicles.isBusy) return
        ui.refresh.isEnabled = false
        try {
            vehicles.refresh(force)
            showVehicle(ui, vehicles.cached())
            SkodaWidgetProvider.updateAll(requireContext())
        } catch (e: ApiException) {
            Log.w("HomeFragment", "Abruf fehlgeschlagen: ${e.message}")
            ui.status.text = e.message
        } finally {
            ui.refresh.isEnabled = true
        }
    }

    private suspend fun showVehicle(ui: FragmentHomeBinding, snapshot: VehicleSnapshot?) {
        val data = snapshot?.data
        val level = VehicleText.level(data, settings.getEngineType())
        ui.gauge.show(level.percent, level.label)
        ui.range.text = VehicleText.kilometers(data?.rangeKm)
        ui.odometer.text = VehicleText.kilometers(data?.odometerKm)
        ui.lock.text = if (data == null) VehicleText.UNKNOWN else VehicleText.lock(data.doorsLocked)
        ui.lockIcon.setImageResource(if (data?.doorsLocked == false) R.drawable.ic_lock_open else R.drawable.ic_lock)
        val charging = VehicleText.charging(data?.chargingState)
        // Ein Verbrenner hat nichts zu laden
        ui.chargingRow.isVisible = charging != null
        ui.charging.text = charging
        ui.status.text = when {
            snapshot == null -> "Noch keine Daten"
            snapshot.fetchedAt == 0L -> "Älterer Stand"
            else -> TripFormat.dayAndClock(snapshot.fetchedAt)
        }
    }
}
