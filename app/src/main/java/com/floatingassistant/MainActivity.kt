package com.floatingassistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView

    private val overlayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { updateStatus() }

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { updateStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("floating_assistant_prefs", Context.MODE_PRIVATE)

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0F19"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 64)
        }

        val title = TextView(this).apply {
            text = "Floating Assistant"
            textSize = 26f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 8)
        }

        val subtitle = TextView(this).apply {
            text = "Mini Desktop, Gemini AI & Screen Capture untuk Android"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 32)
        }

        tvStatus = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(32, 28, 32, 28)
            background = createCardBg("#1E293B")
        }

        val tvApiLabel = TextView(this).apply {
            text = "Gemini API Key (untuk fitur AI Assistant):"
            textSize = 13f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 24, 0, 8)
        }

        val etApiKey = EditText(this).apply {
            setText(prefs.getString("gemini_api_key", ""))
            hint = "Tempel API Key AIzaSy... di sini"
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            background = createCardBg("#1E293B")
            setPadding(28, 24, 28, 24)
        }

        val btnSaveKey = createStyledButton("Simpan Gemini API Key", "#0284C7") {
            val key = etApiKey.text.toString().trim()
            prefs.edit().putString("gemini_api_key", key).apply()
            Toast.makeText(this, "API Key berhasil disimpan!", Toast.LENGTH_SHORT).show()
        }

        val btnOverlay = createStyledButton("1. Beri Izin Overlay (Display Over Other Apps)", "#2563EB") {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayLauncher.launch(intent)
            } else {
                Toast.makeText(this, "Izin Overlay sudah aktif", Toast.LENGTH_SHORT).show()
            }
        }

        val btnNotif = createStyledButton("2. Beri Izin Notifikasi (Android 13+)", "#334155") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                Toast.makeText(this, "Tidak diperlukan di versi Android ini", Toast.LENGTH_SHORT).show()
            }
        }

        val btnStart = createStyledButton("▶ Aktifkan Floating Assistant", "#10B981") {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Aktifkan Izin Overlay terlebih dahulu!", Toast.LENGTH_LONG).show()
                return@createStyledButton
            }
            val serviceIntent = Intent(this, FloatingService::class.java)
            ContextCompat.startForegroundService(this, serviceIntent)
            Toast.makeText(this, "Tombol Floating aktif di tepi layar (transparansi 2%)", Toast.LENGTH_LONG).show()
            moveTaskToBack(true)
        }

        val btnStop = createStyledButton("■ Hentikan Layanan", "#EF4444") {
            stopService(Intent(this, FloatingService::class.java))
            Toast.makeText(this, "Floating Assistant dihentikan", Toast.LENGTH_SHORT).show()
            updateStatus()
        }

        container.addView(title)
        container.addView(subtitle)
        container.addView(tvStatus)
        container.addView(tvApiLabel)
        container.addView(etApiKey)
        container.addView(space(12))
        container.addView(btnSaveKey)
        container.addView(space(24))
        container.addView(btnOverlay)
        container.addView(space(14))
        container.addView(btnNotif)
        container.addView(space(20))
        container.addView(btnStart)
        container.addView(space(14))
        container.addView(btnStop)

        root.addView(container)
        setContentView(root)
        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val overlayGranted = Settings.canDrawOverlays(this)
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

        tvStatus.text = "Status Sistem:\n" +
                "• Izin Overlay: ${if (overlayGranted) "AKTIF ✓" else "BELUM AKTIF ✗"}\n" +
                "• Izin Notifikasi: ${if (notifGranted) "AKTIF ✓" else "BELUM AKTIF ✗"}"
    }

    private fun createStyledButton(label: String, hexColor: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            isAllCaps = false
            gravity = Gravity.CENTER
            setPadding(24, 26, 24, 26)
            background = createCardBg(hexColor)
            setOnClickListener { onClick() }
        }
    }

    private fun createCardBg(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = 26f
        }
    }

    private fun space(dp: Int): TextView = TextView(this).apply { height = dp }
}
