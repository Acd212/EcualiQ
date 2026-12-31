package com.ecualiq.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.ecualiq.app.audio.CaptureService
import com.ecualiq.app.data.EqStorage
import com.ecualiq.app.ui.EcualiQApp
import com.ecualiq.app.ui.theme.EcualiQTheme

class MainActivity : ComponentActivity() {

    override fun onStop() {
        super.onStop()
        // Vuelca al disco cualquier cambio pendiente al salir de la app.
        EqStorage.flushNow()
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val intent = Intent(this, CaptureService::class.java).apply {
                action = CaptureService.ACTION_START
                putExtra(CaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(intent)
        } else {
            Toast.makeText(this, "Captura de audio cancelada", Toast.LENGTH_SHORT).show()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.all { it }) {
            launchProjectionRequest()
        } else {
            Toast.makeText(
                this,
                "Se necesitan permisos de micrófono y notificaciones para el modo global",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EcualiQTheme {
                EcualiQApp(
                    onStartCapture = ::startGlobalCapture,
                    onStopCapture = ::stopGlobalCapture,
                )
            }
        }
    }

    private fun startGlobalCapture() {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            missing += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (missing.isEmpty()) {
            launchProjectionRequest()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun launchProjectionRequest() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        // En Android 14+ se pide explícitamente la pantalla completa: así el diálogo
        // del sistema no ofrece "Compartir una app" (si se eligiera EcualiQ no se
        // captaría el audio de las demás apps y el ecualizador no tendría efecto).
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    private fun stopGlobalCapture() {
        startService(
            Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP),
        )
    }
}
