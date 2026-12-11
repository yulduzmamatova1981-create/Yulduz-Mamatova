package com.example

import com.example.model.BridgeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun `bridge config normalizes urls and builds mcp endpoint`() {
        val config = BridgeConfig(
            firebaseDbUrl = "https://demo-rtdb.firebaseio.com/",
            workerUrl = "https://ai-folder-mcp.demo.workers.dev/",
            deviceId = "dev_123",
            mcpToken = "tok_abc"
        )
        assertTrue(config.isFirebaseConfigured)
        assertEquals("https://demo-rtdb.firebaseio.com", config.normalizedFirebaseUrl())
        assertEquals(
            "https://ai-folder-mcp.demo.workers.dev/mcp?deviceId=dev_123&token=tok_abc",
            config.buildMcpUrl()
        )
    }

    @Test
    fun `bridge config rejects non-https firebase url`() {
        val insecure = BridgeConfig(
            firebaseDbUrl = "http://demo-rtdb.firebaseio.com",
            deviceId = "dev_123"
        )
        assertFalse(insecure.isFirebaseConfigured)
    }

    @Test
    fun `bridge config rejects malformed firebase roots and invalid device IDs`() {
        val pathUrl = BridgeConfig(
            firebaseDbUrl = "https://demo-rtdb.firebaseio.com/nested",
            deviceId = "dev_123"
        )
        val queryUrl = BridgeConfig(
            firebaseDbUrl = "https://demo-rtdb.firebaseio.com?mode=test",
            deviceId = "dev_123"
        )
        val invalidDevice = BridgeConfig(
            firebaseDbUrl = "https://demo-rtdb.firebaseio.com",
            deviceId = "../bad"
        )

        assertFalse(pathUrl.isFirebaseConfigured)
        assertFalse(queryUrl.isFirebaseConfigured)
        assertFalse(invalidDevice.isFirebaseConfigured)
    }

    @Test
    fun `bridge config does not emit an MCP URL for placeholder or malformed worker URLs`() {
        val placeholder = BridgeConfig(
            workerUrl = "https://ai-folder-mcp.your-subdomain.workers.dev",
            deviceId = "dev_123",
            mcpToken = "synthetic-token"
        )
        val wrongPath = BridgeConfig(
            workerUrl = "https://ai-folder-mcp.demo.workers.dev/other",
            deviceId = "dev_123",
            mcpToken = "synthetic-token"
        )

        assertEquals("", placeholder.buildMcpUrl())
        assertEquals("", wrongPath.buildMcpUrl())
    }
}
