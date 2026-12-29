package com.nuvix.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.nuvix.app.ui.MainViewModel
import com.nuvix.app.ui.NuvixApp
import com.nuvix.app.ui.theme.NuvixTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            ensureBluetoothEnabledAndConnect()
        } else {
            Toast.makeText(
                this,
                "Потрібні дозволи Bluetooth для пошуку та підключення до NUVIX.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (viewModel.isBluetoothEnabled()) {
            viewModel.startScanAndConnect()
        } else {
            Toast.makeText(
                this,
                "Увімкніть Bluetooth, щоб підключитися до NUVIX.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            NuvixTheme {
                NuvixApp(
                    viewModel = viewModel,
                    onRequestConnect = { requestPermissionsAndConnect() }
                )
            }
        }
    }

    private fun requiredBlePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

    private fun requestPermissionsAndConnect() {
        if (!viewModel.isBluetoothAvailable()) {
            Toast.makeText(this, "Пристрій не підтримує Bluetooth LE.", Toast.LENGTH_LONG).show()
            return
        }

        val missing = requiredBlePermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            ensureBluetoothEnabledAndConnect()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun ensureBluetoothEnabledAndConnect() {
        if (viewModel.isBluetoothEnabled()) {
            viewModel.startScanAndConnect()
        } else {
            try {
                enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (_: SecurityException) {
                Toast.makeText(
                    this,
                    "Не вдалося відкрити системний запит Bluetooth. Увімкніть його вручну.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
