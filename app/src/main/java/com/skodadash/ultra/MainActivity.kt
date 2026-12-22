package com.skodadash.ultra

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.tabs.TabLayout
import com.skodadash.ultra.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException

class MainActivity : AppCompatActivity() {

    private companion object {
        const val TAG = "MainActivity"
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: SettingsRepository
    private lateinit var vehicles: VehicleRepository
    private var trackingJob: Job? = null
    private var currentTab = 0
    private var reloadTrips: (() -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        // Beim allerersten Start läuft die Abfrage noch, während die Erkennung schon starten wollte
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            lifecycleScope.launch { if (settings.getAutoTripEnabled() && !AutoTripService.isRunning) enableAuto() }
        }
    }

    private val backgroundLocationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) AutoStartNotice.hide(this)
    }

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            try {
                contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Log.w(TAG, "Bild ist nach einem Neustart nicht mehr lesbar", e)
            }
            lifecycleScope.launch {
                settings.saveProfileImageUri(it.toString())
                Toast.makeText(this@MainActivity, "Profilbild gespeichert", Toast.LENGTH_SHORT).show()
                if (currentTab == 0) showDashboard()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = SettingsRepository(this@MainActivity)
        vehicles = VehicleRepository.get(this)

        lifecycleScope.launch {
            applyCustomColors()
        }

        val perms = listOfNotNull(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
        ).filter { ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED }
        if (perms.isNotEmpty()) permissionLauncher.launch(perms.toTypedArray())

        lifecycleScope.launch { recoverInterruptedTrip() }

        lifecycleScope.launch {
            // Das Widget liest den Antrieb aus dem Zwischenspeicher
            VehicleCache.get(this@MainActivity).engine = settings.getEngineType()
            val apiKey = settings.getApiKey()
            val vin = settings.getVin()
            if (apiKey.isEmpty() || vin.isEmpty()) {
                showLogin()
            } else {
                showDashboard()
                if (settings.getAutoTripEnabled()) enableAuto()
            }
        }

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                trackingJob?.cancel()
                currentTab = tab?.position ?: 0
                when (currentTab) {
                    0 -> showDashboard()
                    1 -> showTrips()
                    2 -> showSettings()
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    override fun onResume() {
        super.onResume()
        // Nach dem Löschen oder Umbenennen in der Detailansicht wäre die Liste sonst veraltet
        if (currentTab == 1) reloadTrips?.invoke()
        lifecycleScope.launch { applyCustomColors() }
    }

    override fun onDestroy() {
        trackingJob?.cancel()
        super.onDestroy()
    }

    private suspend fun applyCustomColors() {
        val bgHex = settings.getCustomBgHex().ifEmpty { settings.getAppTheme() }
        val accentHex = settings.getCustomAccentHex().ifEmpty { settings.getWidgetAccent() }
        getSharedPreferences("theme_cache", MODE_PRIVATE).edit().apply {
            ColorHelper.parseColor(bgHex)?.let { putInt("bg_color", it) }
            ColorHelper.parseColor(accentHex)?.let { putInt("accent_color", it) }
            putString("bg_hex", bgHex)
            putString("accent_hex", accentHex)
            apply()
        }
        // Das dunkle Design hat immer schwarzen Hintergrund
        binding.root.setBackgroundColor(Color.BLACK)
    }

    private fun askForLocation() {
        Toast.makeText(this, "Bitte genauen Standort freigeben, ohne GPS geht keine Aufzeichnung", Toast.LENGTH_LONG).show()
        permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    /** Startet die Auto-Erkennung. Liefert false, wenn erst eine Freigabe nötig ist. */
    private fun enableAuto(): Boolean {
        if (!TripControl.startAuto(this)) {
            askForLocation()
            return false
        }
        AutoStartNotice.hide(this)
        explainBackgroundLocation()
        return true
    }

    /** Einmalige Erklärung. Ohne diese Freigabe startet die Erkennung nach einem Neustart nicht von allein. */
    private fun explainBackgroundLocation() {
        val hints = getSharedPreferences("hints", MODE_PRIVATE)
        if (TripControl.hasBackgroundLocation(this) || hints.getBoolean("background_location", false)) return
        hints.edit().putBoolean("background_location", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Standort \"Immer zulassen\"")
            .setMessage("Damit die Auto-Erkennung auch nach einem Neustart des Handys von allein startet, braucht sie den Standort \"Immer zulassen\". Ohne diese Freigabe musst du die App nach einem Neustart einmal öffnen. Die Daten bleiben auf dem Handy.")
            .setPositiveButton("Freigeben") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }
            }
            .setNegativeButton("Nicht jetzt", null)
            .show()
    }

    /** Setzt eine von Android abgebrochene Fahrt fort oder schließt sie ab, wenn sie länger her ist. */
    private suspend fun recoverInterruptedTrip() {
        if (TripService.isRunning) return
        try {
            val activeTrip = ActiveTripStore.get(this)
            val restored = withContext(Dispatchers.IO) { activeTrip.load() } ?: return
            if (ActiveTripStore.canResume(restored.savedAt, System.currentTimeMillis()) && TripControl.resumeTrip(this)) return
            withContext(Dispatchers.IO) { activeTrip.finishInto(TripStorage.get(this@MainActivity)) }
            Toast.makeText(this, "Unterbrochene Fahrt wurde gesichert", Toast.LENGTH_LONG).show()
            if (currentTab == 1) reloadTrips?.invoke()
        } catch (e: IOException) {
            Log.e(TAG, "Unterbrochene Fahrt konnte nicht gesichert werden", e)
        }
    }

    private fun showLogin() {
        binding.content.removeAllViews()
        val view = layoutInflater.inflate(R.layout.layout_login, binding.content, false)
        val etApiKey = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etApiKey)
        val etVin = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etVin)
        val btnLogin = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnLogin)
        val tvHelp = view.findViewById<TextView>(R.id.tvHelp)
        val rgEngine = view.findViewById<android.widget.RadioGroup>(R.id.rgEngineType)

        tvHelp.text = "1. MySkoda App oeffnen\n2. Profil -> Drittanbieter-Zugriff\n3. API-Key erstellen\n4. FIN und Key eingeben\n\nMinimal und genau - nur GPS, keine Netzwerk Ortung"

        lifecycleScope.launch {
            etApiKey.setText(settings.getApiKey())
            etVin.setText(settings.getVin())
            rgEngine.check(when (settings.getEngineType()) {
                EngineType.COMBUSTION -> R.id.rbCombustion
                EngineType.HYBRID -> R.id.rbHybrid
                EngineType.ELECTRIC -> R.id.rbElectric
            })
        }

        btnLogin.setOnClickListener {
            val key = etApiKey.text.toString().trim()
            val vin = etVin.text.toString().trim().uppercase()
            if (key.length < 10 || vin.length < 10) {
                Toast.makeText(this@MainActivity, "Bitte gueltige Werte", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val engineType = when (rgEngine.checkedRadioButtonId) {
                R.id.rbElectric -> EngineType.ELECTRIC
                R.id.rbHybrid -> EngineType.HYBRID
                else -> EngineType.COMBUSTION
            }
            lifecycleScope.launch {
                if (!saveCredentials(key, vin)) return@launch
                saveEngine(engineType)
                Toast.makeText(this@MainActivity, "Gespeichert", Toast.LENGTH_SHORT).show()
                // Nach dem Abmelden steht der Reiter noch auf Profil
                if (currentTab == 0) showDashboard() else binding.tabLayout.getTabAt(0)?.select()
            }
        }
        binding.content.addView(view)
    }

    /**
     * Speichert Zugangsdaten. Gehören sie zu einem anderen Auto, sind die alten Werte ungültig.
     * @return false, wenn das Gerät sie nicht verschlüsseln kann
     */
    private suspend fun saveCredentials(apiKey: String, vin: String): Boolean {
        if (vin != settings.getVin() || apiKey != settings.getApiKey()) {
            VehicleCache.get(this).clear()
            SkodaWidgetProvider.updateAll(this)
        }
        return try {
            settings.saveApiKey(apiKey)
            settings.saveVin(vin)
            true
        } catch (e: GeneralSecurityException) {
            Log.e(TAG, "Zugangsdaten nicht gespeichert", e)
            Toast.makeText(this, "Speichern fehlgeschlagen: Gerät kann nicht verschlüsseln", Toast.LENGTH_LONG).show()
            false
        }
    }

    private suspend fun saveEngine(engine: EngineType) {
        settings.saveEngineType(engine)
        VehicleCache.get(this).engine = engine
        SkodaWidgetProvider.updateAll(this)
    }

    private fun showDashboard() {
        binding.content.removeAllViews()
        val view = layoutInflater.inflate(R.layout.layout_dashboard, binding.content, false)
        binding.content.addView(view)

        val tvStatus = view.findViewById<TextView>(R.id.tvStatus)
        val tvBattery = view.findViewById<TextView>(R.id.tvBattery)
        val tvBatteryLabel = view.findViewById<TextView>(R.id.tvBatteryLabel)
        val tvRange = view.findViewById<TextView>(R.id.tvRange)
        val tvRangeTile = view.findViewById<TextView>(R.id.tvRangeTile)
        val tvOdo = view.findViewById<TextView>(R.id.tvOdo)
        val tvLock = view.findViewById<TextView>(R.id.tvLock)
        val tvCharging = view.findViewById<TextView>(R.id.tvCharging)
        val tvEngineBadge = view.findViewById<TextView>(R.id.tvEngineBadge)
        val tvEngineBadge2 = view.findViewById<TextView>(R.id.tvEngineBadge2)
        val tvAutoStatus = view.findViewById<TextView>(R.id.tvAutoStatus)
        val btnRefresh = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnRefresh)
        val btnStartTrip = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnStartTrip)
        val btnStopTrip = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnStopTrip)
        val swAutoTrip = view.findViewById<SwitchCompat>(R.id.swAutoTrip)
        val tvRateLimit = view.findViewById<TextView>(R.id.tvRateLimit)
        val ivProfile = view.findViewById<ImageView>(R.id.ivProfile)
        val tvCarModelLabel = view.findViewById<TextView>(R.id.tvCarModelLabel)

        var initializing = true
        lifecycleScope.launch {
            val carModel = settings.getCarModel()
            tvEngineBadge.text = carModel.uppercase()
            tvEngineBadge2.text = carModel.uppercase()

            val profileUri = settings.getProfileImageUri()
            if (profileUri.isNotEmpty()) {
                // Nicht lesbare Bilder meldet setImageURI selbst im Log und zeigt nichts an
                ivProfile.setImageURI(Uri.parse(profileUri))
            }

            swAutoTrip.isChecked = settings.getAutoTripEnabled()
            tvAutoStatus.text = if (settings.getAutoTripEnabled()) "Auto an" else "Auto aus"
            tvRateLimit.text = RateLimiter.get(this@MainActivity).statusText()
            initializing = false
        }

        ivProfile.setOnClickListener {
            imagePickerLauncher.launch(arrayOf("image/*"))
        }

        val carModelClickListener = View.OnClickListener {
            val editText = EditText(this@MainActivity)
            editText.hint = "z.B. SCALA, OCTAVIA"
            lifecycleScope.launch {
                editText.setText(settings.getCarModel())
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Auto Modell")
                .setMessage("Welches Auto hast du? z.B. Scala")
                .setView(editText)
                .setPositiveButton("Speichern") { _, _ ->
                    val model = editText.text.toString().trim().ifEmpty { "SCALA" }
                    lifecycleScope.launch {
                        settings.saveCarModel(model)
                        tvEngineBadge.text = model.uppercase()
                        tvEngineBadge2.text = model.uppercase()
                        Toast.makeText(this@MainActivity, "Modell: $model", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Abbrechen", null)
                .show()
        }
        tvEngineBadge.setOnClickListener(carModelClickListener)
        tvEngineBadge2.setOnClickListener(carModelClickListener)
        tvCarModelLabel.setOnClickListener(carModelClickListener)

        fun updateTrackingButtons() {
            val running = TripService.isRunning
            val autoRunning = AutoTripService.isRunning
            btnStartTrip.isEnabled = !running
            btnStopTrip.isEnabled = running
            btnStartTrip.text = if (running) "Aufzeichnung laeuft" else "Fahrt starten"
            tvAutoStatus.text = when {
                running && TripService.isAutoStarted -> "Auto - Fahrt laeuft"
                running -> "Manuell - laeuft"
                autoRunning -> "Auto wartet"
                else -> "Bereit"
            }
        }

        swAutoTrip.setOnCheckedChangeListener { _, isChecked ->
            if (initializing) return@setOnCheckedChangeListener
            lifecycleScope.launch {
                settings.saveAutoTripEnabled(isChecked)
                if (!isChecked) {
                    TripControl.stopAuto(this@MainActivity)
                    Toast.makeText(this@MainActivity, "Auto aus", Toast.LENGTH_SHORT).show()
                } else if (enableAuto()) {
                    Toast.makeText(this@MainActivity, "Auto Erkennung an", Toast.LENGTH_SHORT).show()
                }
                updateTrackingButtons()
            }
        }

        updateTrackingButtons()

        suspend fun showVehicle(snapshot: VehicleSnapshot?) {
            val data = snapshot?.data
            val level = VehicleText.level(data, settings.getEngineType())
            tvBatteryLabel.text = level.label
            tvBattery.text = VehicleText.percent(level)
            tvRange.text = VehicleText.kilometers(data?.rangeKm)
            tvRangeTile.text = VehicleText.kilometers(data?.rangeKm)
            tvOdo.text = VehicleText.kilometers(data?.odometerKm)
            tvLock.text = if (data == null) VehicleText.UNKNOWN else VehicleText.lock(data.doorsLocked)
            tvCharging.text = VehicleText.charging(data?.chargingState) ?: VehicleText.UNKNOWN
            if (snapshot != null) {
                val age = if (snapshot.fetchedAt == 0L) "älterer Stand" else
                    "Stand " + java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.GERMANY).format(java.util.Date(snapshot.fetchedAt))
                tvStatus.text = "${snapshot.data.name} - ${settings.getCarModel()} - $age"
            }
        }

        fun loadVehicle(force: Boolean) {
            lifecycleScope.launch {
                showVehicle(vehicles.cached())
                if (settings.getApiKey().isEmpty() || settings.getVin().isEmpty()) {
                    tvStatus.text = "Keine Daten"
                    return@launch
                }
                if (!vehicles.needsRefresh(force) && !vehicles.isBusy) return@launch
                tvStatus.text = "Aktualisiere"
                btnRefresh.isEnabled = false
                try {
                    vehicles.refresh(force)
                    showVehicle(vehicles.cached())
                    SkodaWidgetProvider.updateAll(this@MainActivity)
                } catch (e: ApiException) {
                    Log.w(TAG, "Abruf fehlgeschlagen: ${e.message}")
                    tvStatus.text = e.message
                } finally {
                    btnRefresh.isEnabled = true
                    tvRateLimit.text = RateLimiter.get(this@MainActivity).statusText()
                }
            }
        }

        btnRefresh.setOnClickListener { loadVehicle(force = true) }

        btnStartTrip.setOnClickListener {
            if (TripControl.startTrip(this@MainActivity)) {
                Toast.makeText(this@MainActivity, "Gestartet - nur GPS", Toast.LENGTH_SHORT).show()
            } else {
                askForLocation()
            }
            updateTrackingButtons()
        }

        btnStopTrip.setOnClickListener {
            TripControl.stopTrip(this@MainActivity)
            Toast.makeText(this@MainActivity, "Beendet", Toast.LENGTH_SHORT).show()
            updateTrackingButtons()
        }

        loadVehicle(force = false)

        trackingJob?.cancel()
        trackingJob = lifecycleScope.launch {
            while (isActive && currentTab == 0) {
                delay(1200)
                updateTrackingButtons()
            }
        }
    }

    private fun showTrips() {
        binding.content.removeAllViews()
        val view = layoutInflater.inflate(R.layout.layout_trips, binding.content, false)
        binding.content.addView(view)

        val container = view.findViewById<LinearLayout>(R.id.containerTrips)
        val tvEmpty = view.findViewById<TextView>(R.id.tvTripsEmpty)
        val tvTotalDistance = view.findViewById<TextView>(R.id.tvTotalDistance)
        val tvTotalDuration = view.findViewById<TextView>(R.id.tvTotalDuration)
        val tvStandzeit = view.findViewById<TextView>(R.id.tvStandzeit)
        val tvTotalTrips = view.findViewById<TextView>(R.id.tvTotalTrips)
        val tvMaxSpeed = view.findViewById<TextView>(R.id.tvMaxSpeed)
        val tvLeftCurves = view.findViewById<TextView>(R.id.tvLeftCurves)
        val tvRightCurves = view.findViewById<TextView>(R.id.tvRightCurves)
        val tvBrakes = view.findViewById<TextView>(R.id.tvBrakes)
        val tvLaneChanges = view.findViewById<TextView>(R.id.tvLaneChanges)
        val tvCurveLeft = view.findViewById<TextView>(R.id.tvCurveLeft)
        val tvCurveRight = view.findViewById<TextView>(R.id.tvCurveRight)
        val tvMaxBrake = view.findViewById<TextView>(R.id.tvMaxBrake)
        val tvMaxAccel = view.findViewById<TextView>(R.id.tvMaxAccel)
        val tvMaxG = view.findViewById<TextView>(R.id.tvMaxG)
        val tvTotalTrips2 = view.findViewById<TextView>(R.id.tvTotalTrips2)
        val tvTotalStops = view.findViewById<TextView>(R.id.tvTotalStops)
        val tvAvgDistance = view.findViewById<TextView>(R.id.tvAvgDistance)
        val tvTotalDuration2 = view.findViewById<TextView>(R.id.tvTotalDuration2)
        val tvWeeklySummary = view.findViewById<TextView>(R.id.tvWeeklySummary)
        val chartView = view.findViewById<StatsChartView>(R.id.chartView)
        val tvTotalScore = view.findViewById<TextView>(R.id.tvTotalScore)
        val tvLevel = view.findViewById<TextView>(R.id.tvLevel)
        val tvStatsDetail = view.findViewById<TextView>(R.id.tvStatsDetail)
        val tvAchievementsCount = view.findViewById<TextView>(R.id.tvAchievementsCount)
        val tvAchievements = view.findViewById<TextView>(R.id.tvAchievements)
        val tvNextAchievement = view.findViewById<TextView>(R.id.tvNextAchievement)
        val tvCost = view.findViewById<TextView>(R.id.tvCost)
        val btnClear = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnClearTrips)

        fun showTripData(loaded: TripLoadResult) {
            container.removeAllViews()
            val trips = loaded.trips
            val stats = TripStats(trips)
            val totalDurMin = stats.totalMinutes

            tvTotalDistance.text = String.format("%.1f km", stats.totalKm)
            tvTotalDuration.text = if (totalDurMin < 60) "${totalDurMin}m" else "${totalDurMin/60}h ${totalDurMin%60}m"
            tvStandzeit.text = stats.standingMinutes?.let { "${it}m" } ?: "--"
            tvTotalTrips.text = "${trips.size}"
            tvMaxSpeed.text = "${stats.maxSpeedKmh.toInt()} km/h"

            tvLeftCurves.text = "${stats.leftCurves}"
            tvRightCurves.text = "${stats.rightCurves}"
            tvBrakes.text = "${stats.brakes}"
            tvLaneChanges.text = "${stats.leftCurves + stats.rightCurves}"

            val leftPct = stats.leftPercent
            val rightPct = 100.0 - leftPct
            tvCurveLeft.text = String.format("%.1f%%", leftPct)
            tvCurveRight.text = String.format("%.1f%%", rightPct)
            tvCurveLeft.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, leftPct.toFloat().coerceAtLeast(10f))
            tvCurveRight.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, rightPct.toFloat().coerceAtLeast(10f))

            tvMaxBrake.text = String.format("%.1f m/s²", stats.maxBrake)
            tvMaxAccel.text = String.format("%.1f m/s²", stats.maxAccel)
            tvMaxG.text = String.format("%.2f G", stats.maxG)

            tvTotalTrips2.text = "${trips.size}"
            tvTotalStops.text = stats.stops?.toString() ?: "--"
            tvAvgDistance.text = String.format("%.1f km", stats.averageKm)
            tvTotalDuration2.text = if (totalDurMin < 60) "${totalDurMin}m" else "${totalDurMin/60}h"

            val daily = StatsHelper.getLast7Days(trips)
            chartView.setData(daily)
            val weekly = StatsHelper.getWeeklySummary(trips)
            tvWeeklySummary.text = "${String.format("%.1f km", weekly.totalKm)} diese Woche"

            tvTotalScore.text = "${stats.totalScore} Punkte"
            tvLevel.text = stats.level
            tvStatsDetail.text = String.format("%.1f km", stats.totalKm)

            val (unlocked, totalAch) = AchievementsHelper.getUnlockedCount(trips)
            tvAchievementsCount.text = "$unlocked/$totalAch Erfolge"
            val unlockedAch = AchievementsHelper.getAchievements(trips).filter { it.unlocked }.takeLast(3)
            tvAchievements.text = if (unlockedAch.isEmpty()) "Fahre los für Erfolge" else unlockedAch.joinToString(", ") { it.title }
            val next = AchievementsHelper.getNextAchievement(trips)
            tvNextAchievement.text = next?.let { "Nächstes: ${it.title} ${it.progress}/${it.target}" } ?: "Alle erreicht!"

            lifecycleScope.launch {
                val engineType = settings.getEngineType()
                val costTotal = CostCalculator.calculateTotal(trips, engineType)
                tvCost.text = "${String.format("%.2f €", costTotal.costEuro)} • ${String.format("%.0f kg CO2", costTotal.co2Kg)}"
            }

            tvEmpty.text = when {
                loaded.unreadable > 0 -> "Ein Teil der Fahrten ist beschädigt und wird nicht angezeigt. Die Daten liegen weiter auf dem Gerät."
                trips.isEmpty() -> "Noch keine Fahrten.\n\nTracking minimal und genau: Nur GPS, Filter <30m, 1-200m Distanz"
                else -> ""
            }
            tvEmpty.visibility = if (tvEmpty.text.isEmpty()) View.GONE else View.VISIBLE
            trips.reversed().take(50).forEach { trip ->
                val tile = layoutInflater.inflate(R.layout.item_trip_tile, container, false)
                val tvDate = tile.findViewById<TextView>(R.id.tvTileDate)
                val tvType = tile.findViewById<TextView>(R.id.tvTileType)
                val tvDist = tile.findViewById<TextView>(R.id.tvTileDistance)
                val tvDur = tile.findViewById<TextView>(R.id.tvTileDuration)
                val tvScore = tile.findViewById<TextView>(R.id.tvTileScore)
                val tvEco = tile.findViewById<TextView>(R.id.tvTileEco)
                val tvSpeed = tile.findViewById<TextView>(R.id.tvTileSpeed)
                val tvEvents = tile.findViewById<TextView>(R.id.tvTileEvents)

                val displayName = trip.customName.ifEmpty { StatsHelper.suggestTripName(trip) }
                tvDate.text = displayName
                tvType.text = "${if (trip.isAuto) "Auto" else "Manuell"} - ${java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.GERMANY).format(java.util.Date(trip.startTime))}"
                tvDist.text = "${String.format("%.1f km", trip.distanceMeters/1000)}"
                tvDur.text = "${trip.durationSec/60} Min"
                tvScore.text = "${trip.score} Pkt"
                tvEco.text = trip.getDrivingStyle()
                tvSpeed.text = "${trip.maxSpeedKmh.toInt()} km/h max"
                tvEvents.text = "${trip.events.size} Events - ${if (trip.notes.isNotEmpty()) "Notiz: ${trip.notes.take(20)}" else "Tippe für Karte + Replay"}"

                val accent = getSharedPreferences("theme_cache", MODE_PRIVATE).getInt("accent_color", Color.parseColor("#8B7355"))
                tvScore.setTextColor(accent)

                tile.setOnClickListener {
                    val intent = Intent(this@MainActivity, TripDetailActivity::class.java).also { it.putExtra("trip_id", trip.id) }
                    startActivity(intent)
                }
                container.addView(tile)
            }
        }

        fun loadTrips() {
            lifecycleScope.launch {
                try {
                    showTripData(withContext(Dispatchers.IO) { TripStorage.get(this@MainActivity).loadAll() })
                } catch (e: IOException) {
                    Log.e(TAG, "Fahrten nicht lesbar", e)
                    tvEmpty.visibility = View.VISIBLE
                    tvEmpty.text = "Fahrten können gerade nicht gelesen werden. Ist der Speicher voll?"
                }
            }
        }

        loadTrips()
        reloadTrips = { loadTrips() }
        btnClear.setOnClickListener {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Verlauf löschen")
                .setMessage("Alle Fahrten werden endgültig gelöscht.")
                .setPositiveButton("Löschen") { _, _ ->
                    TripStorage.get(this@MainActivity).clearAll()
                    loadTrips()
                    Toast.makeText(this@MainActivity, "Gelöscht", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Abbrechen", null)
                .show()
        }
    }

    private fun showSettings() {
        binding.content.removeAllViews()
        val view = layoutInflater.inflate(R.layout.layout_settings, binding.content, false)
        binding.content.addView(view)

        val etFin = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etFinSettings)
        val etApiKey = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etApiKeySettings)
        val etCarModel = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etCarModelSettings)
        val btnSaveProfile = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSaveProfile)
        val tvRateStatus = view.findViewById<TextView>(R.id.tvRateStatus)
        val rgEngine = view.findViewById<android.widget.RadioGroup>(R.id.rgEngineSettings)
        val swAutoTrip = view.findViewById<SwitchCompat>(R.id.swAutoTripSettings)
        val rgThreshold = view.findViewById<android.widget.RadioGroup>(R.id.rgThreshold)
        val etCustomBg = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etCustomBg)
        val etCustomAccent = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etCustomAccent)
        val btnSaveColors = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSaveColors)
        val viewPreview = view.findViewById<View>(R.id.viewColorPreview)
        val btnLogout = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnLogout)
        val btnPickProfile = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnPickProfileImage)

        var initializing = true
        lifecycleScope.launch {
            etFin.setText(settings.getVin())
            etApiKey.setText(settings.getApiKey())
            etCarModel.setText(settings.getCarModel())
            etCustomBg.setText(settings.getCustomBgHex().ifEmpty { settings.getAppTheme() })
            etCustomAccent.setText(settings.getCustomAccentHex().ifEmpty { settings.getWidgetAccent() })
            tvRateStatus.text = RateLimiter.get(this@MainActivity).statusText()

            rgEngine.check(when (settings.getEngineType()) {
                EngineType.COMBUSTION -> R.id.rbCombustionSettings
                EngineType.HYBRID -> R.id.rbHybridSettings
                EngineType.ELECTRIC -> R.id.rbElectricSettings
            })

            swAutoTrip.isChecked = settings.getAutoTripEnabled()
            when (settings.getAutoTripThreshold()) {
                10 -> view.findViewById<android.widget.RadioButton>(R.id.rbThresh10).isChecked = true
                25 -> view.findViewById<android.widget.RadioButton>(R.id.rbThresh25).isChecked = true
                else -> view.findViewById<android.widget.RadioButton>(R.id.rbThresh15).isChecked = true
            }

            val bg = ColorHelper.parseColor(etCustomBg.text.toString()) ?: Color.parseColor("#FFF8E7")
            val accent = ColorHelper.parseColor(etCustomAccent.text.toString()) ?: Color.parseColor("#8B7355")
            val drawable = GradientDrawable().also {
                it.shape = GradientDrawable.RECTANGLE
                it.cornerRadius = 24f
                it.setColor(bg)
                it.setStroke(2, accent)
            }
            viewPreview.background = drawable

            initializing = false
        }

        fun updatePreview() {
            val bg = ColorHelper.parseColor(etCustomBg.text.toString()) ?: Color.parseColor("#FFF8E7")
            val accent = ColorHelper.parseColor(etCustomAccent.text.toString()) ?: Color.parseColor("#8B7355")
            val drawable = GradientDrawable().also {
                it.shape = GradientDrawable.RECTANGLE
                it.cornerRadius = 24f
                it.setColor(bg)
                it.setStroke(4, accent)
            }
            viewPreview.background = drawable
        }

        etCustomBg.setOnFocusChangeListener { _, _ -> updatePreview() }
        etCustomAccent.setOnFocusChangeListener { _, _ -> updatePreview() }

        btnPickProfile.setOnClickListener {
            imagePickerLauncher.launch(arrayOf("image/*"))
        }

        btnSaveProfile.setOnClickListener {
            val fin = etFin.text.toString().trim().uppercase()
            val key = etApiKey.text.toString().trim()
            val carModel = etCarModel.text.toString().trim().ifEmpty { "SCALA" }
            if (fin.length < 10 || key.length < 10) {
                Toast.makeText(this@MainActivity, "Bitte gueltige Werte", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                if (!saveCredentials(key, fin)) return@launch
                settings.saveCarModel(carModel)
                Toast.makeText(this@MainActivity, "Profil gespeichert - $carModel", Toast.LENGTH_SHORT).show()
            }
        }

        btnSaveColors.setOnClickListener {
            val bg = etCustomBg.text.toString().trim()
            val accent = etCustomAccent.text.toString().trim()
            val bgColor = ColorHelper.parseColor(bg)
            val accentColor = ColorHelper.parseColor(accent)
            if (bgColor == null && bg.isNotEmpty() && !bg.matches(Regex("(?i)creme|sand|mocca|graphite|brown|gold|sage|olive"))) {
                Toast.makeText(this@MainActivity, "Ungültige Hintergrund Farbe: $bg", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (accentColor == null && accent.isNotEmpty() && !accent.matches(Regex("(?i)creme|sand|mocca|graphite|brown|gold|sage|olive"))) {
                Toast.makeText(this@MainActivity, "Ungültige Akzent Farbe: $accent", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch {
                settings.saveCustomBgHex(bg)
                settings.saveCustomAccentHex(accent)
                if (bg.isNotEmpty()) settings.saveAppTheme(bg)
                if (accent.isNotEmpty()) settings.saveWidgetAccent(accent)
                applyCustomColors()
                updatePreview()
                Toast.makeText(this@MainActivity, "Farben angewendet", Toast.LENGTH_SHORT).show()
                showSettings()
            }
        }

        rgEngine.setOnCheckedChangeListener { _, checkedId ->
            if (initializing) return@setOnCheckedChangeListener
            val type = when (checkedId) {
                R.id.rbElectricSettings -> EngineType.ELECTRIC
                R.id.rbHybridSettings -> EngineType.HYBRID
                else -> EngineType.COMBUSTION
            }
            lifecycleScope.launch {
                saveEngine(type)
                Toast.makeText(this@MainActivity, "Antrieb: ${type.label}", Toast.LENGTH_SHORT).show()
            }
        }

        swAutoTrip.setOnCheckedChangeListener { _, isChecked ->
            if (initializing) return@setOnCheckedChangeListener
            lifecycleScope.launch {
                settings.saveAutoTripEnabled(isChecked)
                if (!isChecked) {
                    TripControl.stopAuto(this@MainActivity)
                    Toast.makeText(this@MainActivity, "Auto aus", Toast.LENGTH_SHORT).show()
                } else if (enableAuto()) {
                    Toast.makeText(this@MainActivity, "Auto an", Toast.LENGTH_SHORT).show()
                }
            }
        }

        rgThreshold.setOnCheckedChangeListener { _, checkedId ->
            if (initializing) return@setOnCheckedChangeListener
            val thresh = when (checkedId) {
                R.id.rbThresh10 -> 10
                R.id.rbThresh25 -> 25
                else -> 15
            }
            lifecycleScope.launch {
                settings.saveAutoTripThreshold(thresh)
                // Die laufende Erkennung übernimmt die neue Schwelle sofort
                if (AutoTripService.isRunning) TripControl.startAuto(this@MainActivity)
                Toast.makeText(this@MainActivity, "Schwelle $thresh km/h", Toast.LENGTH_SHORT).show()
            }
        }

        btnLogout.setOnClickListener {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Abmelden")
                .setMessage("API-Key, FIN und Einstellungen werden gelöscht. Sollen auch alle Fahrten gelöscht werden?")
                .setPositiveButton("Fahrten behalten") { _, _ -> logout(deleteTrips = false) }
                .setNeutralButton("Alles löschen") { _, _ -> logout(deleteTrips = true) }
                .setNegativeButton("Abbrechen", null)
                .show()
        }
    }

    private fun logout(deleteTrips: Boolean) {
        lifecycleScope.launch {
            if (AutoTripService.isRunning) TripControl.stopAuto(this@MainActivity)
            settings.clear()
            VehicleCache.get(this@MainActivity).clear()
            SkodaWidgetProvider.updateAll(this@MainActivity)
            // Der Zähler für das API-Limit bleibt: Beim Server sind die Anfragen auch nicht vergessen
            getSharedPreferences("theme_cache", MODE_PRIVATE).edit().clear().apply()
            getSharedPreferences("settings_cache", MODE_PRIVATE).edit().clear().apply()
            if (deleteTrips) TripStorage.get(this@MainActivity).clearAll()
            Toast.makeText(this@MainActivity, "Abgemeldet", Toast.LENGTH_SHORT).show()
            showLogin()
        }
    }
}
