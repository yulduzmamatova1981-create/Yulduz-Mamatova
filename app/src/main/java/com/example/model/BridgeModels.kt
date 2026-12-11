package com.example.model

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class RemoteCommand(
    val id: String = "",
    val action: String = "",
    val packageName: String? = null,
    val query: String? = null,
    val text: String? = null,
    val direction: String? = null,
    val createdAt: Long? = null
)

@JsonClass(generateAdapter = true)
data class UiNodeInfo(
    val index: Int,
    val id: String? = null,
    val className: String,
    val text: String? = null,
    val contentDesc: String? = null,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val focused: Boolean = false,
    val checked: Boolean = false,
    val bounds: List<Int>,
    val center: List<Int>
)

@JsonClass(generateAdapter = true)
data class ScreenHierarchyPayload(
    val packageName: String,
    val nodeCount: Int,
    val nodes: List<UiNodeInfo>
)

@JsonClass(generateAdapter = true)
data class RemoteResponse(
    val commandId: String,
    val success: Boolean,
    val message: String? = null,
    val error: String? = null,
    val apps: List<FolderAppRecord>? = null,
    val screen: ScreenHierarchyPayload? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@JsonClass(generateAdapter = true)
data class DeviceStatusPayload(
    val online: Boolean,
    val accessibilityEnabled: Boolean,
    val folderAppCount: Int,
    val mcpToken: String,
    val updatedAt: Long = System.currentTimeMillis()
)
