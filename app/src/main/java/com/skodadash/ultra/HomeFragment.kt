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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

class HomeFragment : Fragment(R.layout.fragment_home) {
    private val settings by lazy { SettingsRepository(requireContext().applicationContext) }
    private val vehicles by lazy { VehicleRepository.get(requireContext()) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentHomeBinding.bind(view)
        ui.refresh.setOnClickListener { loadVehicle(ui, force = true) }
        ui.connect.setOnClickListener { main.openTab(MainActivity.TAB_SETTINGS) }
        ui.drive.setOnClickListener { if (TripService.isRunning || main.startTrip()) main.openTab(MainActivity.TAB_DRIVE) }
        ui.profileImage.setOnClickListener { main.openTab(MainActivity.TAB_SETTINGS) }

        viewLifecycleOwner.lifecycleScope.launch {
            ui.carName.text = settings.getCarModel()
            val image = settings.getProfileImageUri()
            ui.profileImage.isVisible = image.isNotEmpty()
            // Nicht lesbare Bilder meldet setImageURI selbst im Log und zeigt nichts an
            if (image.isNotEmpty()) ui.profileImage.setImageURI(Uri.parse(image))
        }
        loadVehicle(ui, force = false)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Nach dem Ende einer Fahrt sind Wochenwerte und Parkplatz neu
                TripService.live.map { it != null }.distinctUntilChanged().collect { running ->
                    ui.drive.text = if (running) "Fahrt läuft, ansehen" else "Fahrt starten"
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
        val week = PeriodStats.of(trips, StatsPeriod.WEEK)
        ui.weekDistance.text = TripFormat.distance(week.stats.totalKm * 1000)
        ui.weekInfo.text = listOfNotNull(
            if (week.stats.trips.size == 1) "1 Fahrt" else "${week.stats.trips.size} Fahrten",
            week.changePercent?.let { "${if (it > 0) "+" else ""}$it % zur Vorwoche" }
        ).joinToString(" · ")
        ui.weekChart.show(week.bars)

        val last = trips.lastOrNull()
        ui.lastTripTitle.isVisible = last != null
        ui.lastTrip.root.isVisible = last != null
        last?.let(ui.lastTrip::show)

        val parked = last?.preview?.lastOrNull()
        ui.parkingCard.isVisible = parked != null && !TripService.isRunning
        if (last != null && parked != null) {
            ui.parkingInfo.text = "Abgestellt: ${TripFormat.dayAndClock(last.endTime ?: last.startTime)}"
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

    private fun loadVehicle(ui: FragmentHomeBinding, force: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            val connected = settings.isConnected()
            ui.connectCard.isVisible = !connected
            ui.vehicleCard.isVisible = connected
            ui.refresh.isVisible = connected
            showVehicle(ui, vehicles.cached())
            if (!connected) {
                ui.status.text = "Noch nicht mit dem Auto verbunden"
                return@launch
            }
            if (!vehicles.needsRefresh(force) && !vehicles.isBusy) return@launch
            ui.status.text = "Wird aktualisiert"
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
        (ui.charging.parent.parent as View).isVisible = charging != null
        ui.charging.text = charging
        ui.status.text = when {
            snapshot == null -> "Noch keine Daten"
            snapshot.fetchedAt == 0L -> "Älterer Stand"
            else -> "Stand: ${TripFormat.dayAndClock(snapshot.fetchedAt)}"
        }
    }
}
