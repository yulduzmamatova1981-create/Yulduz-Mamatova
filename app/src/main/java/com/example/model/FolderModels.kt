package com.example.model

import com.squareup.moshi.JsonClass
import java.net.URI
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
    val firebaseDbUrlError: String?
        get() = if (isHttpsRootUrl(firebaseDbUrl)) null else
            "Enter a valid HTTPS Firebase Realtime Database root URL."

    val deviceIdError: String?
        get() = if (DEVICE_ID_REGEX.matches(deviceId.trim())) null else
            "Device ID must be 3–64 letters, digits, underscores, or hyphens."

    val workerUrlError: String?
        get() {
            val value = workerUrl.trim().trimEnd('/')
            if (value.isBlank()) return "Enter the deployed HTTPS Worker URL."
            if (value.contains("your-subdomain", ignoreCase = true)) {
                return "Replace the placeholder with your deployed Worker URL."
            }
            val uri = parseUri(value) ?: return "Enter a valid HTTPS Worker URL."
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() ||
                uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null
            ) {
                return "Worker URL must use HTTPS and must not include credentials, query, or fragment."
            }
            val path = uri.path.orEmpty().trimEnd('/')
            if (path.isNotEmpty() && path != "/mcp") {
                return "Worker URL may include only the optional /mcp path."
            }
            return null
        }

    val isFirebaseConfigured: Boolean
        get() = firebaseDbUrlError == null && deviceIdError == null

    fun normalizedFirebaseUrl(): String {
        return firebaseDbUrl.trim().trimEnd('/')
    }

    fun buildMcpUrl(): String {
        val cleanWorker = workerUrl.trim().trimEnd('/')
        if (workerUrlError != null || deviceIdError != null || mcpToken.isBlank()) {
            return ""
        }
        val base = if (cleanWorker.endsWith("/mcp")) cleanWorker else "$cleanWorker/mcp"
        val utf8 = StandardCharsets.UTF_8.name()
        return "$base?deviceId=${URLEncoder.encode(deviceId, utf8)}&token=${URLEncoder.encode(mcpToken, utf8)}"
    }

    private fun isHttpsRootUrl(value: String): Boolean {
        val uri = parseUri(value.trim().trimEnd('/')) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo == null &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            uri.path.orEmpty().isEmpty()
    }

    private fun parseUri(value: String): URI? =
        runCatching { URI(value) }.getOrNull()

    companion object {
        private val DEVICE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{3,64}$")
    }
}

data class CommandLogEntry(
    val id: String,
    val action: String,
    val summary: String,
    val success: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)
