
package ru.jimbochka.vpn

import android.app.Activity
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
            setOnClickListener {
                status.text =
                    "Протокол: $selectedProtocol\nVPN-ядро ещё не подключено"
            }
        }

        layout.addView(connect)

        layout.addView(
            text("Джимбочка VPN • Версия 1.0", 12f)
        )

        setContentView(layout)
    }
}
