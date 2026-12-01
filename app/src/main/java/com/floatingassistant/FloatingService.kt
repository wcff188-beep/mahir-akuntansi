package com.floatingassistant

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.CountDownTimer
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        const val ACTION_CAPTURE_SCREEN = "com.floatingassistant.ACTION_CAPTURE_SCREEN"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()

    private var assistButton: View? = null
    private var mainPanel: View? = null
    private val activeWindows = mutableListOf<View>()
    private val activeWebViews = mutableListOf<WebView>()
    private var activeTimer: CountDownTimer? = null

    private var buttonAlpha = 0.02f

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("floating_assistant_prefs", Context.MODE_PRIVATE)
        buttonAlpha = prefs.getFloat("button_alpha", 0.02f)

        startForegroundNotification()
        createAssistiveButton()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CAPTURE_SCREEN) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_RESULT_DATA)
            }
            if (resultCode == Activity.RESULT_OK && resultData != null) {
                promoteToMediaProjection()
                mainHandler.postDelayed({
                    performScreenCapture(resultCode, resultData)
                }, 350)
            }
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val channelId = "floating_assistant_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Floating Assistant Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Floating Assistant Aktif")
            .setContentText("Ketuk tombol AssistiveTouch di tepi layar untuk membuka menu")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .build()
    }

    // Dipanggil saat service dibuat. Android 14+ menolak tipe mediaProjection sebelum
    // izin tangkap layar diberikan, jadi di sini hanya memakai tipe specialUse.
    private fun startForegroundNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(101, notification)
        }
    }

    // Dipanggil setelah pengguna menyetujui izin tangkap layar, sebelum getMediaProjection().
    private fun promoteToMediaProjection() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(101, buildNotification(), type)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createAssistiveButton() {
        val sizePx = dp(52)
        val outer = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E293B"))
                setStroke(dp(2), Color.parseColor("#94A3B8"))
            }
            alpha = buttonAlpha
        }

        val inner = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
        outer.addView(inner, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))

        val params = createOverlayParams(sizePx, sizePx).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 350
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var isDragging = false

        outer.setOnTouchListener { v, event ->
            v.alpha = buttonAlpha
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) {
                        isDragging = true
                        params.x = initX + dx
                        params.y = initY + dy
                        windowManager.updateViewLayout(v, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) toggleMainMenu()
                    true
                }
                else -> false
            }
        }

        assistButton = outer
        windowManager.addView(outer, params)
    }

    private fun toggleMainMenu() {
        if (mainPanel != null) {
            removeOverlayView(mainPanel)
            mainPanel = null
            return
        }

        val panelWidth = dp(315)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#E60F172A", 24f, "#334155")
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        val params = createOverlayParams(panelWidth, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        }

        val header = createWindowHeader("Floating Assistant", root, params, onMinimize = {
            removeOverlayView(mainPanel)
            mainPanel = null
        }, onClose = {
            removeOverlayView(mainPanel)
            mainPanel = null
        })
        root.addView(header)

        val grid = GridLayout(this).apply {
            columnCount = 3
            setPadding(0, dp(8), 0, dp(8))
        }

        val menuItems = listOf(
            Triple("🤖", "AI Assistant") { openGeminiAiWindow() },
            Triple("📸", "Tangkap Layar") { triggerScreenCapture() },
            Triple("🔍", "Google") { openFloatingBrowser("https://www.google.com", "Google") },
            Triple("▶️", "YouTube") { openFloatingBrowser("https://m.youtube.com", "YouTube") },
            Triple("🌐", "Browser") { openFloatingBrowser("https://www.google.com", "Floating Browser") },
            Triple("📱", "Aplikasi") { openAppPickerWindow() },
            Triple("📝", "Catatan") { openNotesWindow() },
            Triple("🧮", "Kalkulator") { openCalculatorWindow() },
            Triple("⏱️", "Timer") { openTimerWindow() },
            Triple("⚙️", "Pengaturan") { openSettingsWindow() }
        )

        for ((icon, label, action) in menuItems) {
            val itemBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundBg("#1E293B", 16f, "#334155")
                setPadding(dp(6), dp(10), dp(6), dp(10))
                setOnClickListener {
                    removeOverlayView(mainPanel)
                    mainPanel = null
                    action()
                }
            }

            val tvIcon = TextView(this).apply {
                text = icon
                textSize = 19f
                gravity = Gravity.CENTER
            }
            val tvLabel = TextView(this).apply {
                text = label
                textSize = 10.5f
                setTextColor(Color.parseColor("#E2E8F0"))
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            }

            itemBox.addView(tvIcon)
            itemBox.addView(tvLabel)

            val glParams = GridLayout.LayoutParams().apply {
                width = 0
                height = WindowManager.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            grid.addView(itemBox, glParams)
        }
        root.addView(grid)

        val favSet = prefs.getStringSet("favorite_apps", emptySet()) ?: emptySet()
        if (favSet.isNotEmpty()) {
            val favTitle = TextView(this).apply {
                text = "Pintasan Aplikasi Favorit"
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(dp(4), dp(4), 0, dp(6))
            }
            root.addView(favTitle)

            val favRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val pm = packageManager
            favSet.take(4).forEach { pkg ->
                try {
                    val appInfo = pm.getApplicationInfo(pkg, 0)
                    val appIcon = ImageView(this).apply {
                        setImageDrawable(pm.getApplicationIcon(appInfo))
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        background = roundBg("#1E293B", 14f, null)
                        setOnClickListener {
                            removeOverlayView(mainPanel)
                            mainPanel = null
                            launchTargetApp(pkg)
                        }
                    }
                    favRow.addView(appIcon, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                        setMargins(dp(4), 0, dp(4), 0)
                    })
                } catch (_: Exception) {}
            }
            root.addView(favRow)
        }

        mainPanel = root
        windowManager.addView(root, params)
    }

    private fun triggerScreenCapture() {
        val intent = Intent(this, ScreenCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun performScreenCapture(resultCode: Int, data: Intent) {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mediaProjection: MediaProjection = projectionManager.getMediaProjection(resultCode, data)
        // Android 14+ mewajibkan callback terdaftar sebelum createVirtualDisplay().
        mediaProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {}
        }, mainHandler)

        val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        var virtualDisplay: VirtualDisplay? = null

        assistButton?.visibility = View.INVISIBLE

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "FloatingScreenCapture",
            width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface, null, null
        )

        mainHandler.postDelayed({
            try {
                val image = imageReader.acquireLatestImage()
                if (image != null) {
                    val planes = image.planes
                    val buffer = planes[0].buffer
                    val pixelStride = planes[0].pixelStride
                    val rowStride = planes[0].rowStride
                    val rowPadding = rowStride - pixelStride * width

                    val rawBitmap = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    rawBitmap.copyPixelsFromBuffer(buffer)
                    val croppedBitmap = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
                    image.close()

                    saveBitmapToGallery(croppedBitmap)
                    rawBitmap.recycle()
                    croppedBitmap.recycle()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal menangkap layar: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                virtualDisplay?.release()
                imageReader.close()
                mediaProjection.stop()
                assistButton?.visibility = View.VISIBLE
            }
        }, 250)
    }

    private fun saveBitmapToGallery(bitmap: Bitmap) {
        val fileName = "Screenshot_FA_${System.currentTimeMillis()}.png"
        var outStream: OutputStream? = null
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/FloatingAssistant")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) outStream = contentResolver.openOutputStream(uri)
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                if (!dir.exists()) dir.mkdirs()
                val file = java.io.File(dir, fileName)
                outStream = java.io.FileOutputStream(file)
            }
            outStream?.use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            Toast.makeText(this, "Tangkapan layar tersimpan di Galeri!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal menyimpan gambar: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openGeminiAiWindow() {
        val winWidth = dp(320)
        val winHeight = dp(430)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#F20F172A", 20f, "#38BDF8")
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val params = createOverlayParams(winWidth, winHeight, focusable = true).apply {
            gravity = Gravity.CENTER
        }

        var isMinimized = false
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        container.addView(createWindowHeader("Gemini AI Assistant", container, params,
            onMinimize = {
                isMinimized = !isMinimized
                body.visibility = if (isMinimized) View.GONE else View.VISIBLE
                params.height = if (isMinimized) WindowManager.LayoutParams.WRAP_CONTENT else winHeight
                windowManager.updateViewLayout(container, params)
            },
            onClose = { removeOverlayView(container) }
        ))

        val scrollChat = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(0, dp(4), 0, dp(8))
        }
        val chatContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollChat.addView(chatContainer)
        body.addView(scrollChat)

        fun appendBubble(sender: String, message: String, isUser: Boolean) {
            val bubble = TextView(this).apply {
                text = "$sender:\n$message"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                background = roundBg(if (isUser) "#2563EB" else "#1E293B", 14f, null)
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(if (isUser) dp(28) else 0, 0, if (isUser) 0 else dp(28), dp(8))
            }
            chatContainer.addView(bubble, lp)
            scrollChat.post { scrollChat.fullScroll(View.FOCUS_DOWN) }
        }

        val savedKey = prefs.getString("gemini_api_key", "") ?: ""
        if (savedKey.isEmpty()) {
            appendBubble("Sistem", "API Key Gemini belum diisi. Silakan tempel Gemini API Key kamu di menu Pengaturan atau halaman awal aplikasi.", false)
        } else {
            appendBubble("Gemini", "Halo! Ada yang bisa saya bantu?", false)
        }

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val etPrompt = EditText(this).apply {
            hint = "Tanya Gemini..."
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            background = roundBg("#1E293B", 12f, "#334155")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSend = TextView(this).apply {
            text = "Kirim"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            background = roundBg("#10B981", 12f, null)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                val prompt = etPrompt.text.toString().trim()
                val apiKey = prefs.getString("gemini_api_key", "") ?: ""
                if (prompt.isEmpty()) return@setOnClickListener
                if (apiKey.isEmpty()) {
                    Toast.makeText(this@FloatingService, "Isi Gemini API Key di Pengaturan dulu!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                etPrompt.setText("")
                appendBubble("Kamu", prompt, true)

                val loadingView = TextView(this@FloatingService).apply {
                    text = "Gemini sedang mengetik..."
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(4), 0, 0, dp(6))
                }
                chatContainer.addView(loadingView)

                networkExecutor.execute {
                    val reply = callGeminiApi(apiKey, prompt)
                    mainHandler.post {
                        chatContainer.removeView(loadingView)
                        appendBubble("Gemini", reply, false)
                    }
                }
            }
        }
        inputRow.addView(etPrompt)
        inputRow.addView(btnSend)
        body.addView(inputRow)
        body.addView(createResizeFooter(container, params))

        container.addView(body)
        activeWindows.add(container)
        windowManager.addView(container, params)
    }

    private fun callGeminiApi(apiKey: String, userPrompt: String): String {
        return try {
            val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                doOutput = true
                connectTimeout = 15000
                readTimeout = 20000
            }

            val payload = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", userPrompt) })
                        })
                    })
                })
            }

            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            val responseCode = conn.responseCode
            val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream.bufferedReader().use { it.readText() }

            if (responseCode in 200..299) {
                val json = JSONObject(responseText)
                json.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                    .trim()
            } else {
                val errMsg = JSONObject(responseText).optJSONObject("error")?.optString("message") ?: responseText
                "Error API ($responseCode): $errMsg"
            }
        } catch (e: Exception) {
            "Gagal terhubung ke Gemini: ${e.message}"
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openFloatingBrowser(initialUrl: String, titleText: String) {
        val winWidth = dp(320)
        val winHeight = dp(420)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#F20F172A", 20f, "#38BDF8")
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        val params = createOverlayParams(winWidth, winHeight, focusable = true).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40 + (activeWindows.size * 25)
            y = 140 + (activeWindows.size * 25)
        }

        var webViewRef: WebView? = null
        var isMinimized = false
        val bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        container.addView(createWindowHeader(titleText, container, params, onMinimize = {
            isMinimized = !isMinimized
            bodyContainer.visibility = if (isMinimized) View.GONE else View.VISIBLE
            params.height = if (isMinimized) WindowManager.LayoutParams.WRAP_CONTENT else winHeight
            windowManager.updateViewLayout(container, params)
        }, onClose = {
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                removeAllViews()
                destroy()
                activeWebViews.remove(this)
            }
            removeOverlayView(container)
        }))

        val quickBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val presets = listOf(
            "Google" to "https://www.google.com",
            "YouTube" to "https://m.youtube.com",
            "ChatGPT" to "https://chatgpt.com",
            "Gemini" to "https://gemini.google.com"
        )
        for ((name, link) in presets) {
            val chip = TextView(this).apply {
                text = name
                textSize = 10.5f
                setTextColor(Color.WHITE)
                background = roundBg("#1E293B", 10f, null)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setOnClickListener { webViewRef?.loadUrl(link) }
            }
            quickBar.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(4), 0) })
        }
        bodyContainer.addView(quickBar)

        val urlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val etUrl = EditText(this).apply {
            setText(initialUrl)
            hint = "Masukkan URL..."
            textSize = 12f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setSingleLine(true)
            background = roundBg("#1E293B", 10f, "#334155")
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnGo = TextView(this).apply {
            text = "Go"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = roundBg("#2563EB", 10f, null)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                var target = etUrl.text.toString().trim()
                if (!target.startsWith("http://") && !target.startsWith("https://")) {
                    target = if (target.contains(".")) "https://$target"
                    else "https://www.google.com/search?q=$target"
                }
                webViewRef?.loadUrl(target)
            }
        }
        urlBar.addView(etUrl)
        urlBar.addView(btnGo)
        bodyContainer.addView(urlBar)

        val webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url != null) etUrl.setText(url)
                }
            }
            webChromeClient = WebChromeClient()
            loadUrl(initialUrl)
        }
        webViewRef = webView
        activeWebViews.add(webView)

        bodyContainer.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        bodyContainer.addView(createResizeFooter(container, params))

        container.addView(bodyContainer)
        activeWindows.add(container)
        windowManager.addView(container, params)
    }

    private fun openAppPickerWindow() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#F20F172A", 20f, "#38BDF8")
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val params = createOverlayParams(dp(320), dp(430), focusable = true).apply {
            gravity = Gravity.CENTER
        }
        container.addView(createWindowHeader("Aplikasi Terinstal", container, params,
            onMinimize = { removeOverlayView(container) },
            onClose = { removeOverlayView(container) }
        ))

        val etSearch = EditText(this).apply {
            hint = "Cari aplikasi terinstal..."
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = roundBg("#1E293B", 12f, "#334155")
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        container.addView(etSearch)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(0, dp(8), 0, 0)
        }
        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listLayout)
        container.addView(scroll)

        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val installedApps = pm.queryIntentActivities(mainIntent, 0)
            .map { Triple(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .sortedBy { it.first.lowercase() }

        fun renderList(query: String) {
            listLayout.removeAllViews()
            val favs = prefs.getStringSet("favorite_apps", emptySet())?.toMutableSet() ?: mutableSetOf()
            val filtered = installedApps.filter { it.first.contains(query, ignoreCase = true) }

            for ((appName, pkgName, icon) in filtered) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundBg("#1E293B", 12f, null)
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                }
                val iv = ImageView(this).apply { setImageDrawable(icon) }
                val tv = TextView(this).apply {
                    text = appName
                    textSize = 13f
                    setTextColor(Color.WHITE)
                    setPadding(dp(10), 0, dp(6), 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        removeOverlayView(container)
                        launchTargetApp(pkgName)
                    }
                }
                val isFav = favs.contains(pkgName)
                val btnFav = TextView(this).apply {
                    text = if (isFav) "★" else "☆"
                    textSize = 18f
                    setTextColor(if (isFav) Color.parseColor("#FACC15") else Color.GRAY)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    setOnClickListener {
                        val updated = prefs.getStringSet("favorite_apps", emptySet())?.toMutableSet() ?: mutableSetOf()
                        if (updated.contains(pkgName)) updated.remove(pkgName) else updated.add(pkgName)
                        prefs.edit().putStringSet("favorite_apps", updated).apply()
                        renderList(etSearch.text.toString())
                    }
                }
                row.addView(iv, LinearLayout.LayoutParams(dp(34), dp(34)))
                row.addView(tv)
                row.addView(btnFav)
                listLayout.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) })
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = renderList(s?.toString() ?: "")
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        renderList("")
        activeWindows.add(container)
        windowManager.addView(container, params)
    }

    private fun launchTargetApp(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        try {
            val options = ActivityOptions.makeBasic()
            options.setLaunchBounds(Rect(80, 180, 820, 1280))
            startActivity(launchIntent, options.toBundle())
        } catch (_: Exception) {
            startActivity(launchIntent)
        }
    }

    private fun openNotesWindow() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#F20F172A", 20f, "#38BDF8")
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val params = createOverlayParams(dp(290), dp(320), focusable = true).apply { gravity = Gravity.CENTER }
        container.addView(createWindowHeader("Catatan Cepat", container, params,
            onMinimize = { removeOverlayView(container) },
            onClose = { removeOverlayView(container) }
        ))

        val etNotes = EditText(this).apply {
            setText(prefs.getString("quick_notes", ""))
            hint = "Tulis catatan di sini (otomatis tersimpan)..."
            textSize = 13f
            gravity = Gravity.TOP or Gravity.START
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            background = roundBg("#1E293B", 12f, "#334155")
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    prefs.edit().putString("quick_notes", s?.toString() ?: "").apply()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        container.addView(etNotes)
        activeWindows.add(container)
        windowManager.addView(container, params)
    }

    private fun openCalculatorWindow() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#F20F172A", 20f, "#38BDF8")
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val params = createOverlayParams(dp(260), WindowManager.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER }
        container.addView(createWindowHeader("Kalkulator", container, params,
            onMinimize = { removeOverlayView(container) },
            onClose = { removeOverlayView(container) }
        ))

        var current = ""
        var firstOperand = 0.0
        var operator = ""

        val display = TextView(this).apply {
            text = "0"
            textSize = 24f
            gravity = Gravity.END
            setTextColor(Color.WHITE)
            background = roundBg("#1E293B", 12f, null)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        container.addView(display)

        val grid = GridLayout(this).apply {
            columnCount = 4
            setPadding(0, dp(8), 0, 0)
        }
        val keys = listOf("7", "8", "9", "/", "4", "5", "6", "*", "1", "2", "3", "-", "C", "0", "=", "+")
        for (key in keys) {
            val btn = Button(this).apply {
                text = key
                setTextColor(Color.WHITE)
                background = roundBg(if (key in listOf("/", "*", "-", "+", "=")) "#2563EB" else "#1E293B", 10f, null)
                setOnClickListener {
                    when (key) {
                        "C" -> { current = ""; firstOperand = 0.0; operator = ""; display.text = "0" }
                        "+", "-", "*", "/" -> { firstOperand = current.toDoubleOrNull() ?: 0.0; operator = key; current = "" }
                        "=" -> {
                            val second = current.toDoubleOrNull() ?: 0.0
                            val res = when (operator) {
                                "+" -> firstOperand + second
                                "-" -> firstOperand - second
                                "*" -> firstOperand * second
                                "/" -> if (second != 0.0) firstOperand / second else 0.0
                                else -> second
                            }
                            display.text = if (res % 1.0 == 0.0) res.toLong().toString() else res.toString()
                            current = display.text.toString()
                        }
                        else -> { current += key; display.text = current }
                    }
                }
            }
            grid.addView(btn, GridLayout.LayoutParams().apply {
                width = 0; height = dp(44)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
        container.addView(grid)
        activeWindows.add(container)
        windowManager.addView(container, params)
    }

    private fun openTimerWindow() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#F20F172A", 20f, "#38BDF8")
            setPadding(dp(12), dp(10), dp(12), dp(12))
        }
        val params = createOverlayParams(dp(260), WindowManager.LayoutParams.WRAP_CONTENT, focusable = true).apply { gravity = Gravity.CENTER }
        container.addView(createWindowHeader("Timer", container, params,
            onMinimize = { removeOverlayView(container) },
            onClose = { activeTimer?.cancel(); removeOverlayView(container) }
        ))

        val tvCountdown = TextView(this).apply {
            text = "00:00"
            textSize = 32f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, dp(12), 0, dp(12))
        }
        val etSeconds = EditText(this).apply {
            hint = "Masukkan detik (contoh: 60)"
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            background = roundBg("#1E293B", 10f, null)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val btnStartTimer = Button(this).apply {
            text = "Mulai Timer"
            setTextColor(Color.WHITE)
            background = roundBg("#10B981", 10f, null)
            setOnClickListener {
                val secs = etSeconds.text.toString().toLongOrNull() ?: return@setOnClickListener
                activeTimer?.cancel()
                activeTimer = object : CountDownTimer(secs * 1000, 1000) {
                    override fun onTick(millisUntilFinished: Long) {
                        val rem = millisUntilFinished / 1000
                        tvCountdown.text = String.format("%02d:%02d", rem / 60, rem % 60)
                    }
                    override fun onFinish() {
                        tvCountdown.text = "SELESAI!"
                        Toast.makeText(this@FloatingService, "Waktu Timer Habis!", Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        }
        container.addView(tvCountdown)
        container.addView(etSeconds)
        container.addView(btnStartTimer)
        activeWindows.add(container)
        windowManager.addView(container, params)
    }

    private fun openSettingsWindow() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg("#F20F172A", 20f, "#38BDF8")
            setPadding(dp(12), dp(10), dp(12), dp(12))
        }
        val params = createOverlayParams(dp(295), WindowManager.LayoutParams.WRAP_CONTENT, focusable = true).apply { gravity = Gravity.CENTER }
        container.addView(createWindowHeader("Pengaturan", container, params,
            onMinimize = { removeOverlayView(container) },
            onClose = { removeOverlayView(container) }
        ))

        val tvOpacity = TextView(this).apply {
            text = "Transparansi Tombol Floating: ${(buttonAlpha * 100).toInt()}%"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setPadding(0, dp(6), 0, dp(4))
        }

        val seekBar = SeekBar(this).apply {
            max = 100
            progress = (buttonAlpha * 100).toInt().coerceAtLeast(2)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val safeProgress = progress.coerceAtLeast(2)
                    buttonAlpha = safeProgress / 100f
                    tvOpacity.text = "Transparansi Tombol Floating: $safeProgress%"
                    assistButton?.alpha = buttonAlpha
                    prefs.edit().putFloat("button_alpha", buttonAlpha).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val tvKeyLabel = TextView(this).apply {
            text = "Gemini API Key:"
            textSize = 12.5f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, dp(10), 0, dp(4))
        }

        val etKey = EditText(this).apply {
            setText(prefs.getString("gemini_api_key", ""))
            hint = "Tempel API Key AIzaSy..."
            textSize = 12f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            background = roundBg("#1E293B", 10f, "#334155")
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val btnSaveKey = Button(this).apply {
            text = "Simpan API Key"
            setTextColor(Color.WHITE)
            background = roundBg("#0284C7", 10f, null)
            setOnClickListener {
                prefs.edit().putString("gemini_api_key", etKey.text.toString().trim()).apply()
                Toast.makeText(this@FloatingService, "API Key Gemini disimpan!", Toast.LENGTH_SHORT).show()
            }
        }

        val btnStopService = Button(this).apply {
            text = "Hentikan Layanan Floating"
            setTextColor(Color.WHITE)
            background = roundBg("#EF4444", 12f, null)
            setOnClickListener { stopSelf() }
        }

        container.addView(tvOpacity)
        container.addView(seekBar)
        container.addView(tvKeyLabel)
        container.addView(etKey)
        container.addView(TextView(this).apply { height = dp(6) })
        container.addView(btnSaveKey)
        container.addView(TextView(this).apply { height = dp(12) })
        container.addView(btnStopService)

        activeWindows.add(container)
        windowManager.addView(container, params)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createWindowHeader(
        title: String,
        targetView: View,
        params: WindowManager.LayoutParams,
        onMinimize: () -> Unit,
        onClose: () -> Unit
    ): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(6))
        }

        val tvTitle = TextView(this).apply {
            text = title
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnMin = TextView(this).apply {
            text = "—"
            textSize = 13f
            setTextColor(Color.parseColor("#FACC15"))
            setPadding(dp(10), dp(2), dp(10), dp(2))
            setOnClickListener { onMinimize() }
        }

        val btnClose = TextView(this).apply {
            text = "✕"
            textSize = 14f
            setTextColor(Color.parseColor("#F87171"))
            setPadding(dp(10), dp(2), dp(6), dp(2))
            setOnClickListener { onClose() }
        }

        var initX = 0; var initY = 0; var touchX = 0f; var touchY = 0f
        bar.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { initX = params.x; initY = params.y; touchX = event.rawX; touchY = event.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(targetView, params)
                    true
                }
                else -> false
            }
        }

        bar.addView(tvTitle); bar.addView(btnMin); bar.addView(btnClose)
        return bar
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createResizeFooter(targetView: View, params: WindowManager.LayoutParams): LinearLayout {
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(4), 0, 0)
        }
        val resizeHandle = TextView(this).apply {
            text = "◢"
            textSize = 14f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(8), dp(2), dp(4), dp(2))
        }

        var initW = 0; var initH = 0; var touchX = 0f; var touchY = 0f
        resizeHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { initW = params.width; initH = params.height; touchX = event.rawX; touchY = event.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    params.width = (initW + (event.rawX - touchX).toInt()).coerceAtLeast(dp(220))
                    params.height = (initH + (event.rawY - touchY).toInt()).coerceAtLeast(dp(200))
                    windowManager.updateViewLayout(targetView, params)
                    true
                }
                else -> false
            }
        }
        footer.addView(resizeHandle)
        return footer
    }

    private fun createOverlayParams(width: Int, height: Int, focusable: Boolean = false): WindowManager.LayoutParams {
        val flags = if (focusable) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        return WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        )
    }

    private fun roundBg(fillHex: String, radiusDp: Float, strokeHex: String?): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun removeOverlayView(view: View?) {
        if (view != null) {
            try {
                windowManager.removeView(view)
                activeWindows.remove(view)
            } catch (_: Exception) {}
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        activeTimer?.cancel()
        networkExecutor.shutdownNow()
        activeWebViews.forEach { it.stopLoading(); it.destroy() }
        activeWebViews.clear()
        removeOverlayView(assistButton)
        removeOverlayView(mainPanel)
        activeWindows.toList().forEach { removeOverlayView(it) }
    }
}
