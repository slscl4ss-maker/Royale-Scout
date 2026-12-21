package com.royalescout

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.*
import android.widget.*
import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import java.net.HttpURLConnection

class ScoutOverlayService : Service() {

    private lateinit var wm: WindowManager
    private var bubble: TextView? = null
    private var elixir = 5.0
    private var elixirSpeed = 1
    private var elixirRunning = false
    private var elixirMenu: LinearLayout? = null
    private var lastElixirTick = 0L

    private val elixirHandler by lazy {
        android.os.Handler(mainLooper)
    }

    private fun updateElixir() {
        bubble?.text = elixir.toInt().toString()
    }

    private val elixirTicker = object : Runnable {
        override fun run() {
            val now = android.os.SystemClock.elapsedRealtime()
            if (elixirRunning) {
                val dt = (now - lastElixirTick) / 1000.0
                elixir = (elixir + dt * elixirSpeed / 2.8)
                    .coerceIn(0.0, 10.0)
                updateElixir()
            }
            lastElixirTick = now
            elixirHandler.postDelayed(this, 200)
        }
    }

    private fun closeElixirMenu() {
        elixirMenu?.let {
            if (it.isAttachedToWindow) wm.removeView(it)
        }
        elixirMenu = null
    }

    private fun showElixirMenu() {
        if (elixirMenu != null) {
            closeElixirMenu()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(bg)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        root.addView(label("Elixir Trainer", 18f, gold))

        root.addView(button("New battle") {
            elixir = 5.0
            elixirSpeed = 1
            lastElixirTick = android.os.SystemClock.elapsedRealtime()
            elixirRunning = true
            updateElixir()
            closeElixirMenu()
        })

        val speeds = LinearLayout(this)

        for (speed in 1..3) {
            speeds.addView(button("x" + speed) {
                elixirSpeed = speed
                closeElixirMenu()
            }, LinearLayout.LayoutParams(0, dp(44), 1f))
        }

        root.addView(speeds)

        for (start in listOf(1, 6)) {
            val row = LinearLayout(this)

            for (cost in start..start + 4) {
                row.addView(button(cost.toString()) {
                    elixir = (elixir - cost).coerceAtLeast(0.0)
                    updateElixir()
                    closeElixirMenu()
                }, LinearLayout.LayoutParams(0, dp(44), 1f))
            }

            root.addView(row)
        }

        root.addView(button("Pause / Resume") {
            elixirRunning = !elixirRunning
            lastElixirTick = android.os.SystemClock.elapsedRealtime()
            closeElixirMenu()
        })

        root.addView(button("Close") {
            closeElixirMenu()
        })

        val params = WindowManager.LayoutParams(
            dp(280), -2,
            windowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        wm.addView(root, params)
        elixirMenu = root
    }

    private var panel: LinearLayout? = null
    private var generation = 0

    private val api = "https://royale-scout-api.onrender.com"
    private val gold = Color.rgb(255,200,65)
    private val blue = Color.rgb(45,99,220)
    private val bg = Color.rgb(16,24,39)

    private fun dp(n: Int): Int =
        (n * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(14).toFloat()
        }

    private fun windowType(): Int =
        if (android.os.Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            WindowManager.LayoutParams.TYPE_PHONE

    private fun label(value: String, size: Float = 14f,
                      color: Int = Color.WHITE): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            setPadding(dp(5),dp(5),dp(5),dp(5))
        }

    private fun button(value: String, action: () -> Unit): Button =
        Button(this).apply {
            text = value
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(blue)
            setOnClickListener { action() }
        }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showBubble()
    }


    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        val channelId = "royale_scout_capture"

        val channel = android.app.NotificationChannel(
            channelId,
            "Royale Scout",
            android.app.NotificationManager.IMPORTANCE_LOW
        )

        val manager = getSystemService(
            android.app.NotificationManager::class.java
        )

        manager.createNotificationChannel(channel)

        val notification = android.app.Notification.Builder(
            this, channelId
        )
            .setContentTitle("Royale Scout")
            .setContentText("Ассистент активен")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setOngoing(true)
            .build()

        if (intent == null ||
            !intent.hasExtra("captureData")) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (android.os.Build.VERSION.SDK_INT >= 29) {
            startForeground(
                501,
                notification,
                android.content.pm.ServiceInfo
                    .FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(501, notification)
        }


        try {
            setupCapture(intent)
        } catch (e: Exception) {
            android.util.Log.e(
                "RoyaleScout", "Capture failed", e
            )
            releaseCapture()
            stopSelf()
        }

        return START_NOT_STICKY
    }


    private var projection:
        android.media.projection.MediaProjection? = null

    private var imageReader:
        android.media.ImageReader? = null

    private var virtualDisplay:
        android.hardware.display.VirtualDisplay? = null

    private fun releaseCapture() {
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null

        val active = projection
        projection = null
        active?.stop()
    }

    private fun setupCapture(intent: Intent) {
        releaseCapture()

        val data = intent.getParcelableExtra<Intent>(
            "captureData"
        ) ?: error("Capture permission missing")

        val resultCode = intent.getIntExtra(
            "captureResultCode", 0
        )

        val manager = getSystemService(
            android.media.projection.MediaProjectionManager::class.java
        )

        val metrics = android.util.DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(metrics)

        val active = manager.getMediaProjection(
            resultCode, data
        ) ?: error("MediaProjection unavailable")

        projection = active

        active.registerCallback(
            object : android.media.projection.MediaProjection.Callback() {
                override fun onStop() {
                    if (projection === active) {
                        projection = null
                        releaseCapture()
                        stopSelf()
                    }
                }
            },
            android.os.Handler(mainLooper)
        )

        val reader = android.media.ImageReader.newInstance(
            metrics.widthPixels,
            metrics.heightPixels,
            android.graphics.PixelFormat.RGBA_8888,
            2
        )

        imageReader = reader

        reader.setOnImageAvailableListener({ source ->
            
            val image = source.acquireLatestImage()

            if (image != null) {
                try {
                    if (scanRequested && !scanBusy) {
                        scanRequested = false
                        recognizeOpponent(image)
                    }
                } finally {
                    image.close()
                }
            }

        }, android.os.Handler(mainLooper))

        virtualDisplay = active.createVirtualDisplay(
            "RoyaleScout",
            metrics.widthPixels,
            metrics.heightPixels,
            metrics.densityDpi,
            android.hardware.display.DisplayManager
                .VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            null
        )

        android.util.Log.i(
            "RoyaleScout", "Screen capture ready"
        )
    }


    private var scanRequested = false
    private var scanBusy = false

    private val recognizer by lazy {
        com.google.mlkit.vision.text.TextRecognition
            .getClient(
                com.google.mlkit.vision.text.latin
                    .TextRecognizerOptions.DEFAULT_OPTIONS
            )
    }

    private fun recognizeOpponent(
        image: android.media.Image
    ) {
        scanBusy = true

        try {
            val plane = image.planes[0]
            val width = image.width
            val height = image.height

            val paddedWidth =
                plane.rowStride / plane.pixelStride

            val bitmap = android.graphics.Bitmap.createBitmap(
                paddedWidth,
                height,
                android.graphics.Bitmap.Config.ARGB_8888
            )

            bitmap.copyPixelsFromBuffer(plane.buffer)

            val cropped = android.graphics.Bitmap.createBitmap(
                bitmap,
                0,
                0,
                (width * 0.65).toInt(),
                (height * 0.13).toInt()
            )

            bitmap.recycle()

            val input =
                com.google.mlkit.vision.common.InputImage
                    .fromBitmap(cropped, 0)

            recognizer.process(input)
                .addOnSuccessListener { result ->
                    android.util.Log.i(
                        "RoyaleScoutOCR", result.text
                    )

                    Toast.makeText(
                        this,
                        result.text.ifBlank {
                            "Текст не распознан"
                        },
                        Toast.LENGTH_LONG
                    ).show()

                    
val lines = result.text.lines()
    .map { it.trim() }
    .filter { it.any { c -> c.isLetter() } }

val name = lines.getOrNull(0).orEmpty()
val clan = lines.getOrNull(1).orEmpty()

showPanel(name, clan)

                }
                .addOnFailureListener {
                    Toast.makeText(
                        this,
                        "Ошибка OCR",
                        Toast.LENGTH_SHORT
                    ).show()

                    showPanel()
                }
                .addOnCompleteListener {
                    cropped.recycle()
                    scanBusy = false
                }

        } catch (e: Exception) {
            scanBusy = false
            showPanel()
        }
    }

    private fun scanOpponent() {
        if (scanBusy || scanRequested) return

        if (imageReader == null) {
            showPanel()
            return
        }

        scanRequested = true

        android.os.Handler(mainLooper).postDelayed({
            if (scanRequested) {
                scanRequested = false
                showPanel()
            }
        }, 1500)
    }

    private fun showBubble() {
        if (bubble != null) return

        val view = label(elixir.toInt().toString(),24f,
            Color.rgb(230,180,255)).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.rgb(38,20,55))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.rgb(180,80,240))
            }
            elevation = dp(8).toFloat()
        }

        val params = WindowManager.LayoutParams(
            dp(54),dp(54),
            windowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(15)
            y = dp(180)
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var touchStarted = 0L

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    touchStarted = android.os.SystemClock.elapsedRealtime()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (kotlin.math.abs(dx) > dp(5) ||
                        kotlin.math.abs(dy) > dp(5)) {
                        moved = true
                    }
                    if (moved) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        wm.updateViewLayout(view,params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val duration = android.os.SystemClock.elapsedRealtime() - touchStarted
                        if (duration >= 500) {
                            showElixirMenu()
                        } else {
                            closeElixirMenu()
                            scanOpponent()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        wm.addView(view,params)
        bubble = view
        lastElixirTick = android.os.SystemClock.elapsedRealtime()
        elixirHandler.removeCallbacks(elixirTicker)
        elixirHandler.post(elixirTicker)
    }

    private fun showPanel(
        autoName: String = "",
        autoClan: String = ""
    ) {
        if (panel != null) return

        bubble?.visibility = View.GONE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(bg)
            setPadding(dp(12),dp(12),dp(12),dp(12))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        header.addView(
            label("ROYALE SCOUT",19f,gold),
            LinearLayout.LayoutParams(0,-2,1f)
        )

        header.addView(button("—") {
            closePanel()
        },LinearLayout.LayoutParams(dp(48),dp(42)))

        root.addView(header)

        val input = EditText(this).apply {
            hint = "Никнейм или тег"
            setHintTextColor(Color.LTGRAY)
            setTextColor(Color.WHITE)
            setSingleLine(true)
            setText(getSharedPreferences("scout",0)
                .getString("lastTag",""))
        }

        root.addView(input)

        val result = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val search = button("Найти игрока") {
            val tag = input.text.toString()
                .trim().removePrefix("#").uppercase()

            if (!tag.matches(Regex("[0289PYLQGRJCUV]{3,15}"))) {
                searchOpponent(input.text.toString().trim(), "", result)
                return@button

            } else if (false) {

                Toast.makeText(this,
                    "Проверь тег игрока",
                    Toast.LENGTH_SHORT).show()
            } else {
                getSharedPreferences("scout",0).edit()
                    .putString("lastTag",tag).apply()
                loadPlayer(tag,result)
            }
        }

        root.addView(search)

        val scroll = ScrollView(this)
        scroll.addView(result)

        root.addView(scroll,
            LinearLayout.LayoutParams(-1,0,1f))

        root.addView(button("Свернуть") {
            closePanel()
        })

        val width = minOf(dp(350),
            resources.displayMetrics.widthPixels - dp(24))

        val height = minOf(dp(540),
            resources.displayMetrics.heightPixels - dp(100))

        val params = WindowManager.LayoutParams(
            width,height,
            windowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode =
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        wm.addView(root,params)
        panel = root

        if (autoName.isNotBlank()) {
            input.setText(autoName)
            searchOpponent(autoName, autoClan, result)
        }
    }


    private fun searchOpponent(
        name: String,
        clan: String,
        result: LinearLayout
    ) {
        val id = ++generation

        result.removeAllViews()
        result.addView(label("Поиск: $name"))

        Thread {
            try {
                val query = java.net.URLEncoder.encode(
                    name, "UTF-8"
                )

                val data = org.json.JSONObject(
                    request("/search?name=$query")
                )

                val players = data.getJSONArray("results")

                val matches = (0 until players.length())
                    .map { players.getJSONObject(it) }

                val exact = matches.filter {
                    it.optString("name")
                        .equals(name, ignoreCase = true)
                }

                val clanMatches = exact.filter {
                    clan.isNotBlank() &&
                    it.optString("clan")
                        .equals(clan, ignoreCase = true)
                }

                val selected = when {
                    clanMatches.size == 1 ->
                        clanMatches.first()
                    exact.size == 1 &&
                        clan.isBlank() -> exact.first()
                    else -> null
                }

                android.os.Handler(mainLooper).post {
                    if (panel != null && id == generation) {
                        result.removeAllViews()

                        if (selected != null) {
                            loadPlayer(
                                selected.optString("tag")
                                    .removePrefix("#"),
                                result
                            )
                        } else if (matches.isEmpty()) {
                            result.addView(
                                label("Игрок не найден")
                            )
                        } else {
                            result.addView(
                                label("Выбери соперника")
                            )

                            for (player in matches.take(10)) {
                                val tag = player.optString("tag")
                                val title = player.optString("name")
                                val group = player.optString("clan")

                                result.addView(
                                    button("$title | $group") {
                                        loadPlayer(
                                            tag.removePrefix("#"),
                                            result
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                android.os.Handler(mainLooper).post {
                    if (panel != null && id == generation) {
                        result.removeAllViews()
                        result.addView(
                            label("Ошибка поиска: " + e.message)
                        )
                    }
                }
            }
        }.start()
    }

    private fun request(path: String): String {
        val conn = URL(api + path)
            .openConnection() as HttpURLConnection

        conn.connectTimeout = 90000
        conn.readTimeout = 90000

        try {
            if (conn.responseCode != 200)
                throw Exception("HTTP ${conn.responseCode}")

            return conn.inputStream.bufferedReader()
                .use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun loadPlayer(tag: String, result: LinearLayout) {
        val id = ++generation

        result.removeAllViews()
        result.addView(label("Загрузка...",14f,gold))

        Thread {
            try {
                val p = JSONObject(request("/player/$tag"))

                android.os.Handler(mainLooper).post {
                    if (panel != null && id == generation) {
                        result.removeAllViews()

                        result.addView(label(
                            p.optString("name"),21f,gold))

                        result.addView(label(
                            "Кубки: ${p.optInt("trophies")}",18f))

                        val wins = p.optInt("wins")
                        val losses = p.optInt("losses")
                        val total = wins + losses
                        val rate = if (total > 0)
                            wins * 100.0 / total else 0.0

                        result.addView(label(
                            "Win Rate: %.1f%%".format(rate)))

                        result.addView(label(
                            "Текущая колода",18f,gold))

                        showDeck(p.optJSONArray("currentDeck"),result,id)
                    }
                }

                val battles = JSONArray(request("/battlelog/$tag"))

                android.os.Handler(mainLooper).post {
                    if (panel != null && id == generation) {
                        result.addView(label(
                            "Последние бои",18f,gold))

                        for (i in 0 until minOf(10,battles.length())) {
                            val b = battles.getJSONObject(i)
                            val team = b.optJSONArray("team")
                                ?.optJSONObject(0)
                            val enemy = b.optJSONArray("opponent")
                                ?.optJSONObject(0)

                            val a = team?.optInt("crowns") ?: 0
                            val c = enemy?.optInt("crowns") ?: 0

                            val status = when {
                                a > c -> "Победа"
                                a < c -> "Поражение"
                                else -> "Ничья"
                            }

                            val color = when {
                                a > c -> Color.GREEN
                                a < c -> Color.RED
                                else -> Color.LTGRAY
                            }

                            result.addView(label(
                                "$status $a:$c",15f,color))

                            result.addView(label(
                                enemy?.optString("name") ?: "Игрок"))
                        }
                    }
                }
            } catch (e: Exception) {
                android.os.Handler(mainLooper).post {
                    if (panel != null && id == generation) {
                        result.addView(label(
                            "Ошибка: ${e.message}",14f,Color.RED))
                    }
                }
            }
        }.start()
    }

    private fun showDeck(cards: JSONArray?,
                         result: LinearLayout,id: Int) {
        if (cards == null) return

        var row: LinearLayout? = null
        var cost = 0

        for (i in 0 until cards.length()) {
            val card = cards.getJSONObject(i)

            if (i % 4 == 0) {
                row = LinearLayout(this)
                result.addView(row)
            }

            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0,-2,1f)
            }

            val image = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1,dp(72))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }

            cell.addView(image)

            val name = label(card.optString("name"),10f)
            name.gravity = Gravity.CENTER
            cell.addView(name)

            row?.addView(cell)

            cost += card.optInt("elixirCost")

            val url = card.optJSONObject("iconUrls")
                ?.optString("medium") ?: ""

            if (url.startsWith("https://")) {
                Thread {
                    try {
                        val conn = URL(url).openConnection()
                        conn.connectTimeout = 15000
                        conn.readTimeout = 15000

                        val bitmap = conn.getInputStream().use {
                            BitmapFactory.decodeStream(it)
                        }

                        android.os.Handler(mainLooper).post {
                            if (panel != null && id == generation)
                                image.setImageBitmap(bitmap)
                        }
                    } catch (_: Exception) {}
                }.start()
            }
        }

        if (cards.length() > 0)
            result.addView(label(
                "Средний эликсир: %.1f".format(
                    cost.toDouble()/cards.length()),14f,gold))
    }

    private fun closePanel() {
        generation++
        panel?.let {
            if (it.isAttachedToWindow) wm.removeView(it)
        }
        panel = null
        bubble?.visibility = View.VISIBLE
    }

    override fun onDestroy() {
        elixirRunning = false
        elixirHandler.removeCallbacks(elixirTicker)
        closeElixirMenu()
        scanRequested = false
        recognizer.close()
        releaseCapture()
        closePanel()

        bubble?.let {
            if (it.isAttachedToWindow) wm.removeView(it)
        }

        bubble = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
