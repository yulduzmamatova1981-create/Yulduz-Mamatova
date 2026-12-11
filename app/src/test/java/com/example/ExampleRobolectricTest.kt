package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.FolderRepository
import com.example.model.BridgeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("AI Folder", appName)
    }

    @Test
    fun `folder repository enforces package allowlist`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = FolderRepository.getInstance(context)
        val allowedPkg = "com.example.allowed"
        val outsidePkg = "com.example.outside"

        if (!repo.isPackageInFolder(allowedPkg)) {
            repo.toggleAppInFolder(allowedPkg)
        }
        assertTrue(repo.isPackageInFolder(allowedPkg))
        assertFalse(repo.isPackageInFolder(outsidePkg))

        repo.removeAppFromFolder(allowedPkg)
        assertFalse(repo.isPackageInFolder(allowedPkg))
    }

    @Test
    fun `bridge config formats mcp url cleanly`() {
        val config = BridgeConfig(
            firebaseDbUrl = "https://demo-rtdb.firebaseio.com/",
            workerUrl = "https://ai-folder-mcp.demo.workers.dev/",
            deviceId = "dev_123",
            mcpToken = "tok_abc"
        )
        assertEquals("https://demo-rtdb.firebaseio.com", config.normalizedFirebaseUrl())
        assertEquals(
            "https://ai-folder-mcp.demo.workers.dev/mcp?deviceId=dev_123&token=tok_abc",
            config.buildMcpUrl()
        )
    }
}
