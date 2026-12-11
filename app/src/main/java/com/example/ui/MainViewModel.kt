package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.accessibility.ScopedFolderAccessibilityService
import com.example.bridge.BridgeForegroundService
import com.example.data.FolderRepository
import com.example.model.BridgeConfig
import com.example.model.BridgeStatus
import com.example.model.CommandLogEntry
import com.example.model.FolderAppRecord
import com.example.model.InstalledAppItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FolderAppUiItem(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?
)

data class InstalledAppUiItem(
    val packageName: String,
    val label: String,
    val isInFolder: Boolean,
    val icon: ImageBitmap?
)

data class MainUiState(
    val folderApps: List<FolderAppUiItem> = emptyList(),
    val installedApps: List<InstalledAppUiItem> = emptyList(),
    val searchQuery: String = "",
    val bridgeConfig: BridgeConfig = BridgeConfig(),
    val bridgeStatus: BridgeStatus = BridgeStatus.DISCONNECTED,
    val statusMessage: String? = null,
    val bridgeDesiredEnabled: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val commandLogs: List<CommandLogEntry> = emptyList(),
    val isLoadingApps: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = FolderRepository.getInstance(application)
    private val iconCache = mutableMapOf<String, ImageBitmap?>()

    private val _installedAppsRaw = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    private val _searchQuery = MutableStateFlow("")
    private val _accessibilityEnabled = MutableStateFlow(checkAccessibilityEnabled())
    private val _isLoadingApps = MutableStateFlow(false)

    private val baseStateFlow = combine(
        repository.folderPackages,
        repository.bridgeConfig,
        repository.bridgeStatus,
        repository.statusMessage,
        repository.bridgeActiveDesired
    ) { _, config, status, statusMsg, desired ->
        BaseBridgeSnapshot(config, status, statusMsg, desired)
    }

    private val extrasFlow = combine(
        _installedAppsRaw,
        _searchQuery,
        _accessibilityEnabled,
        repository.commandLogs,
        _isLoadingApps
    ) { installed, query, a11y, logs, loading ->
        UiExtrasSnapshot(installed, query, a11y, logs, loading)
    }

    val uiState: StateFlow<MainUiState> = combine(
        baseStateFlow,
        extrasFlow
    ) { base, extras ->
        val folderRecords: List<FolderAppRecord> = repository.getFolderApps()
        val folderUiItems = folderRecords.map { record ->
            FolderAppUiItem(
                packageName = record.packageName,
                label = record.label,
                icon = getCachedIcon(record.packageName)
            )
        }
        val query = extras.searchQuery.trim().lowercase()
        val folderPkgSet = folderRecords.map { it.packageName }.toSet()
        val filteredInstalled = extras.installedApps
            .map { item ->
                item.copy(isInFolder = folderPkgSet.contains(item.packageName))
            }
            .filter { item ->
                query.isBlank() ||
                    item.label.lowercase().contains(query) ||
                    item.packageName.lowercase().contains(query)
            }
            .map { item ->
                InstalledAppUiItem(
                    packageName = item.packageName,
                    label = item.label,
                    isInFolder = item.isInFolder,
                    icon = getCachedIcon(item.packageName)
                )
            }

        MainUiState(
            folderApps = folderUiItems,
            installedApps = filteredInstalled,
            searchQuery = extras.searchQuery,
            bridgeConfig = base.config,
            bridgeStatus = base.status,
            statusMessage = base.statusMessage,
            bridgeDesiredEnabled = base.desiredEnabled,
            accessibilityEnabled = extras.accessibilityEnabled,
            commandLogs = extras.commandLogs,
            isLoadingApps = extras.isLoadingApps
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(
            bridgeConfig = repository.bridgeConfig.value,
            accessibilityEnabled = _accessibilityEnabled.value
        )
    )

    init {
        refreshInstalledApps()
    }

    fun refreshAccessibilityStatus() {
        _accessibilityEnabled.value = checkAccessibilityEnabled()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            _isLoadingApps.value = true
            val items = repository.getInstalledLaunchableApps()
            items.forEach { getCachedIcon(it.packageName) }
            _installedAppsRaw.value = items
            _isLoadingApps.value = false
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleAppInFolder(packageName: String) {
        repository.toggleAppInFolder(packageName)
        if (repository.bridgeActiveDesired.value) {
            BridgeForegroundService.syncApps(getApplication())
        }
    }

    fun removeAppFromFolder(packageName: String) {
        repository.removeAppFromFolder(packageName)
        if (repository.bridgeActiveDesired.value) {
            BridgeForegroundService.syncApps(getApplication())
        }
    }

    fun toggleBridge(enable: Boolean) {
        val context = getApplication<Application>()
        if (enable) {
            BridgeForegroundService.start(context)
        } else {
            BridgeForegroundService.stop(context)
        }
    }

    fun saveBridgeConfig(
        firebaseDbUrl: String,
        firebaseAuthToken: String,
        workerUrl: String,
        deviceId: String,
        mcpToken: String
    ) {
        repository.updateBridgeConfig(
            firebaseDbUrl = firebaseDbUrl,
            firebaseAuthToken = firebaseAuthToken,
            workerUrl = workerUrl,
            deviceId = deviceId,
            mcpToken = mcpToken
        )
        if (repository.bridgeActiveDesired.value) {
            BridgeForegroundService.start(getApplication())
        }
    }

    fun regenerateMcpToken(): String {
        val updated = repository.regenerateMcpToken()
        if (repository.bridgeActiveDesired.value) {
            BridgeForegroundService.start(getApplication())
        }
        return updated.mcpToken
    }

    private fun checkAccessibilityEnabled(): Boolean {
        return ScopedFolderAccessibilityService.activeInstance != null ||
            ScopedFolderAccessibilityService.isAccessibilityEnabledInSettings(getApplication())
    }

    private fun getCachedIcon(packageName: String): ImageBitmap? {
        synchronized(iconCache) {
            if (iconCache.containsKey(packageName)) {
                return iconCache[packageName]
            }
        }
        val drawable = repository.loadAppIcon(packageName)
        val bitmap = drawable?.let { drawableToBitmap(it, 96).asImageBitmap() }
        synchronized(iconCache) {
            iconCache[packageName] = bitmap
        }
        return bitmap
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    private data class BaseBridgeSnapshot(
        val config: BridgeConfig,
        val status: BridgeStatus,
        val statusMessage: String?,
        val desiredEnabled: Boolean
    )

    private data class UiExtrasSnapshot(
        val installedApps: List<InstalledAppItem>,
        val searchQuery: String,
        val accessibilityEnabled: Boolean,
        val commandLogs: List<CommandLogEntry>,
        val isLoadingApps: Boolean
    )
}
