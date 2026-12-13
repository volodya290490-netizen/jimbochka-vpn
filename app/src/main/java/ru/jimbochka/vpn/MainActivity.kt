package ru.jimbochka.vpn

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {

    private var selectedProtocol = "VLESS + REALITY"
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 40, 28, 40)
            setBackgroundColor(Color.rgb(13, 18, 30))
        }

        fun text(value: String, size: Float): TextView {
            return TextView(this).apply {
                text = value
                textSize = size
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(8, 14, 8, 14)
            }
        }

        layout.addView(text("ДЖИМБОЧКА", 30f))
        layout.addView(text("Твой интернет. Твои правила.", 15f))

        status = text("Статус: не подключено", 17f)
        layout.addView(status)

        layout.addView(text("ВЫБЕРИ ПРОТОКОЛ", 16f))

        val protocols = listOf(
            "VLESS + REALITY",
            "WireGuard",
            "Shadowsocks",
            "SOCKS5"
        )

        protocols.forEach { protocol ->
            val button = Button(this).apply {
                this.text = protocol
                setOnClickListener {
                    selectedProtocol = protocol
                    status.text = "Выбран: $protocol"
                }
            }
            layout.addView(button)
        }

        val connect = Button(this).apply {
            text = "ПОДКЛЮЧИТЬСЯ"
            setOnClickListener { requestVpnPermission() }
        }
        layout.addView(connect)

        val disconnect = Button(this).apply {
            text = "ОТКЛЮЧИТЬСЯ"
            setOnClickListener {
                stopService(Intent(this@MainActivity, JimbochkaVpnService::class.java))
                getSharedPreferences(JimbochkaVpnService.PREFERENCES, MODE_PRIVATE)
                    .edit()
                    .putString(JimbochkaVpnService.STATUS_KEY, "VPN отключён")
                    .apply()
                refreshStatus()
            }
        }
        layout.addView(disconnect)

        val refresh = Button(this).apply {
            text = "ОБНОВИТЬ СТАТУС"
            setOnClickListener { refreshStatus() }
        }
        layout.addView(refresh)

        layout.addView(text("Джимбочка VPN • Версия 1.0", 12f))
        setContentView(layout)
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
        status.text = "Запуск VPN-ядра sing-box…"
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
            if (resultCode == RESULT_OK) {
                startVpnService()
            } else {
                status.text = "Разрешение VPN не выдано"
            }
        }
    }

    companion object {
        private const val REQUEST_VPN_PERMISSION = 1001
    }
}
