package com.skodadash.ultra

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.skodadash.ultra.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Rahmen mit Navigation. Kümmert sich um Freigaben und um unterbrochene Fahrten, die Inhalte liegen in den Fragmenten. */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val EXTRA_TAB = "tab"
        val TAB_HOME = R.id.nav_home
        val TAB_DRIVE = R.id.nav_drive
        val TAB_SETTINGS = R.id.nav_settings

        fun openIntent(context: Context, tab: Int): android.app.PendingIntent = android.app.PendingIntent.getActivity(
            context, tab, Intent(context, MainActivity::class.java).putExtra(EXTRA_TAB, tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: SettingsRepository

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Beim allerersten Start läuft die Abfrage noch, während die Erkennung schon starten wollte
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            lifecycleScope.launch { if (settings.getAutoTripEnabled() && !AutoTripService.isRunning) enableAuto() }
        }
    }

    private val backgroundLocationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) AutoStartNotice.hide(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Accent.applyTo(this)
        TripMap.configure(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        settings = SettingsRepository(this)

        binding.navigation.setOnItemSelectedListener { show(it.itemId); true }
        binding.navigation.setOnItemReselectedListener { }
        if (savedInstanceState == null) openTab(intent.getIntExtra(EXTRA_TAB, TAB_HOME))

        val permissions = listOfNotNull(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
        ).filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (permissions.isNotEmpty()) permissionLauncher.launch(permissions.toTypedArray())

        lifecycleScope.launch { recoverInterruptedTrip() }
        lifecycleScope.launch {
            // Das Widget liest den Antrieb aus dem Zwischenspeicher
            VehicleCache.get(this@MainActivity).engine = settings.getEngineType()
            if (settings.getAutoTripEnabled()) enableAuto()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) openTab(intent.getIntExtra(EXTRA_TAB, TAB_HOME))
    }

    fun openTab(id: Int) {
        if (binding.navigation.selectedItemId == id && supportFragmentManager.findFragmentById(R.id.screen) == null) show(id)
        binding.navigation.selectedItemId = id
    }

    private fun show(id: Int) {
        val fragment: Fragment = when (id) {
            R.id.nav_drive -> DriveFragment()
            R.id.nav_trips -> TripsFragment()
            R.id.nav_stats -> StatsFragment()
            R.id.nav_settings -> SettingsFragment()
            else -> HomeFragment()
        }
        // Kommt der Wechsel erst, wenn die App schon verlassen ist, bleibt der alte Bildschirm stehen
        if (supportFragmentManager.isStateSaved) return
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
            .replace(R.id.screen, fragment)
            .commit()
    }

    /** Startet eine Fahrt oder fragt nach der fehlenden Freigabe. */
    fun startTrip(): Boolean = TripControl.startTrip(this).also { if (!it) askForLocation() }

    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun askForLocation() {
        toast("Bitte genauen Standort freigeben, ohne GPS geht keine Aufzeichnung")
        permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    /** Schaltet die Auto-Erkennung um und merkt sich die Wahl. */
    suspend fun setAuto(enabled: Boolean) {
        settings.saveAutoTripEnabled(enabled)
        if (enabled) enableAuto() else TripControl.stopAuto(this)
    }

    private fun enableAuto() {
        if (!TripControl.startAuto(this)) {
            askForLocation()
            return
        }
        AutoStartNotice.hide(this)
        explainBackgroundLocation(once = true)
    }

    /** Ohne diese Freigabe startet die Erkennung nach einem Neustart oder per Bluetooth nicht von allein. */
    fun explainBackgroundLocation(once: Boolean) {
        val hints = getSharedPreferences("hints", MODE_PRIVATE)
        if (TripControl.hasBackgroundLocation(this) || once && hints.getBoolean("background_location", false)) return
        hints.edit().putBoolean("background_location", true).apply()
        MaterialAlertDialogBuilder(this)
            .setTitle("Standort \"Immer zulassen\"")
            .setMessage("Damit Fahrten auch ohne geöffnete App starten, braucht sie den Standort \"Immer zulassen\". Die Daten bleiben auf dem Handy.")
            .setPositiveButton("Freigeben") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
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
            val saved = withContext(Dispatchers.IO) { activeTrip.finishInto(TripStorage.get(this@MainActivity)) }
            if (saved != null) toast("Unterbrochene Fahrt gesichert")
        } catch (e: IOException) {
            Log.e(TAG, "Unterbrochene Fahrt konnte nicht gesichert werden", e)
        }
    }
}

val Fragment.main: MainActivity get() = requireActivity() as MainActivity
