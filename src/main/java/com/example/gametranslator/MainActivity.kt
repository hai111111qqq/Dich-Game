package com.example.gametranslator

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private lateinit var status: TextView

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            if (res.resultCode == Activity.RESULT_OK && data != null) {
                val svc = Intent(this, TranslatorService::class.java).apply {
                    action = TranslatorService.ACTION_START
                    putExtra(TranslatorService.EXTRA_CODE, res.resultCode)
                    putExtra(TranslatorService.EXTRA_DATA, data)
                }
                ContextCompat.startForegroundService(this, svc)
                status.setText(R.string.status_running)
                moveTaskToBack(true)
            } else {
                status.setText(R.string.status_denied)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        val title = TextView(this).apply {
            setText(R.string.app_name)
            textSize = 26f
        }
        val help = TextView(this).apply {
            setText(R.string.help)
            textSize = 15f
            setPadding(0, pad / 2, 0, pad)
        }
        status = TextView(this).apply {
            setText(R.string.status_idle)
            textSize = 15f
            setPadding(0, 0, 0, pad)
        }
        val start = Button(this).apply {
            setText(R.string.btn_start)
            setOnClickListener { startFlow() }
        }
        val stop = Button(this).apply {
            setText(R.string.btn_stop)
            setOnClickListener {
                stopService(Intent(this@MainActivity, TranslatorService::class.java))
                status.setText(R.string.status_stopped)
            }
        }
        root.addView(title)
        root.addView(help)
        root.addView(status)
        root.addView(start)
        root.addView(stop)
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun startFlow() {
        if (!Settings.canDrawOverlays(this)) {
            status.setText(R.string.status_need_overlay)
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        status.setText(R.string.status_downloading)
        TranslateEngine.downloadModel()
            .addOnSuccessListener {
                status.setText(R.string.status_model_ok)
                val mpm = getSystemService(MediaProjectionManager::class.java)
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            }
            .addOnFailureListener {
                status.text = getString(R.string.status_model_fail, it.message ?: "?")
            }
    }
}
