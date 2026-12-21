package com.royalescout

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.*
import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import java.net.HttpURLConnection

class MainActivity : Activity() {

    private val api = "https://royale-scout-api.onrender.com"
    private lateinit var page: LinearLayout
    private lateinit var result: LinearLayout
    private lateinit var tagInput: EditText
    private lateinit var search: Button

    private val bg = Color.rgb(12,18,32)
    private val panel = Color.rgb(25,36,55)
    private val blue = Color.rgb(45,99,220)
    private val gold = Color.rgb(255,200,65)
    private val muted = Color.rgb(155,170,195)

    private fun dp(n: Int): Int =
        (n * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(12).toFloat()
        }

    private fun label(
        value: String,
        size: Float = 16f,
        color: Int = Color.WHITE,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(4), dp(6), dp(4), dp(6))
    }

    private fun button(value: String, action: () -> Unit): Button =
        Button(this).apply {
            text = value
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(blue)
            setOnClickListener { action() }
        }

    private fun section(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(panel)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1,-2).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            fitsSystemWindows = true
        }

        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16),dp(24),dp(16),dp(24))
        }

        scroll.addView(page)
        setContentView(scroll)

        page.addView(label("ROYALE SCOUT",28f,gold,true))
        page.addView(label("PLAYER INTELLIGENCE",12f,muted))

        val inputPanel = section()
        inputPanel.addView(label("Поиск игрока",20f,Color.WHITE,true))

        tagInput = EditText(this).apply {
            hint = "Никнейм или тег"
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            setSingleLine(true)
            setText(getPreferences(0).getString("lastTag",""))
        }

        inputPanel.addView(tagInput)

        search = button("Найти игрока") {
            loadPlayer()
        }

        inputPanel.addView(search)
        page.addView(inputPanel)

        result = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        page.addView(result)

        val overlay = section()
        overlay.addView(label("Плавающий ассистент",20f,Color.WHITE,true))

        overlay.addView(button("Включить ассистента") {
            enableOverlay()
        })

        overlay.addView(button("Остановить ассистента") {
            stopService(Intent(this,ScoutOverlayService::class.java))
        })

        page.addView(overlay)
        page.addView(label("Royale Scout 0.2.0",12f,muted))
    }

    private fun request(path: String): String {
        val conn = URL(api + path).openConnection() as HttpURLConnection
        conn.connectTimeout = 90000
        conn.readTimeout = 90000
        try {
            val status = conn.responseCode
            if (status != 200) {
                throw Exception("HTTP $status")
            }
            return conn.inputStream.bufferedReader().use {
                it.readText()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun searchByName(name: String) {
        search.isEnabled = false
        result.removeAllViews()
        result.addView(label("Поиск игроков...",16f,muted))

        Thread {
            try {
                val query = java.net.URLEncoder.encode(name,"UTF-8")
                val data = JSONObject(request("/search?name=$query"))
                val players = data.getJSONArray("results")

                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        result.removeAllViews()
                        search.isEnabled = true

                        if (players.length() == 0) {
                            result.addView(label(
                                "Игроки не найдены в базе",16f,muted))
                        } else {
                            result.addView(label(
                                "Найдено: "+players.length(),18f,gold))

                            for (i in 0 until players.length()) {
                                val player = players.getJSONObject(i)
                                val tag = player.optString("tag")
                                val title = player.optString("name")
                                val trophies = player.optInt("trophies")
                                val clan = player.optString("clan","")

                                val item = label(
                                    "$title\\n$tag | Кубки: $trophies\\n$clan",
                                    16f,android.graphics.Color.WHITE)

                                item.setPadding(16,24,16,24)
                                item.setOnClickListener {
                                    tagInput.setText(tag)
                                    loadPlayer()
                                }
                                result.addView(item)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        search.isEnabled = true
                        result.removeAllViews()
                        result.addView(label(
                            "Ошибка поиска: "+e.message,16f,muted))
                    }
                }
            }
        }.start()
    }

    private fun loadPlayer() {
        val query = tagInput.text.toString().trim()

        if (!query.startsWith("#") &&
            !query.uppercase().matches(Regex("[0289PYLQGRJCUV]{3,15}"))) {
            if (query.length in 2..100) {
                searchByName(query)
            } else {
                Toast.makeText(this,
                    "Введите никнейм или тег",
                    Toast.LENGTH_SHORT).show()
            }
            return
        }

        val tag = tagInput.text.toString()
            .trim().removePrefix("#").uppercase()

        if (!tag.matches(Regex("[0289PYLQGRJCUV]{3,15}"))) {
            Toast.makeText(this,"Проверь тег игрока",Toast.LENGTH_SHORT).show()
            return
        }

        search.isEnabled = false
        result.removeAllViews()
        result.addView(label("Загрузка данных...",16f,muted))

        Thread {
            try {
                val player = JSONObject(request("/player/$tag"))

                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        getPreferences(0).edit()
                            .putString("lastTag",tag).apply()
                        showPlayer(player)
                        search.isEnabled = true
                    }
                }

                try {
                    val battles = JSONArray(request("/battlelog/$tag"))
                    runOnUiThread {
                        if (!isDestroyed && !isFinishing &&
                            tagInput.text.toString().trim()
                                .removePrefix("#").uppercase() == tag) {
                            showBattles(battles)
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        if (!isDestroyed && !isFinishing) {
                            Toast.makeText(this,
                                "История боёв недоступна",
                                Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        result.removeAllViews()
                        result.addView(label(
                            "Ошибка: ${e.message}",16f,Color.RED))
                        search.isEnabled = true
                    }
                }
            }
        }.start()
    }

    private fun showPlayer(p: JSONObject) {
        result.removeAllViews()

        val profile = section()

        profile.addView(label(p.optString("name"),26f,gold,true))
        profile.addView(label(p.optString("tag"),14f,muted))

        val wins = p.optInt("wins")
        val losses = p.optInt("losses")
        val total = wins + losses
        val rate = if (total > 0) wins * 100.0 / total else 0.0

        profile.addView(label("Кубки: ${p.optInt("trophies")}",24f,gold,true))
        profile.addView(label("Рекорд: ${p.optInt("bestTrophies")}"))
        profile.addView(label("Уровень короля: ${p.optInt("kingTowerLevel")}"))
        profile.addView(label("Победы: $wins"))
        profile.addView(label("Поражения: $losses"))
        profile.addView(label("Win Rate: %.1f%%".format(rate)))
        profile.addView(label("Клан: ${p.optJSONObject("clan")?.optString("name") ?: "Нет"}"))

        result.addView(profile)

        val deck = section()
        deck.addView(label("Текущая колода",21f,Color.WHITE,true))

        val cards = p.optJSONArray("currentDeck")

        if (cards != null) {
            var row: LinearLayout? = null
            var cost = 0

            for (i in 0 until cards.length()) {
                val card = cards.getJSONObject(i)

                if (i % 4 == 0) {
                    row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    deck.addView(row)
                }

                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0,-2,1f)
                }

                val image = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(-1,dp(90))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }

                cell.addView(image)

                val name = label(card.optString("name"),11f)
                name.gravity = android.view.Gravity.CENTER
                cell.addView(name)

                cell.addView(label(
                    "Ур. ${card.optInt("level")}",11f,gold))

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
                            runOnUiThread {
                                if (!isDestroyed) image.setImageBitmap(bitmap)
                            }
                        } catch (_: Exception) {}
                    }.start()
                }
            }

            if (cards.length() > 0) {
                deck.addView(label(
                    "Средний эликсир: %.1f".format(
                        cost.toDouble()/cards.length()),16f,gold))
            }
        }

        result.addView(deck)
    }

    private fun showBattles(battles: JSONArray) {
        val history = section()
        history.addView(label("Последние бои",21f,Color.WHITE,true))

        for (i in 0 until minOf(10,battles.length())) {
            val b = battles.getJSONObject(i)
            val team = b.optJSONArray("team")?.optJSONObject(0)
            val enemy = b.optJSONArray("opponent")?.optJSONObject(0)

            val a = team?.optInt("crowns") ?: 0
            val c = enemy?.optInt("crowns") ?: 0

            val status = when {
                a > c -> "ПОБЕДА"
                a < c -> "ПОРАЖЕНИЕ"
                else -> "НИЧЬЯ"
            }

            val color = when {
                a > c -> Color.GREEN
                a < c -> Color.rgb(255,90,90)
                else -> muted
            }

            history.addView(label("$status  $a : $c",16f,color,true))
            history.addView(label(
                "Противник: ${enemy?.optString("name") ?: "Неизвестен"}",
                14f,muted))
        }

        result.addView(history)
    }

    private fun enableOverlay() {
        if (Settings.canDrawOverlays(this)) {
            
val manager = getSystemService(
    android.content.Context.MEDIA_PROJECTION_SERVICE
) as android.media.projection.MediaProjectionManager

startActivityForResult(
    manager.createScreenCaptureIntent(), 501
)

        } else {
            startActivity(Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ))
            Toast.makeText(this,
                "Разреши показ поверх других приложений",
                Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(
            requestCode, resultCode, data
        )

        if (requestCode == 501 &&
            resultCode == RESULT_OK &&
            data != null
        ) {
            val service = Intent(
                this, ScoutOverlayService::class.java
            )

            service.putExtra(
                "captureResultCode", resultCode
            )
            service.putExtra("captureData", data)

            startForegroundService(service)
        }
    }

}
