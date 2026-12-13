package ru.jimbochka.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.util.Log
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListenerRef
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListenerRef
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.Notification as BoxNotification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptionsRef
import io.nekohasekai.libbox.WIFIState
import io.nekohasekai.libbox.newCommandServer
import io.nekohasekai.libbox.newConnectionOwner
import io.nekohasekai.libbox.newOverrideOptions
import io.nekohasekai.libbox.newSetupOptions
import io.nekohasekai.libbox.newSystemProxyStatus
import io.nekohasekai.libbox.setup
import java.io.File

/**
 * Minimal Android host for sing-box 1.14.0.
 * The first engine profile is deliberately direct-only and is used to verify
 * the Android TUN + libbox lifecycle before a user VLESS profile is imported.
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
                saveStatus("Тестовый VPN-туннель запущен (без прокси)")
                updateNotification("Тестовый туннель активен")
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

        newSetupOptions().use { options ->
            options.basePath = filesDir.absolutePath
            options.workingPath = workingDirectory.absolutePath
            options.tempPath = cacheDir.absolutePath
            options.logMaxLines = 1000
            options.debug = BuildConfig.DEBUG
            options.appVersion = "1"
            options.appMarketingVersion = "1.0"
            setup(options)
        }

        val server = checkNotNull(newCommandServer(this, this))
        commandServer = server
        server.start()

        newOverrideOptions().use { options ->
            server.startOrReloadService(TEST_CONFIG, options)
        }
    }

    private fun stopEngine() {
        runCatching {
            tunDescriptor?.close()
            tunDescriptor = null
        }
        runCatching {
            commandServer?.closeService()
            commandServer?.goClose()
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

    override fun onBind(intent: Intent): IBinder? {
        return super.onBind(intent)
    }

    // PlatformInterface: Android TUN device creation.
    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        if (!protect(fd)) {
            error("Не удалось исключить сокет sing-box из VPN-туннеля")
        }
    }

    override fun openTun(options: TunOptionsRef?): Int = requireNotNull(options).use { tunOptions ->
        if (VpnService.prepare(this) != null) {
            error("Не выдано разрешение Android на VPN")
        }

        val builder = Builder()
            .setSession("Джимбочка VPN")
            .setMtu(tunOptions.getMTU())

        val ipv4 = tunOptions.getInet4Address()
        for (address in ipv4) {
            builder.addAddress(address.address, address.prefix)
        }

        val ipv6 = tunOptions.getInet6Address()
        for (address in ipv6) {
            builder.addAddress(address.address, address.prefix)
        }

        if (tunOptions.getAutoRoute()) {
            for (dnsServer in tunOptions.getDNSServerAddress()) {
                builder.addDnsServer(dnsServer)
            }
            builder.addRoute("0.0.0.0", 0)
            if (ipv6.isNotEmpty()) {
                builder.addRoute("::", 0)
            }
        }

        val descriptor = builder.establish()
            ?: error("Android не смог создать VPN-туннель")
        tunDescriptor?.close()
        tunDescriptor = descriptor
        descriptor.fd
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): ConnectionOwner = newConnectionOwner()

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) = Unit

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListenerRef?) = Unit

    override fun getInterfaces(): List<LibboxNetworkInterface> = emptyList()

    override fun underNetworkExtension(): Boolean = false

    override fun underAppStore(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun readWIFIState(): WIFIState? = null

    override fun clearDNSCache() = Unit

    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun sendNotification(notification: BoxNotification?) = Unit

    override fun cancelNotification(identifier: String, typeID: Int) = Unit

    override fun startNeighborMonitor(listener: NeighborUpdateListenerRef?) = Unit

    override fun closeNeighborMonitor(listener: NeighborUpdateListenerRef?) = Unit

    override fun registerMyInterface(name: String) = Unit

    override fun usePlatformShell(): Boolean = false

    override fun checkPlatformShell() {
        error("Shell access is not available in Jimbochka")
    }

    override fun openShellSession(
        user: PlatformUser?,
        command: String,
        environ: List<String>,
        term: String,
        rows: Int,
        cols: Int
    ): ShellSession {
        error("Shell access is not available in Jimbochka")
    }

    override fun lookupUser(username: String): PlatformUser {
        error("User lookup is not available in Jimbochka")
    }

    override fun lookupSFTPServer(): String = ""

    override fun readSystemSSHHostKey(): String = ""

    override fun tailscaleHostname(): String = "Jimbochka Android"

    override fun usePlatformBridge(): Boolean = false

    override fun createBridge(options: BridgeOptions?): BridgeSession {
        error("Platform bridge is not available in Jimbochka")
    }

    // CommandServerHandler callbacks.
    override fun serviceStop() {
        saveStatus("VPN отключён")
        stopSelf()
    }

    override fun serviceReload() {
        saveStatus("Перезапуск конфигурации пока не поддерживается")
    }

    override fun getSystemProxyStatus(): SystemProxyStatus = newSystemProxyStatus()

    override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

    override fun triggerNativeCrash() = Unit

    override fun writeDebugMessage(message: String) {
        Log.d(TAG, message)
    }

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

        private val TEST_CONFIG = """
            {
              "log": { "level": "info" },
              "dns": {
                "servers": [
                  { "type": "udp", "tag": "dns", "server": "1.1.1.1" }
                ],
                "final": "dns"
              },
              "inbounds": [
                {
                  "type": "tun",
                  "tag": "tun-in",
                  "interface_name": "tun0",
                  "address": ["172.19.0.1/30"],
                  "mtu": 1500,
                  "auto_route": true,
                  "strict_route": true
                }
              ],
              "outbounds": [
                { "type": "direct", "tag": "direct" }
              ],
              "route": {
                "final": "direct",
                "auto_detect_interface": true
              }
            }
        """.trimIndent()
    }
}
