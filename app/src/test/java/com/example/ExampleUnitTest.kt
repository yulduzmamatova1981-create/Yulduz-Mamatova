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
}
