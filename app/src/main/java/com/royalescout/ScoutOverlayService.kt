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

    private fun showBubble() {
        if (bubble != null) return

        val view = label("RS",18f,gold).apply {
            gravity = Gravity.CENTER
            background = rounded(bg)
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

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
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
                    if (!moved) showPanel()
                    true
                }
                else -> false
            }
        }

        wm.addView(view,params)
        bubble = view
    }

    private fun showPanel() {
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
            hint = "Тег игрока"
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
        closePanel()

        bubble?.let {
            if (it.isAttachedToWindow) wm.removeView(it)
        }

        bubble = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
