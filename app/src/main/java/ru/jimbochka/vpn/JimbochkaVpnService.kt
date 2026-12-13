package ru.jimbochka.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.net.Uri
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.Notification as BoxNotification

/**
 * Android VPN host for sing-box 1.14.0.
 * VLESS + REALITY profiles are imported from standard vless:// share links.
 */
class JimbochkaVpnService : VpnService(), PlatformInterface, CommandServerHandler {

    private var commandServer: CommandServer? = null
    private var tunDescriptor: android.os.ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (VpnService.prepare(this) != null) {
            saveStatus("Нет разрешения Android на VPN")
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification("Запуск VPN-ядра"))
        saveStatus("Запуск VPN-ядра sing-box…")

        Thread {
            try {
                startLibbox()
                saveStatus("VLESS + REALITY: профиль запущен")
                updateNotification("VLESS + REALITY активно")
            } catch (error: Throwable) {
                Log.e(TAG, "Failed to start sing-box", error)
                saveStatus("Ошибка запуска: ${error.message ?: error.javaClass.simpleName}")
                stopEngine()
                stopSelf()
            }
        }.start()

        return START_NOT_STICKY
    }

    private fun startLibbox() {
        val workingDirectory = getExternalFilesDir(null) ?: filesDir
        workingDirectory.mkdirs()
        cacheDir.mkdirs()

        Libbox.setup(
            SetupOptions().apply {
                basePath = filesDir.absolutePath
                workingPath = workingDirectory.absolutePath
                tempPath = cacheDir.absolutePath
                fixAndroidStack = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                logMaxLines = 1000
                debug = false
            }
        )

        val link = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
            .getString(VLESS_LINK_KEY, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: error("Сначала добавь VLESS-ссылку в приложении")

        val config = buildVlessRealityConfig(link)
        val server = Libbox.newCommandServer(this, this)
        commandServer = server
        server.start()
        server.startOrReloadService(config, OverrideOptions())
    }

    private fun buildVlessRealityConfig(link: String): String {
        val uri = Uri.parse(link)
        require(uri.scheme.equals("vless", ignoreCase = true)) {
            "Поддерживаются только ссылки vless://"
        }

        val uuid = uri.userInfo?.takeIf { it.isNotBlank() }
            ?: error("В ссылке не найден UUID")
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: error("В ссылке не найден адрес сервера")
        val port = uri.port.takeIf { it in 1..65535 }
            ?: error("В ссылке указан неверный порт")

        val security = uri.getQueryParameter("security") ?: ""
        require(security.equals("reality", ignoreCase = true)) {
            "Пока поддерживается только VLESS + REALITY"
        }

        val publicKey = uri.getQueryParameter("pbk")?.takeIf { it.isNotBlank() }
            ?: error("В ссылке не найден ключ REALITY (pbk)")
        val shortId = uri.getQueryParameter("sid") ?: ""
        val serverName = uri.getQueryParameter("sni")?.takeIf { it.isNotBlank() }
            ?: error("В ссылке не найден SNI (sni)")
        val fingerprint = uri.getQueryParameter("fp")?.takeIf { it.isNotBlank() } ?: "chrome"
        val flow = uri.getQueryParameter("flow")?.takeIf { it.isNotBlank() }
        val transport = uri.getQueryParameter("type") ?: "tcp"
        require(transport.equals("tcp", ignoreCase = true)) {
            "Эта версия пока поддерживает VLESS REALITY только с TCP"
        }

        val reality = JSONObject()
            .put("enabled", true)
            .put("public_key", publicKey)
            .put("short_id", shortId)

        val tls = JSONObject()
            .put("enabled", true)
            .put("server_name", serverName)
            .put("utls", JSONObject()
                .put("enabled", true)
                .put("fingerprint", fingerprint))
            .put("reality", reality)

        val proxy = JSONObject()
            .put("type", "vless")
            .put("tag", "proxy")
            .put("server", host)
            .put("server_port", port)
            .put("uuid", uuid)
            .put("network", "tcp")
            .put("tls", tls)
        if (flow != null) proxy.put("flow", flow)

        val tun = JSONObject()
            .put("type", "tun")
            .put("tag", "tun-in")
            .put("interface_name", "tun0")
            .put("address", JSONArray()
                .put("172.19.0.1/30")
                .put("fdfe:dcba:9876::1/126"))
            .put("mtu", 1500)
            .put("auto_route", true)
            .put("strict_route", true)

        val dnsServer = JSONObject()
            .put("type", "udp")
            .put("tag", "dns")
            .put("server", "1.1.1.1")
            .put("detour", "proxy")

        return JSONObject()
            .put("log", JSONObject().put("level", "info"))
            .put("dns", JSONObject()
                .put("servers", JSONArray().put(dnsServer))
                .put("final", "dns"))
            .put("inbounds", JSONArray().put(tun))
            .put("outbounds", JSONArray()
                .put(proxy)
                .put(JSONObject().put("type", "direct").put("tag", "direct")))
            .put("route", JSONObject().put("final", "proxy"))
            .toString()
    }

    private fun stopEngine() {
        runCatching {
            tunDescriptor?.close()
            tunDescriptor = null
        }
        runCatching {
            commandServer?.closeService()
            commandServer?.close()
            commandServer = null
        }
    }

    override fun onRevoke() {
        saveStatus("VPN отключён системой Android")
        stopEngine()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopEngine()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    // PlatformInterface: create and hand sing-box its Android TUN descriptor.
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    // ProcFS is not used by this Android VPN host.
    override fun useProcFS(): Boolean = false

    override fun autoDetectInterfaceControl(fd: Int) {
        if (!protect(fd)) {
            error("Не удалось защитить сетевой сокет sing-box")
        }
    }

    override fun openTun(options: TunOptions): Int {
        if (VpnService.prepare(this) != null) {
            error("Не выдано разрешение Android на VPN")
        }

        val builder = Builder()
            .setSession("Джимбочка VPN")
            .setMtu(options.mtu)

        val inet4 = options.inet4Address
        var hasIpv4 = false
        if (inet4 != null) {
            while (inet4.hasNext()) {
                val address = inet4.next()
                builder.addAddress(address.address(), address.prefix())
                hasIpv4 = true
            }
        }

        val inet6 = options.inet6Address
        var hasIpv6 = false
        if (inet6 != null) {
            while (inet6.hasNext()) {
                val address = inet6.next()
                builder.addAddress(address.address(), address.prefix())
                hasIpv6 = true
            }
        }

        if (options.autoRoute) {
            val dnsServers = runCatching { options.dnsServerAddress }.getOrNull()
            if (dnsServers != null) {
                while (dnsServers.hasNext()) {
                    val dns = dnsServers.next()
                    if (dns.isNotBlank()) builder.addDnsServer(dns)
                }
            }

            val ipv4Routes = options.inet4RouteRange
            if (hasIpv4 && ipv4Routes != null && ipv4Routes.hasNext()) {
                while (ipv4Routes.hasNext()) {
                    val route = ipv4Routes.next()
                    builder.addRoute(route.address(), route.prefix())
                }
            } else if (hasIpv4) {
                builder.addRoute("0.0.0.0", 0)
            }

            val ipv6Routes = options.inet6RouteRange
            if (hasIpv6 && ipv6Routes != null && ipv6Routes.hasNext()) {
                while (ipv6Routes.hasNext()) {
                    val route = ipv6Routes.next()
                    builder.addRoute(route.address(), route.prefix())
                }
            } else if (hasIpv6) {
                builder.addRoute("::", 0)
            }
        }

        // Keep Jimbochka's own sockets outside its VPN to prevent a routing loop.
        runCatching { builder.addDisallowedApplication(packageName) }

        val descriptor = builder.establish()
            ?: error("Android не смог создать VPN-туннель")
        tunDescriptor?.close()
        tunDescriptor = descriptor
        return descriptor.fd
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): ConnectionOwner = ConnectionOwner()

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) = Unit

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) = Unit

    override fun getInterfaces(): NetworkInterfaceIterator = object : NetworkInterfaceIterator {
        override fun hasNext(): Boolean = false
        override fun next(): LibboxNetworkInterface = error("No interface information available")
    }

    override fun underNetworkExtension(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun readWIFIState(): WIFIState? = null

    override fun clearDNSCache() = Unit

    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun sendNotification(notification: BoxNotification) = Unit

    override fun cancelNotification(identifier: String, typeID: Int) = Unit

    // User lookup is not used by this Android client.
    override fun lookupUser(username: String): PlatformUser {
        error("Platform user lookup is not supported on Android")
    }

    // Neighbor-table integration is not needed by this Android client.
    override fun lookupSFTPServer(): String = ""

    override fun readSystemSSHHostKey(): String = ""

    override fun tailscaleHostname(): String = ""

    override fun usePlatformBridge(): Boolean = false

    override fun createBridge(options: BridgeOptions?): BridgeSession {
        error("Platform bridge is not supported on Android")
    }

    override fun startNeighborMonitor(listener: NeighborUpdateListener) = Unit

    override fun closeNeighborMonitor(listener: NeighborUpdateListener) = Unit

    // Interactive platform shell is not supported by this Android client.
    override fun openShellSession(
        user: PlatformUser?,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int
    ): ShellSession {
        error("Platform shell is not supported on Android")
    }

    // Android does not provide a platform shell for sing-box.
    override fun usePlatformShell(): Boolean = false

    override fun checkPlatformShell() = Unit

    // libbox requires this callback; Android does not need extra interface registration here.
    override fun registerMyInterface(name: String) = Unit

    // CommandServerHandler callbacks.
    override fun serviceStop() {
        saveStatus("VPN отключён")
        stopSelf()
    }

    override fun serviceReload() = Unit

    override fun getSystemProxyStatus(): SystemProxyStatus? = SystemProxyStatus()

    override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

    override fun writeDebugMessage(message: String?) {
        if (message != null) Log.d(TAG, message)
    }

    // Native crash trigger is not used in the production Android client.
    override fun triggerNativeCrash() = Unit

    // SSH agent forwarding is not used by Jimbochka.
    override fun connectSSHAgent(): Int = -1

    private fun saveStatus(value: String) {
        getSharedPreferences(PREFERENCES, MODE_PRIVATE)
            .edit()
            .putString(STATUS_KEY, value)
            .apply()
    }

    private fun buildNotification(message: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Джимбочка VPN",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Джимбочка")
                .setContentText(message)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Джимбочка")
                .setContentText(message)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }

    companion object {
        private const val TAG = "JimbochkaVpnService"
        private const val NOTIFICATION_ID = 4101
        private const val CHANNEL_ID = "jimbochka_vpn"
        const val PREFERENCES = "jimbochka"
        const val STATUS_KEY = "vpn_status"
        const val VLESS_LINK_KEY = "vless_link"
    }
}
