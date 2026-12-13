package ru.jimbochka.vpn

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var linkInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24, 28, 24, 28)
            setBackgroundColor(Color.rgb(13, 18, 30))
        }

        fun text(value: String, size: Float): TextView =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(8, 12, 8, 12)
            }

        layout.addView(text("ДЖИМБОЧКА", 30f))
        layout.addView(text("Твой интернет. Твои правила.", 15f))

        status = text("Статус: не подключено", 17f)
        layout.addView(status)

        layout.addView(text("ПОДКЛЮЧЕНИЕ VLESS + REALITY", 17f))

        linkInput = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            hint = "Вставь сюда VLESS-ссылку"
            textSize = 14f
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setPadding(12, 12, 12, 12)
            setBackgroundColor(Color.rgb(35, 44, 62))
            setSingleLine(false)
        }
        layout.addView(linkInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val prefs = getSharedPreferences(JimbochkaVpnService.PREFERENCES, MODE_PRIVATE)
        linkInput.setText(prefs.getString(JimbochkaVpnService.VLESS_LINK_KEY, ""))

        val save = Button(this).apply {
            text = "СОХРАНИТЬ VLESS-ССЫЛКУ"
            setOnClickListener {
                val value = linkInput.text.toString().trim()
                if (!value.startsWith("vless://", ignoreCase = true)) {
                    status.text = "Вставь корректную ссылку, начинающуюся с vless://"
                } else {
                    prefs.edit().putString(JimbochkaVpnService.VLESS_LINK_KEY, value).apply()
                    status.text = "VLESS-ссылка сохранена"
                }
            }
        }
        layout.addView(save)

        val connect = Button(this).apply {
            text = "ПОДКЛЮЧИТЬСЯ"
            setOnClickListener {
                val value = linkInput.text.toString().trim()
                if (!value.startsWith("vless://", ignoreCase = true)) {
                    status.text = "Сначала вставь и сохрани VLESS-ссылку"
                } else {
                    prefs.edit().putString(JimbochkaVpnService.VLESS_LINK_KEY, value).apply()
                    requestVpnPermission()
                }
            }
        }
        layout.addView(connect)

        val disconnect = Button(this).apply {
            text = "ОТКЛЮЧИТЬСЯ"
            setOnClickListener {
                stopService(Intent(this@MainActivity, JimbochkaVpnService::class.java))
                prefs.edit().putString(JimbochkaVpnService.STATUS_KEY, "VPN отключён").apply()
                refreshStatus()
            }
        }
        layout.addView(disconnect)

        val refresh = Button(this).apply {
            text = "ОБНОВИТЬ СТАТУС"
            setOnClickListener { refreshStatus() }
        }
        layout.addView(refresh)
        layout.addView(text("Джимбочка VPN • Версия 1.1", 12f))

        val scroll = ScrollView(this).apply { addView(layout) }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val saved = getSharedPreferences(JimbochkaVpnService.PREFERENCES, MODE_PRIVATE)
            .getString(JimbochkaVpnService.STATUS_KEY, null)
        status.text = saved ?: "Статус: не подключено"
    }

    private fun requestVpnPermission() {
        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) {
            startActivityForResult(permissionIntent, REQUEST_VPN_PERMISSION)
        } else {
            startVpnService()
        }
    }

    private fun startVpnService() {
        status.text = "Запуск VLESS + REALITY…"
        val intent = Intent(this, JimbochkaVpnService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VPN_PERMISSION) {
            if (resultCode == RESULT_OK) startVpnService()
            else status.text = "Разрешение VPN не выдано"
        }
    }

    companion object {
        private const val REQUEST_VPN_PERMISSION = 1001
    }
}
