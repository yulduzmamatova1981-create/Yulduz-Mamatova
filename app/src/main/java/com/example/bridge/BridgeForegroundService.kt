package com.example.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.accessibility.AccessibilityActionResult
import com.example.accessibility.ScopedFolderAccessibilityService
import com.example.data.FolderRepository
import com.example.model.BridgeConfig
import com.example.model.BridgeStatus
import com.example.model.CommandLogEntry
import com.example.model.DeviceStatusPayload
import com.example.model.RemoteCommand
import com.example.model.RemoteResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class BridgeForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = FirebaseBridgeClient()
    private lateinit var repository: FolderRepository
    private var streamJob: Job? = null
    private val processedCommandIds = Collections.synchronizedSet(linkedSetOf<String>())
    private val pendingResponses = ConcurrentHashMap<String, RemoteResponse>()
    private val responseRetryJobs = ConcurrentHashMap<String, Job>()

    override fun onCreate() {
        super.onCreate()
        repository = FolderRepository.getInstance(applicationContext)
        createNotificationChannel()

        // Keep Firebase RTDB /apps synced whenever folder packages change
        serviceScope.launch {
            repository.folderPackages.collectLatest {
                val cfg = repository.bridgeConfig.value
                if (cfg.isFirebaseConfigured) {
                    runCatching {
                        client.syncFolderApps(cfg, repository.getFolderApps())
                        publishStatus(cfg, online = repository.bridgeStatus.value == BridgeStatus.CONNECTED)
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                repository.setBridgeDesiredEnabled(false)
                stopBridge()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SYNC_APPS -> {
                serviceScope.launch {
                    val cfg = repository.bridgeConfig.value
                    if (cfg.isFirebaseConfigured) {
                        runCatching {
                            client.syncFolderApps(cfg, repository.getFolderApps())
                            publishStatus(cfg, online = repository.bridgeStatus.value == BridgeStatus.CONNECTED)
                        }
                    }
                }
            }
            else -> {
                startForegroundWithNotification("Connecting to Firebase RTDB...")
                repository.setBridgeDesiredEnabled(true)
                startStreamLoop()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopBridge()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startStreamLoop() {
        streamJob?.cancel()
        streamJob = serviceScope.launch {
            var backoffMs = 2_000L
            while (isActive) {
                val config = repository.bridgeConfig.value
                if (!config.isFirebaseConfigured) {
                    repository.updateBridgeStatus(
                        BridgeStatus.ERROR,
                        "Set your Firebase Realtime Database URL in Setup."
                    )
                    updateNotification("Setup required: Add Firebase RTDB URL")
                    delay(4_000L)
                    continue
                }

                repository.updateBridgeStatus(BridgeStatus.CONNECTING, "Connecting to Firebase...")
                updateNotification("Connecting to Firebase RTDB...")

                try {
                    client.streamCommands(
                        config = config,
                        onConnected = {
                            backoffMs = 2_000L
                            repository.updateBridgeStatus(
                                BridgeStatus.CONNECTED,
                                "Listening on /devices/${config.deviceId}/commands"
                            )
                            updateNotification("Connected • Device ${config.deviceId}")
                            serviceScope.launch {
                                runCatching {
                                    client.syncFolderApps(config, repository.getFolderApps())
                                    publishStatus(config, online = true)
                                }
                            }
                        },
                        onAuthOrRuleError = { reason ->
                            repository.updateBridgeStatus(BridgeStatus.ERROR, reason)
                            updateNotification("Auth/rule error — check Firebase setup")
                        },
                        onCommand = { command ->
                            handleIncomingCommand(config, command)
                        }
                    )
                } catch (t: Throwable) {
                    if (!isActive) break
                    repository.updateBridgeStatus(
                        BridgeStatus.ERROR,
                        t.message ?: "Stream disconnected, retrying..."
                    )
                    updateNotification("Reconnecting in ${backoffMs / 1000}s...")
                }

                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(20_000L)
            }
        }
    }

    private suspend fun handleIncomingCommand(config: BridgeConfig, command: RemoteCommand) {
        if (command.id.isBlank()) {
            return
        }
        pendingResponses[command.id]?.let { pending ->
            scheduleResponseRetry(config, command, pending)
            return
        }
        if (!processedCommandIds.add(command.id)) {
            return
        }
        synchronized(processedCommandIds) {
            if (processedCommandIds.size > 200) {
                val iterator = processedCommandIds.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
        }

        val response = runCatching { executeCommand(command) }.getOrElse { error ->
            RemoteResponse(
                commandId = command.id,
                success = false,
                error = error.message ?: "Command execution failed."
            )
        }
        pendingResponses[command.id] = response
        val persisted = runCatching { client.completeCommand(config, response) }.getOrDefault(false)
        if (persisted) {
            pendingResponses.remove(command.id, response)
            appendCommandLog(command, response)
        } else {
            updateNotification("Command response pending; retrying delivery…")
            scheduleResponseRetry(config, command, response)
        }
    }

    private fun scheduleResponseRetry(
        config: BridgeConfig,
        command: RemoteCommand,
        response: RemoteResponse
    ) {
        val commandId = response.commandId
        if (pendingResponses[commandId] != response) return
        val retryJob = serviceScope.launch(start = CoroutineStart.LAZY) {
            var backoffMs = 1_000L
            try {
                while (isActive && pendingResponses[commandId] == response) {
                    delay(backoffMs)
                    val persisted = runCatching {
                        client.completeCommand(config, response)
                    }.getOrDefault(false)
                    if (persisted) {
                        pendingResponses.remove(commandId, response)
                        appendCommandLog(command, response)
                        break
                    }
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                }
            } finally {
                responseRetryJobs.remove(commandId)
            }
        }
        if (responseRetryJobs.putIfAbsent(commandId, retryJob) == null) {
            retryJob.start()
        } else {
            retryJob.cancel()
        }
    }

    private fun appendCommandLog(command: RemoteCommand, response: RemoteResponse) {
        val summary = response.message ?: response.error ?: if (response.success) "OK" else "Failed"
        repository.appendCommandLog(
            CommandLogEntry(
                id = response.commandId,
                action = command.action,
                summary = summary,
                success = response.success
            )
        )
    }

    private suspend fun executeCommand(command: RemoteCommand): RemoteResponse {
        val action = command.action.trim().lowercase()
        return when (action) {
            "list_folder_apps" -> {
                val apps = repository.getFolderApps()
                RemoteResponse(
                    commandId = command.id,
                    success = true,
                    message = "Found ${apps.size} app(s) in AI Folder.",
                    apps = apps
                )
            }
            "open_app" -> {
                val pkg = command.packageName?.trim().orEmpty()
                if (pkg.isBlank()) {
                    RemoteResponse(command.id, success = false, error = "Missing packageName.")
                } else if (!repository.isPackageInFolder(pkg)) {
                    RemoteResponse(
                        command.id,
                        success = false,
                        error = "App '$pkg' is not in AI folder."
                    )
                } else {
                    val launchIntent = packageManager.getLaunchIntentForPackage(pkg)?.apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        )
                    }
                    if (launchIntent == null) {
                        RemoteResponse(
                            command.id,
                            success = false,
                            error = "App '$pkg' has no launchable activity."
                        )
                    } else {
                        withContext(Dispatchers.Main) {
                            startActivity(launchIntent)
                        }
                        RemoteResponse(
                            command.id,
                            success = true,
                            message = "Launched $pkg."
                        )
                    }
                }
            }
            "get_screen_ui", "tap", "type_text", "scroll", "go_back" -> {
                val accessibility = ScopedFolderAccessibilityService.activeInstance
                if (accessibility == null) {
                    RemoteResponse(
                        commandId = command.id,
                        success = false,
                        error = "Accessibility Service is disabled. Enable AI Folder in Android Accessibility Settings."
                    )
                } else {
                    val outcome = withContext(Dispatchers.Main) {
                        when (action) {
                            "get_screen_ui" -> accessibility.dumpUiHierarchy()
                            "tap" -> accessibility.tap(command.query.orEmpty())
                            "type_text" -> accessibility.typeText(command.text.orEmpty())
                            "scroll" -> accessibility.scroll(command.direction.orEmpty())
                            "go_back" -> accessibility.goBack()
                            else -> AccessibilityActionResult.Error("Unknown action '$action'")
                        }
                    }
                    when (outcome) {
                        is AccessibilityActionResult.Success -> RemoteResponse(
                            commandId = command.id,
                            success = true,
                            message = outcome.message
                        )
                        is AccessibilityActionResult.ScreenData -> RemoteResponse(
                            commandId = command.id,
                            success = true,
                            message = "Captured ${outcome.payload.nodeCount} UI nodes from ${outcome.payload.packageName}.",
                            screen = outcome.payload
                        )
                        is AccessibilityActionResult.Error -> RemoteResponse(
                            commandId = command.id,
                            success = false,
                            error = outcome.error
                        )
                    }
                }
            }
            else -> RemoteResponse(
                commandId = command.id,
                success = false,
                error = "Unsupported command action '${command.action}'."
            )
        }
    }

    private fun publishStatus(config: BridgeConfig, online: Boolean) {
        val accessibilityOn = ScopedFolderAccessibilityService.activeInstance != null ||
            ScopedFolderAccessibilityService.isAccessibilityEnabledInSettings(applicationContext)
        client.syncDeviceStatus(
            config,
            DeviceStatusPayload(
                online = online,
                accessibilityEnabled = accessibilityOn,
                folderAppCount = repository.getFolderPackageNames().size,
                mcpToken = config.mcpToken
            )
        )
    }

    private fun stopBridge() {
        streamJob?.cancel()
        streamJob = null
        val config = repository.bridgeConfig.value
        if (config.isFirebaseConfigured) {
            serviceScope.launch {
                runCatching { publishStatus(config, online = false) }
            }
        }
        repository.updateBridgeStatus(BridgeStatus.DISCONNECTED, "Bridge stopped.")
    }

    private fun startForegroundWithNotification(contentText: String) {
        val notification = buildNotification(contentText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BridgeForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AI Folder MCP Bridge")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "ai_folder_bridge_channel"
        private const val NOTIFICATION_ID = 4042
        const val ACTION_START = "com.example.bridge.ACTION_START"
        const val ACTION_STOP = "com.example.bridge.ACTION_STOP"
        const val ACTION_SYNC_APPS = "com.example.bridge.ACTION_SYNC_APPS"

        fun start(context: Context) {
            val intent = Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun syncApps(context: Context) {
            val intent = Intent(context, BridgeForegroundService::class.java).apply {
                action = ACTION_SYNC_APPS
            }
            context.startService(intent)
        }
    }
}
