package com.example.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Build
import com.example.model.BridgeConfig
import com.example.model.BridgeStatus
import com.example.model.CommandLogEntry
import com.example.model.FolderAppRecord
import com.example.model.InstalledAppItem
import com.example.widget.AiFolderWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

class FolderRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _folderPackages = MutableStateFlow(loadFolderPackages())
    val folderPackages: StateFlow<Set<String>> = _folderPackages.asStateFlow()

    private val _bridgeConfig = MutableStateFlow(loadOrInitBridgeConfig())
    val bridgeConfig: StateFlow<BridgeConfig> = _bridgeConfig.asStateFlow()

    private val _bridgeStatus = MutableStateFlow(BridgeStatus.DISCONNECTED)
    val bridgeStatus: StateFlow<BridgeStatus> = _bridgeStatus.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _commandLogs = MutableStateFlow<List<CommandLogEntry>>(emptyList())
    val commandLogs: StateFlow<List<CommandLogEntry>> = _commandLogs.asStateFlow()

    private val _bridgeActiveDesired = MutableStateFlow(
        prefs.getBoolean(KEY_BRIDGE_ENABLED, false)
    )
    val bridgeActiveDesired: StateFlow<Boolean> = _bridgeActiveDesired.asStateFlow()

    private fun loadFolderPackages(): Set<String> {
        return prefs.getStringSet(KEY_FOLDER_PACKAGES, emptySet())?.toSet() ?: emptySet()
    }

    private fun loadOrInitBridgeConfig(): BridgeConfig {
        var deviceId = prefs.getString(KEY_DEVICE_ID, "") ?: ""
        var mcpToken = prefs.getString(KEY_MCP_TOKEN, "") ?: ""
        val editor = prefs.edit()
        var dirty = false

        if (deviceId.isBlank()) {
            deviceId = "dev_" + generateSecureHex(6)
            editor.putString(KEY_DEVICE_ID, deviceId)
            dirty = true
        }
        if (mcpToken.isBlank()) {
            mcpToken = generateSecureHex(16)
            editor.putString(KEY_MCP_TOKEN, mcpToken)
            dirty = true
        }
        if (dirty) {
            editor.apply()
        }

        return BridgeConfig(
            firebaseDbUrl = prefs.getString(KEY_FIREBASE_URL, "") ?: "",
            firebaseAuthToken = prefs.getString(KEY_FIREBASE_AUTH_TOKEN, "") ?: "",
            workerUrl = prefs.getString(
                KEY_WORKER_URL,
                "https://ai-folder-mcp.your-subdomain.workers.dev"
            ) ?: "https://ai-folder-mcp.your-subdomain.workers.dev",
            deviceId = deviceId,
            mcpToken = mcpToken
        )
    }

    fun getFolderPackageNames(): Set<String> = _folderPackages.value

    fun isPackageInFolder(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return _folderPackages.value.contains(packageName)
    }

    fun getFolderApps(): List<FolderAppRecord> {
        val pm = appContext.packageManager
        return _folderPackages.value.mapNotNull { pkg ->
            val label = resolveAppLabel(pm, pkg) ?: return@mapNotNull null
            FolderAppRecord(packageName = pkg, label = label)
        }.sortedBy { it.label.lowercase() }
    }

    fun getInstalledLaunchableApps(): List<InstalledAppItem> {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        val currentFolder = _folderPackages.value
        val ownPackage = appContext.packageName

        return resolveInfos
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == ownPackage) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                InstalledAppItem(
                    packageName = pkg,
                    label = label,
                    isInFolder = currentFolder.contains(pkg)
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(compareByDescending<InstalledAppItem> { it.isInFolder }.thenBy { it.label.lowercase() })
    }

    fun loadAppIcon(packageName: String): Drawable? {
        return try {
            appContext.packageManager.getApplicationIcon(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun toggleAppInFolder(packageName: String) {
        val updated = _folderPackages.value.toMutableSet()
        if (updated.contains(packageName)) {
            updated.remove(packageName)
        } else {
            updated.add(packageName)
        }
        saveFolderPackages(updated)
    }

    fun removeAppFromFolder(packageName: String) {
        val updated = _folderPackages.value.toMutableSet()
        if (updated.remove(packageName)) {
            saveFolderPackages(updated)
        }
    }

    private fun saveFolderPackages(updated: Set<String>) {
        prefs.edit().putStringSet(KEY_FOLDER_PACKAGES, updated).apply()
        _folderPackages.value = updated
        AiFolderWidgetProvider.requestWidgetUpdate(appContext)
    }

    fun updateBridgeConfig(
        firebaseDbUrl: String,
        firebaseAuthToken: String,
        workerUrl: String,
        deviceId: String,
        mcpToken: String
    ) {
        val cleanDeviceId = deviceId.trim().ifBlank { _bridgeConfig.value.deviceId }
        val cleanToken = mcpToken.trim().ifBlank { _bridgeConfig.value.mcpToken }
        val updated = BridgeConfig(
            firebaseDbUrl = firebaseDbUrl.trim().trimEnd('/'),
            firebaseAuthToken = firebaseAuthToken.trim(),
            workerUrl = workerUrl.trim().trimEnd('/'),
            deviceId = cleanDeviceId,
            mcpToken = cleanToken
        )
        prefs.edit()
            .putString(KEY_FIREBASE_URL, updated.firebaseDbUrl)
            .putString(KEY_FIREBASE_AUTH_TOKEN, updated.firebaseAuthToken)
            .putString(KEY_WORKER_URL, updated.workerUrl)
            .putString(KEY_DEVICE_ID, updated.deviceId)
            .putString(KEY_MCP_TOKEN, updated.mcpToken)
            .apply()
        _bridgeConfig.value = updated
    }

    fun regenerateMcpToken(): BridgeConfig {
        val current = _bridgeConfig.value
        val newToken = generateSecureHex(16)
        updateBridgeConfig(
            firebaseDbUrl = current.firebaseDbUrl,
            firebaseAuthToken = current.firebaseAuthToken,
            workerUrl = current.workerUrl,
            deviceId = current.deviceId,
            mcpToken = newToken
        )
        return _bridgeConfig.value
    }

    fun setBridgeDesiredEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BRIDGE_ENABLED, enabled).apply()
        _bridgeActiveDesired.value = enabled
    }

    fun updateBridgeStatus(status: BridgeStatus, message: String? = null) {
        _bridgeStatus.value = status
        _statusMessage.value = message
    }

    fun appendCommandLog(entry: CommandLogEntry) {
        val current = _commandLogs.value
        _commandLogs.value = (listOf(entry) + current).take(30)
    }

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String? {
        return try {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "ai_folder_prefs"
        private const val KEY_FOLDER_PACKAGES = "folder_packages"
        private const val KEY_FIREBASE_URL = "firebase_db_url"
        private const val KEY_FIREBASE_AUTH_TOKEN = "firebase_auth_token"
        private const val KEY_WORKER_URL = "worker_url"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_MCP_TOKEN = "mcp_token"
        private const val KEY_BRIDGE_ENABLED = "bridge_enabled"

        @Volatile
        private var instance: FolderRepository? = null

        fun getInstance(context: Context): FolderRepository {
            return instance ?: synchronized(this) {
                instance ?: FolderRepository(context).also { instance = it }
            }
        }

        private fun generateSecureHex(byteCount: Int): String {
            val bytes = ByteArray(byteCount)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
