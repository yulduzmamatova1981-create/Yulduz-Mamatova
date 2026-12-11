package com.example.bridge

import android.net.Uri
import com.example.model.BridgeConfig
import com.example.model.DeviceStatusPayload
import com.example.model.FolderAppRecord
import com.example.model.RemoteCommand
import com.example.model.RemoteResponse
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class FirebaseBridgeClient {

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val commandAdapter = moshi.adapter(RemoteCommand::class.java)
    private val responseAdapter = moshi.adapter(RemoteResponse::class.java)
    private val statusAdapter = moshi.adapter(DeviceStatusPayload::class.java)
    private val appListAdapter = moshi.adapter<List<FolderAppRecord>>(
        Types.newParameterizedType(List::class.java, FolderAppRecord::class.java)
    )

    private val restClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val streamClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun buildDbEndpoint(config: BridgeConfig, path: String): String {
        val base = config.normalizedFirebaseUrl()
        val cleanPath = path.trimStart('/')
        val url = "$base/devices/${Uri.encode(config.deviceId)}/$cleanPath.json"
        return if (config.firebaseAuthToken.isNotBlank()) {
            "$url?auth=${Uri.encode(config.firebaseAuthToken)}"
        } else {
            url
        }
    }

    suspend fun streamCommands(
        config: BridgeConfig,
        onConnected: () -> Unit,
        onAuthOrRuleError: (String) -> Unit,
        onCommand: suspend (RemoteCommand) -> Unit
    ) {
        val url = buildDbEndpoint(config, "commands")
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .get()
            .build()

        streamClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = response.body?.string()?.take(200) ?: ""
                throw IllegalStateException("Firebase HTTP ${response.code}: $errBody")
            }

            val body = response.body ?: throw IllegalStateException("Empty SSE stream body")
            onConnected()

            BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                var eventType = "message"
                val dataBuffer = StringBuilder()

                while (currentCoroutineContext().isActive) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event:") -> {
                            eventType = line.removePrefix("event:").trim()
                        }
                        line.startsWith("data:") -> {
                            dataBuffer.append(line.removePrefix("data:").trim())
                        }
                        line.isEmpty() -> {
                            if (dataBuffer.isNotEmpty()) {
                                val rawData = dataBuffer.toString()
                                dataBuffer.clear()
                                handleSseEvent(
                                    eventType = eventType,
                                    rawData = rawData,
                                    onAuthOrRuleError = onAuthOrRuleError,
                                    onCommand = onCommand
                                )
                            }
                            eventType = "message"
                        }
                    }
                }
            }
        }
    }

    private suspend fun handleSseEvent(
        eventType: String,
        rawData: String,
        onAuthOrRuleError: (String) -> Unit,
        onCommand: suspend (RemoteCommand) -> Unit
    ) {
        when (eventType) {
            "keep-alive" -> return
            "cancel", "auth_revoked" -> {
                onAuthOrRuleError("Firebase stream rejected ($eventType): $rawData")
                return
            }
            "put", "patch" -> {
                if (rawData == "null") return
                val envelope = JSONObject(rawData)
                val path = envelope.optString("path", "/")
                val dataNode = envelope.opt("data")
                if (dataNode == null || dataNode == JSONObject.NULL) return

                if (path == "/" && dataNode is JSONObject) {
                    val commands = mutableListOf<RemoteCommand>()
                    val keys = dataNode.keys()
                    while (keys.hasNext()) {
                        val commandId = keys.next()
                        val itemObj = dataNode.optJSONObject(commandId) ?: continue
                        parseCommand(commandId, itemObj)?.let { commands.add(it) }
                    }
                    commands.sortedBy { it.createdAt ?: 0L }.forEach { cmd ->
                        onCommand(cmd)
                    }
                } else if (path.startsWith("/") && dataNode is JSONObject) {
                    val commandId = path.removePrefix("/").substringBefore("/")
                    if (commandId.isNotBlank()) {
                        parseCommand(commandId, dataNode)?.let { cmd ->
                            onCommand(cmd)
                        }
                    }
                }
            }
        }
    }

    private fun parseCommand(commandId: String, jsonObj: JSONObject): RemoteCommand? {
        if (!FIREBASE_KEY_REGEX.matches(commandId)) return null
        val parsed = commandAdapter.fromJson(jsonObj.toString()) ?: return null
        return parsed.copy(id = commandId)
    }

    fun completeCommand(config: BridgeConfig, response: RemoteResponse): Boolean {
        if (!FIREBASE_KEY_REGEX.matches(response.commandId)) return false
        val deviceUrl = "${config.normalizedFirebaseUrl()}/devices/${Uri.encode(config.deviceId)}.json"
        val url = if (config.firebaseAuthToken.isNotBlank()) {
            "$deviceUrl?auth=${Uri.encode(config.firebaseAuthToken)}"
        } else {
            deviceUrl
        }
        val updates = JSONObject()
            .put("responses/${response.commandId}", JSONObject(responseAdapter.toJson(response)))
            .put("commands/${response.commandId}", JSONObject.NULL)
        val req = Request.Builder()
            .url(url)
            .patch(updates.toString().toRequestBody(jsonMediaType))
            .build()
        restClient.newCall(req).execute().use { res ->
            return res.isSuccessful
        }
    }

    fun syncFolderApps(config: BridgeConfig, apps: List<FolderAppRecord>): Boolean {
        if (!config.isFirebaseConfigured) return false
        val url = buildDbEndpoint(config, "apps")
        val json = appListAdapter.toJson(apps)
        val req = Request.Builder()
            .url(url)
            .put(json.toRequestBody(jsonMediaType))
            .build()
        return restClient.newCall(req).execute().use { it.isSuccessful }
    }

    fun syncDeviceStatus(config: BridgeConfig, status: DeviceStatusPayload): Boolean {
        if (!config.isFirebaseConfigured) return false
        val url = buildDbEndpoint(config, "status")
        val json = statusAdapter.toJson(status)
        val req = Request.Builder()
            .url(url)
            .put(json.toRequestBody(jsonMediaType))
            .build()
        return restClient.newCall(req).execute().use { it.isSuccessful }
    }

    companion object {
        private val FIREBASE_KEY_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")
    }
}
