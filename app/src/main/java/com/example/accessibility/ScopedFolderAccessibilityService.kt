package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.data.FolderRepository
import com.example.model.ScreenHierarchyPayload
import com.example.model.UiNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed class AccessibilityActionResult {
    data class Success(val message: String) : AccessibilityActionResult()
    data class ScreenData(val payload: ScreenHierarchyPayload) : AccessibilityActionResult()
    data class Error(val error: String) : AccessibilityActionResult()
}

class ScopedFolderAccessibilityService : AccessibilityService() {

    private lateinit var repository: FolderRepository

    @Volatile
    private var lastObservedPackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        repository = FolderRepository.getInstance(applicationContext)
        activeInstance = this
        _isServiceConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            lastObservedPackage = pkg
        }
    }

    override fun onInterrupt() {
        // No ongoing speech/feedback streams to interrupt
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        _isServiceConnected.value = false
        if (activeInstance === this) {
            activeInstance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isServiceConnected.value = false
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    private fun resolveActiveWindowAndPackage(): Pair<AccessibilityNodeInfo?, String?> {
        val root = rootInActiveWindow
        if (root != null) {
            val pkg = root.packageName?.toString()
            if (!pkg.isNullOrBlank()) {
                return root to pkg
            }
        }
        val appWindow = windows
            ?.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null }
        val appRoot = appWindow?.root
        val fallbackPkg = appRoot?.packageName?.toString() ?: lastObservedPackage
        return appRoot to fallbackPkg
    }

    private fun ensureActiveAppInFolder(): Pair<AccessibilityNodeInfo, String>? {
        val (root, pkg) = resolveActiveWindowAndPackage()
        if (root == null || pkg.isNullOrBlank()) {
            return null
        }
        if (!repository.isPackageInFolder(pkg)) {
            return null
        }
        return root to pkg
    }

    private fun scopeErrorMessage(): String {
        val (_, pkg) = resolveActiveWindowAndPackage()
        return if (pkg.isNullOrBlank()) {
            "No active application window detected."
        } else {
            "App '$pkg' is not in AI folder. Access denied."
        }
    }

    fun dumpUiHierarchy(): AccessibilityActionResult {
        val scoped = ensureActiveAppInFolder()
            ?: return AccessibilityActionResult.Error(scopeErrorMessage())

        val (root, pkg) = scoped
        val collected = mutableListOf<UiNodeInfo>()
        traverseNode(root, collected, depth = 0)

        return AccessibilityActionResult.ScreenData(
            ScreenHierarchyPayload(
                packageName = pkg,
                nodeCount = collected.size,
                nodes = collected
            )
        )
    }

    suspend fun tap(query: String): AccessibilityActionResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return AccessibilityActionResult.Error("Tap query cannot be empty.")
        }

        val scoped = ensureActiveAppInFolder()
            ?: return AccessibilityActionResult.Error(scopeErrorMessage())
        val (root, pkg) = scoped

        // Check if query represents coordinates (e.g. "540,1200" or "540 1200")
        val coordMatch = COORD_REGEX.matchEntire(cleanQuery)
        if (coordMatch != null) {
            val x = coordMatch.groupValues[1].toFloatOrNull()
            val y = coordMatch.groupValues[2].toFloatOrNull()
            if (x == null || y == null || x < 0f || y < 0f) {
                return AccessibilityActionResult.Error("Invalid coordinates '$cleanQuery'.")
            }
            if (!isPointInsideActiveAppWindow(x, y, pkg)) {
                return AccessibilityActionResult.Error(
                    "Tap coordinates are outside the active AI Folder app window."
                )
            }
            val tapped = dispatchTapGesture(x, y, pkg)
            return if (tapped) {
                AccessibilityActionResult.Success("Tapped coordinates ($x, $y) in $pkg.")
            } else {
                AccessibilityActionResult.Error("Failed to dispatch tap gesture at ($x, $y).")
            }
        }

        val targetNode = findMatchingNode(root, cleanQuery)
            ?: return AccessibilityActionResult.Error(
                "No element matching '$cleanQuery' found on screen in $pkg."
            )

        // Walk up ancestors to find a clickable node
        var clickableNode: AccessibilityNodeInfo? = targetNode
        var hops = 0
        while (clickableNode != null && !clickableNode.isClickable && hops < 4) {
            clickableNode = clickableNode.parent
            hops++
        }

        if (clickableNode != null && clickableNode.isClickable) {
            val clicked = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (clicked) {
                return AccessibilityActionResult.Success("Tapped '$cleanQuery' in $pkg.")
            }
        }

        // Fallback: tap center bounds via Accessibility gesture
        val rect = Rect()
        targetNode.getBoundsInScreen(rect)
        if (rect.width() <= 0 || rect.height() <= 0) {
            return AccessibilityActionResult.Error("Element '$cleanQuery' has zero screen bounds.")
        }

        val cx = rect.centerX().toFloat()
        val cy = rect.centerY().toFloat()
        val tapped = dispatchTapGesture(cx, cy, pkg)
        return if (tapped) {
            AccessibilityActionResult.Success("Tapped '$cleanQuery' at (${cx.toInt()}, ${cy.toInt()}) in $pkg.")
        } else {
            AccessibilityActionResult.Error("Could not tap element '$cleanQuery'.")
        }
    }

    fun typeText(text: String): AccessibilityActionResult {
        val scoped = ensureActiveAppInFolder()
            ?: return AccessibilityActionResult.Error(scopeErrorMessage())
        val (root, pkg) = scoped

        val focusedInput = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val editableTarget = when {
            focusedInput != null && focusedInput.isEditable -> focusedInput
            else -> findFirstEditableNode(root)
        } ?: return AccessibilityActionResult.Error(
            "No editable input field found on screen in $pkg."
        )

        if (!editableTarget.isFocused) {
            editableTarget.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            editableTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = editableTarget.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (setOk) {
            AccessibilityActionResult.Success("Typed ${text.length} characters in $pkg.")
        } else {
            AccessibilityActionResult.Error("Failed to enter text into input field in $pkg.")
        }
    }

    suspend fun scroll(direction: String): AccessibilityActionResult {
        val dir = direction.trim().lowercase()
        if (dir != "up" && dir != "down") {
            return AccessibilityActionResult.Error("Direction must be 'up' or 'down', got '$direction'.")
        }

        val scoped = ensureActiveAppInFolder()
            ?: return AccessibilityActionResult.Error(scopeErrorMessage())
        val (root, pkg) = scoped

        val scrollableNode = findFirstScrollableNode(root)
        if (scrollableNode != null) {
            val action = if (dir == "down") {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (scrollableNode.performAction(action)) {
                return AccessibilityActionResult.Success("Scrolled $dir in $pkg.")
            }
        }

        // Fallback to swipe gesture
        val bounds = activeAppWindowBounds(pkg)
            ?: return AccessibilityActionResult.Error("Active AI Folder app window changed before scroll.")
        val centerX = (bounds.left + bounds.right) * 0.5f
        val startY = if (dir == "down") {
            bounds.top + bounds.height() * 0.72f
        } else {
            bounds.top + bounds.height() * 0.28f
        }
        val endY = if (dir == "down") {
            bounds.top + bounds.height() * 0.28f
        } else {
            bounds.top + bounds.height() * 0.72f
        }

        val swiped = dispatchSwipeGesture(centerX, startY, centerX, endY, pkg)
        return if (swiped) {
            AccessibilityActionResult.Success("Scrolled $dir via gesture in $pkg.")
        } else {
            AccessibilityActionResult.Error("Failed to scroll $dir in $pkg.")
        }
    }

    fun goBack(): AccessibilityActionResult {
        val scoped = ensureActiveAppInFolder()
            ?: return AccessibilityActionResult.Error(scopeErrorMessage())
        val (_, pkg) = scoped
        val ok = performGlobalAction(GLOBAL_ACTION_BACK)
        return if (ok) {
            AccessibilityActionResult.Success("Performed Back in $pkg.")
        } else {
            AccessibilityActionResult.Error("Global back action failed in $pkg.")
        }
    }

    private fun traverseNode(
        node: AccessibilityNodeInfo,
        output: MutableList<UiNodeInfo>,
        depth: Int
    ) {
        if (output.size >= MAX_HIERARCHY_NODES || depth > MAX_TRAVERSAL_DEPTH) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val isVisible = node.isVisibleToUser && rect.width() > 0 && rect.height() > 0

        val text = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val desc = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val resId = node.viewIdResourceName?.trim()?.takeIf { it.isNotEmpty() }

        val isMeaningful = isVisible && (
            text != null ||
                desc != null ||
                resId != null ||
                node.isClickable ||
                node.isEditable ||
                node.isScrollable
            )

        if (isMeaningful) {
            val shortClass = node.className?.toString()?.substringAfterLast('.') ?: "View"
            output.add(
                UiNodeInfo(
                    index = output.size,
                    id = resId,
                    className = shortClass,
                    text = text?.take(200),
                    contentDesc = desc?.take(200),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    focused = node.isFocused,
                    checked = node.isChecked,
                    bounds = listOf(rect.left, rect.top, rect.right, rect.bottom),
                    center = listOf(rect.centerX(), rect.centerY())
                )
            )
        }

        for (i in 0 until node.childCount) {
            if (output.size >= MAX_HIERARCHY_NODES) break
            val child = node.getChild(i) ?: continue
            traverseNode(child, output, depth + 1)
        }
    }

    private fun findMatchingNode(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        collectVisibleNodes(root, allNodes, 0)

        val lowerQuery = query.lowercase()

        // 1. Exact match on full resourceId, short resourceId, text, or contentDesc
        allNodes.firstOrNull { node ->
            val fullId = node.viewIdResourceName?.lowercase()
            val shortId = fullId?.substringAfterLast(":id/")
            val text = node.text?.toString()?.trim()?.lowercase()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase()
            fullId == lowerQuery || shortId == lowerQuery || text == lowerQuery || desc == lowerQuery
        }?.let { return it }

        // 2. Substring match on text, contentDesc, or resourceId
        return allNodes.firstOrNull { node ->
            val fullId = node.viewIdResourceName?.lowercase() ?: ""
            val text = node.text?.toString()?.lowercase() ?: ""
            val desc = node.contentDescription?.toString()?.lowercase() ?: ""
            text.contains(lowerQuery) || desc.contains(lowerQuery) || fullId.contains(lowerQuery)
        }
    }

    private fun collectVisibleNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int
    ) {
        if (depth > MAX_TRAVERSAL_DEPTH || out.size > 400) return
        if (node.isVisibleToUser) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectVisibleNodes(child, out, depth + 1)
        }
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > MAX_TRAVERSAL_DEPTH) return null
        if (node.isVisibleToUser && node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findFirstEditableNode(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun findFirstScrollableNode(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > MAX_TRAVERSAL_DEPTH) return null
        if (node.isVisibleToUser && node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findFirstScrollableNode(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun activeAppWindowBounds(expectedPackage: String): Rect? {
        val (root, activePackage) = resolveActiveWindowAndPackage()
        if (root == null || activePackage != expectedPackage ||
            !repository.isPackageInFolder(expectedPackage)
        ) {
            return null
        }
        return Rect().also(root::getBoundsInScreen).takeIf { it.width() > 0 && it.height() > 0 }
    }

    private fun isPointInsideActiveAppWindow(x: Float, y: Float, expectedPackage: String): Boolean {
        val bounds = activeAppWindowBounds(expectedPackage) ?: return false
        return bounds.contains(x.toInt(), y.toInt())
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float, expectedPackage: String): Boolean {
        if (!isPointInsideActiveAppWindow(x, y, expectedPackage)) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGesture(gesture)
    }

    private suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        expectedPackage: String
    ): Boolean {
        if (!isPointInsideActiveAppWindow(startX, startY, expectedPackage) ||
            !isPointInsideActiveAppWindow(endX, endY, expectedPackage)
        ) {
            return false
        }
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGesture(gesture)
    }

    private suspend fun awaitGesture(gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { continuation ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                },
                null
            )
            if (!dispatched && continuation.isActive) {
                continuation.resume(false)
            }
        }
    }

    companion object {
        private const val MAX_HIERARCHY_NODES = 150
        private const val MAX_TRAVERSAL_DEPTH = 30
        private val COORD_REGEX = Regex("""^\s*(\d+(?:\.\d+)?)\s*[,xX ]\s*(\d+(?:\.\d+)?)\s*$""")

        @Volatile
        var activeInstance: ScopedFolderAccessibilityService? = null
            private set

        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        fun isAccessibilityEnabledInSettings(context: Context): Boolean {
            val expectedComponent = ComponentName(context, ScopedFolderAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val componentName = ComponentName.unflattenFromString(splitter.next())
                if (componentName == expectedComponent) {
                    return true
                }
            }
            return false
        }
    }
}
