package com.example.model

import com.squareup.moshi.JsonClass
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@JsonClass(generateAdapter = true)
data class FolderAppRecord(
    val packageName: String,
    val label: String
)

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isInFolder: Boolean
)

enum class BridgeStatus(val label: String) {
    DISCONNECTED("Offline"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    ERROR("Attention Required")
}

data class BridgeConfig(
    val firebaseDbUrl: String = "",
    val firebaseAuthToken: String = "",
    val workerUrl: String = "https://ai-folder-mcp.your-subdomain.workers.dev",
    val deviceId: String = "",
    val mcpToken: String = ""
) {
    val isFirebaseConfigured: Boolean
        get() = firebaseDbUrl.trim().startsWith("https://") && deviceId.isNotBlank()

    fun normalizedFirebaseUrl(): String {
        return firebaseDbUrl.trim().trimEnd('/')
    }

    fun buildMcpUrl(): String {
        val cleanWorker = workerUrl.trim().trimEnd('/')
        if (cleanWorker.isBlank() || deviceId.isBlank() || mcpToken.isBlank()) {
            return ""
        }
        val base = if (cleanWorker.endsWith("/mcp")) cleanWorker else "$cleanWorker/mcp"
        val utf8 = StandardCharsets.UTF_8.name()
        return "$base?deviceId=${URLEncoder.encode(deviceId, utf8)}&token=${URLEncoder.encode(mcpToken, utf8)}"
    }
}

data class CommandLogEntry(
    val id: String,
    val action: String,
    val summary: String,
    val success: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)
