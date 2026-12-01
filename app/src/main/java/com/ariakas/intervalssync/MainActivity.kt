package com.ariakas.intervalssync

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.ariakas.intervalssync.databinding.ActivityMainBinding
import com.ariakas.intervalssync.model.SyncOptions
import com.ariakas.intervalssync.storage.LogStore
import com.ariakas.intervalssync.storage.Prefs
import com.ariakas.intervalssync.storage.SyncStore
import com.ariakas.intervalssync.sync.SyncManager
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs

    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            binding.driveUri.text = uri.toString()
            saveCurrentOptions()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = Prefs(this)
        fillSettings()

        binding.openCredentials.setOnClickListener {
            saveCurrentOptions()
            startActivity(Intent(this, CredentialsActivity::class.java))
        }

        binding.logs.setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }

        binding.pickDrive.setOnClickListener {
            folderPicker.launch(null)
        }

        binding.sync.setOnClickListener {
            startSync()
        }
    }

    override fun onResume() {
        super.onResume()
        val keys = prefs.loadKeys()
        binding.days.setText(keys.days.toString())
        binding.summary.text = prefs.summary()
    }

    private fun readDays(): Int {
        return (binding.days.text.toString().toIntOrNull() ?: 14).coerceIn(1, 3650)
    }

    private fun readOptions(): SyncOptions {
        return SyncOptions(
            strava = binding.useStrava.isChecked,
            runalyzeActivities = binding.useRunalyzeActivities.isChecked,
            runalyzeHealth = binding.useRunalyzeHealth.isChecked,
            drive = binding.useDrive.isChecked,
            driveUri = binding.driveUri.text.toString()
        )
    }

    private fun saveCurrentOptions() {
        val currentKeys = prefs.loadKeys().copy(days = readDays())
        prefs.saveKeys(currentKeys)
        prefs.saveOptions(readOptions())
    }

    private fun fillSettings() {
        val k = prefs.loadKeys()
        val o = prefs.loadOptions()

        binding.days.setText(k.days.toString())
        binding.useStrava.isChecked = o.strava
        binding.useRunalyzeActivities.isChecked = o.runalyzeActivities
        binding.useRunalyzeHealth.isChecked = o.runalyzeHealth
        binding.useDrive.isChecked = o.drive
        binding.driveUri.text = if (o.driveUri.isBlank()) "Sin carpeta seleccionada" else o.driveUri
        binding.summary.text = prefs.summary()
    }

    private fun startSync() {
        val options = readOptions()
        if (!options.strava && !options.runalyzeActivities && !options.runalyzeHealth && !options.drive) {
            show("❌ Selecciona al menos un destino")
            return
        }

        saveCurrentOptions()
        val keys = prefs.loadKeys()

        if (keys.intervals.isBlank() || ((options.runalyzeActivities || options.runalyzeHealth) && keys.runalyze.isBlank())) {
            show("❌ Falta configurar Intervals API Key o Runalyze Token en 'Claves API'")
            return
        }

        binding.activitiesProgress.setProgress(0, false)
        binding.healthProgress.setProgress(0, false)
        binding.activitiesPercent.text = "0% (0/0)"
        binding.healthPercent.text = "0% (0/0)"
        binding.sync.isEnabled = false
        show("Sincronizando…")

        val logs = LogStore(this)

        thread {
            try {
                logs.add("Inicio sincronización (${keys.days} días)")

                val result = SyncManager(
                    this,
                    keys,
                    options,
                    SyncStore(this),
                    { msg ->
                        logs.add(msg)
                        show(msg)
                    }
                ) { type, done, total ->
                    runOnUiThread {
                        val percent = if (total <= 0) 100 else ((done * 100) / total).coerceIn(0, 100)
                        if (type == "activities") {
                            binding.activitiesProgress.setProgress(percent, true)
                            binding.activitiesPercent.text = "$percent% ($done/$total)"
                        } else {
                            binding.healthProgress.setProgress(percent, true)
                            binding.healthPercent.text = "$percent% ($done/$total)"
                        }
                    }
                }.run()

                val summary = "Actividades -> ✓ ${result.activities.sent} | ⚠ ${result.activities.skipped} | ✗ ${result.activities.errors}\n" +
                    "Salud -> ✓ ${result.health.sent} | ⚠ ${result.health.skipped} | ✗ ${result.health.errors}"

                prefs.saveSummary(summary)
                logs.add("Fin sincronización")

                runOnUiThread {
                    binding.summary.text = summary
                    show("✅ Sincronización completada")
                }
            } catch (e: Exception) {
                val errMsg = "❌ ${e.javaClass.simpleName}: ${e.message}"
                logs.add(errMsg)
                runOnUiThread {
                    show(errMsg)
                }
            } finally {
                runOnUiThread {
                    binding.sync.isEnabled = true
                }
            }
        }
    }

    private fun show(text: String) = runOnUiThread {
        binding.status.text = text
    }
}
