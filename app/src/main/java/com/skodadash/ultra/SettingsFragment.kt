package com.skodadash.ultra

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.skodadash.ultra.databinding.FragmentSettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsFragment : Fragment(R.layout.fragment_settings) {
    private val settings by lazy { SettingsRepository(requireContext().applicationContext) }
    private val storage by lazy { TripStorage.get(requireContext()) }

    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                requireContext().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Log.w(TAG, "Bild ist nach einem Neustart nicht mehr lesbar", e)
            }
            lifecycleScope.launch {
                settings.saveProfileImageUri(uri.toString())
                main.toast("Profilbild gespeichert")
            }
        }
    }

    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) runFileTask("Sicherung fehlgeschlagen") {
            val count = requireContext().contentResolver.openOutputStream(uri)?.use(storage::exportTo) ?: throw IOException("Ziel nicht beschreibbar")
            "$count Fahrten gesichert"
        }
    }

    private val readBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runFileTask("Einlesen fehlgeschlagen") {
            val result = requireContext().contentResolver.openInputStream(uri)?.use(storage::importFrom) ?: throw IOException("Datei nicht lesbar")
            when {
                result.added + result.alreadyThere == 0 -> "In der Datei sind keine Fahrten"
                else -> listOfNotNull(
                    "${result.added} Fahrten übernommen",
                    "${result.alreadyThere} waren schon da".takeIf { result.alreadyThere > 0 },
                    "${result.invalid} beschädigt".takeIf { result.invalid > 0 }
                ).joinToString(", ")
            }
        }
    }

    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) chooseCar() else main.toast("Ohne Bluetooth-Freigabe geht das nicht")
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentSettingsBinding.bind(view)
        viewLifecycleOwner.lifecycleScope.launch {
            fill(ui)
            listen(ui)
        }
    }

    private suspend fun fill(ui: FragmentSettingsBinding) {
        ui.model.setText(settings.getCarModel())
        ui.vin.setText(settings.getVin())
        ui.apiKey.setText(settings.getApiKey())
        ui.engine.check(when (settings.getEngineType()) {
            EngineType.COMBUSTION -> R.id.engineCombustion
            EngineType.ELECTRIC -> R.id.engineElectric
            EngineType.HYBRID -> R.id.engineHybrid
        })
        showSkoda(ui)
        ui.autoSwitch.isChecked = settings.getAutoTripEnabled()
        ui.threshold.check(when (settings.getAutoTripThreshold()) {
            10 -> R.id.threshold10
            25 -> R.id.threshold25
            else -> R.id.threshold15
        })
        ui.gpsOnly.isChecked = LocationSource.gpsOnly(requireContext())
        showCar(ui)
        showCosts(ui)
        ui.version.text = "SkodaDash ${requireContext().packageManager.getPackageInfo(requireContext().packageName, 0).versionName}"
        accentButtons(ui).forEach { (accent, button) -> button.setIconResource(if (accent == Accent.current(requireContext())) R.drawable.ic_check else 0) }
    }

    private fun accentButtons(ui: FragmentSettingsBinding) = mapOf(
        Accent.GREEN to ui.accentGreen, Accent.TEAL to ui.accentTeal, Accent.BLUE to ui.accentBlue,
        Accent.ORANGE to ui.accentOrange, Accent.VIOLET to ui.accentViolet
    )

    private fun listen(ui: FragmentSettingsBinding) {
        ui.skoda.setOnClickListener {
            ui.skodaForm.isVisible = !ui.skodaForm.isVisible
            ui.skodaArrow.rotation = if (ui.skodaForm.isVisible) 90f else 0f
        }
        ui.saveVehicle.setOnClickListener { lifecycleScope.launch { saveVehicle(ui) } }
        ui.engine.addOnButtonCheckedListener { _, id, checked ->
            if (checked) lifecycleScope.launch {
                val engine = when (id) {
                    R.id.engineElectric -> EngineType.ELECTRIC
                    R.id.engineHybrid -> EngineType.HYBRID
                    else -> EngineType.COMBUSTION
                }
                settings.saveEngineType(engine)
                VehicleCache.get(requireContext()).engine = engine
                SkodaWidgetProvider.updateAll(requireContext())
                showCosts(ui)
            }
        }
        ui.autoSwitch.setOnCheckedChangeListener { _, checked -> lifecycleScope.launch { main.setAuto(checked) } }
        ui.threshold.addOnButtonCheckedListener { _, id, checked ->
            if (checked) lifecycleScope.launch {
                settings.saveAutoTripThreshold(when (id) {
                    R.id.threshold10 -> 10
                    R.id.threshold25 -> 25
                    else -> 15
                })
                // Die laufende Erkennung übernimmt die neue Schwelle sofort
                if (AutoTripService.isRunning) TripControl.startAuto(requireContext())
            }
        }
        ui.bluetooth.setOnClickListener {
            val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            if (needed) bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT) else chooseCar()
        }
        ui.gpsOnly.setOnCheckedChangeListener { _, checked ->
            LocationSource.setGpsOnly(requireContext(), checked)
            main.toast("Gilt ab der nächsten Fahrt")
        }
        ui.saveCosts.setOnClickListener { lifecycleScope.launch { saveCosts(ui) } }
        accentButtons(ui).forEach { (accent, button) ->
            button.setOnClickListener {
                Accent.save(requireContext(), accent)
                requireActivity().recreate()
            }
        }
        ui.pickImage.setOnClickListener { pickImage.launch(arrayOf("image/*")) }
        ui.backup.setOnClickListener {
            createBackup.launch("SkodaDash-Fahrten-${SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date())}.zip")
        }
        ui.restore.setOnClickListener { readBackup.launch(arrayOf("application/zip", "application/octet-stream")) }
        ui.deleteTrips.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Alle Fahrten löschen")
                .setMessage("Das lässt sich nicht rückgängig machen. Erstelle vorher am besten eine Sicherung.")
                .setPositiveButton("Löschen") { _, _ ->
                    storage.clearAll()
                    main.toast("Alle Fahrten gelöscht")
                }
                .setNegativeButton("Abbrechen", null)
                .show()
        }
        ui.logout.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Skoda trennen")
                .setMessage("API-Key und FIN werden gelöscht. Deine Fahrten bleiben.")
                .setPositiveButton("Trennen") { _, _ -> disconnect(ui) }
                .setNegativeButton("Abbrechen", null)
                .show()
        }
    }

    private suspend fun showSkoda(ui: FragmentSettingsBinding) {
        val connected = settings.isConnected()
        ui.skodaTitle.text = if (connected) "Skoda verbunden" else "Skoda verbinden"
        ui.logout.isVisible = connected
        ui.rateLimit.isVisible = connected
        ui.rateLimit.text = RateLimiter.get(requireContext()).statusText()
    }

    private suspend fun saveVehicle(ui: FragmentSettingsBinding) {
        val context = requireContext()
        val vin = ui.vin.text.toString().trim().uppercase()
        val key = ui.apiKey.text.toString().trim()
        if (key.length < 10 || vin.length < 10) {
            main.toast("Bitte FIN und API-Key vollständig eingeben")
            return
        }
        try {
            // Andere Zugangsdaten heißen anderes Auto, die alten Werte gelten dann nicht mehr
            if (vin != settings.getVin() || key != settings.getApiKey()) VehicleCache.get(context).clear()
            settings.saveApiKey(key)
            settings.saveVin(vin)
            settings.saveCarModel(ui.model.text.toString().trim().ifEmpty { "Skoda" })
            showSkoda(ui)
            main.toast("Verbunden")
        } catch (e: GeneralSecurityException) {
            Log.e(TAG, "Zugangsdaten nicht gespeichert", e)
            main.toast("Speichern fehlgeschlagen: Gerät kann nicht verschlüsseln")
        }
        SkodaWidgetProvider.updateAll(context)
    }

    private suspend fun showCosts(ui: FragmentSettingsBinding) {
        val engine = settings.getEngineType()
        val costs = settings.getCosts()
        ui.fuelRow.isVisible = engine != EngineType.ELECTRIC
        ui.powerRow.isVisible = engine != EngineType.COMBUSTION
        ui.liters.setText(NumberInput.format(costs.litersPer100Km))
        ui.fuelPrice.setText(NumberInput.format(costs.euroPerLiter))
        ui.kwh.setText(NumberInput.format(costs.kwhPer100Km))
        ui.powerPrice.setText(NumberInput.format(costs.euroPerKwh))
    }

    private suspend fun saveCosts(ui: FragmentSettingsBinding) {
        fun read(field: EditText) = NumberInput.parse(field.text.toString())
        val values = listOf(ui.liters, ui.kwh, ui.fuelPrice, ui.powerPrice).map(::read)
        if (values.any { it == null }) {
            main.toast("Bitte gültige Zahlen eingeben")
            return
        }
        settings.saveCosts(CostSettings(values[0]!!, values[1]!!, values[2]!!, values[3]!!))
        main.toast("Gespeichert")
    }

    private fun showCar(ui: FragmentSettingsBinding) {
        val name = BluetoothReceiver.carName(requireContext())
        ui.bluetoothInfo.text = name.ifEmpty { "Aus" }
    }

    @SuppressLint("MissingPermission") // Wird vor dem Aufruf geprüft
    private fun chooseCar() {
        val devices = requireContext().getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .map { it.address to (it.name ?: it.address) }.sortedBy { it.second.lowercase() }
        if (devices.isEmpty()) {
            main.toast("Kein gekoppeltes Gerät gefunden. Ist Bluetooth an?")
            return
        }
        val current = BluetoothReceiver.carAddress(requireContext())
        val names = listOf("Aus") + devices.map { it.second }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Welches Gerät ist dein Auto?")
            .setSingleChoiceItems(names.toTypedArray(), devices.indexOfFirst { it.first == current } + 1) { dialog, index ->
                val device = devices.getOrNull(index - 1)
                BluetoothReceiver.setCar(requireContext(), device?.first.orEmpty(), device?.second.orEmpty())
                view?.let { showCar(FragmentSettingsBinding.bind(it)) }
                dialog.dismiss()
                if (device != null) main.explainBackgroundLocation(once = false)
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun runFileTask(failure: String, task: () -> String) {
        lifecycleScope.launch {
            val message = try {
                withContext(Dispatchers.IO) { task() }
            } catch (e: IOException) {
                Log.e(TAG, failure, e)
                failure
            } catch (e: SecurityException) {
                Log.e(TAG, failure, e)
                failure
            }
            main.toast(message)
        }
    }

    private fun disconnect(ui: FragmentSettingsBinding) {
        lifecycleScope.launch {
            settings.disconnect()
            VehicleCache.get(requireContext()).clear()
            SkodaWidgetProvider.updateAll(requireContext())
            ui.vin.text = null
            ui.apiKey.text = null
            showSkoda(ui)
            main.toast("Getrennt")
        }
    }

    private companion object {
        const val TAG = "SettingsFragment"
    }
}

/** Zahlen mit Komma oder Punkt. */
object NumberInput {
    fun parse(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..1000.0 }
    fun format(value: Double): String = java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString().replace('.', ',')
}
