package com.royalescout

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var tagInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(28, 42, 28, 24)
            setBackgroundColor(0xFF10131B.toInt())
        }

        fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                this.text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, 14)
            }

        page.addView(text("ROYALE SCOUT", 26f, 0xFFFFFFFF.toInt(), true))
        page.addView(text("Clash Royale player scout", 14f, 0xFF9BA7BC.toInt()))
        page.addView(text("Поиск игрока", 18f, 0xFFFFFFFF.toInt(), true))

        tagInput = EditText(this).apply {
            hint = "Тег игрока, например #ABC123"
            setHintTextColor(0xFF788398.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setSingleLine(true)
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0xFF202838.toInt())
        }
        page.addView(tagInput, LinearLayout.LayoutParams(-1, -2))

        val search = Button(this).apply {
            text = "Проверить тег"
            setOnClickListener {
                val tag = tagInput.text.toString().trim().removePrefix("#").uppercase()
                if (tag.isBlank() || !tag.matches(Regex("[0289PYLQGRJCUV]{3,15}"))) {
                    Toast.makeText(this@MainActivity, "Проверь тег игрока", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Тег принят: #$tag. Подключение API будет добавлено следующим этапом.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        page.addView(search)

        page.addView(text(
            "Плавающая кнопка поверх игры",
            18f, 0xFFFFFFFF.toInt(), true
        ))
        page.addView(text(
            "Для отображения поверх Clash Royale Android запросит отдельное разрешение.",
            14f, 0xFF9BA7BC.toInt()
        ))

        page.addView(Button(this).apply {
            text = "Включить плавающую кнопку"
            setOnClickListener { enableOverlay() }
        })
        page.addView(Button(this).apply {
            text = "Остановить плавающую кнопку"
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScoutOverlayService::class.java))
            }
        })

        page.addView(text(
            "Версия 0.1.0 • Начальная сборка интерфейса",
            12f, 0xFF788398.toInt()
        ))
        page.addView(text(
            "Важно: поиск по нику и получение данных игрока пока не подключены. Для официального Clash Royale API потребуется серверный прокси; секретный API-токен нельзя помещать в APK.",
            13f, 0xFFFFC56D.toInt()
        ))

        setContentView(page)
    }

    private fun enableOverlay() {
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, ScoutOverlayService::class.java))
        } else {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(this, "Разреши показ поверх других приложений и вернись в Royale Scout", Toast.LENGTH_LONG).show()
        }
    }
}
