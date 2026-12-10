package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.device.AutonomousActionEngine
import com.example.device.DeviceSession
import com.example.device.JarvisBrowserActivity
import com.example.device.JarvisCommands
import com.example.device.JarvisHttp
import com.example.device.ToolExecutionStatus
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JarvisEngineTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun localCommandsPreserveOrderLanguageAndLiteralPayload() {
        val actions = checkNotNull(JarvisCommands.localPlan(
            "Chrome kholo phir click \"Search\" then type \"chai then toast\""
        ))
        assertEquals(listOf("app.open", "screen.click", "keyboard.type"), actions.map { it.tool })
        assertEquals("chai then toast", actions.last().params["text"])
        assertEquals("browser.search", JarvisCommands.localPlan("আবহাওয়া সার্চ করো")?.single()?.tool)
        assertEquals("volume.adjust", JarvisCommands.localPlan("आवाज़ 50")?.single()?.tool)
        assertNull(JarvisCommands.localPlan("open chrome then make up a command"))
        assertTrue(JarvisCommands.isStop("থামো!"))
        assertTrue(JarvisCommands.isStop("Ruk jao."))
        assertFalse(JarvisCommands.isStop("Copy \"stop\""))
        assertTrue(JarvisCommands.isActivation("ACTIVATE JARVIS-X PRO MODE."))
    }

    @Test
    fun structuredPlanRejectsUnregisteredToolsAndKeepsTextUntouched() {
        fun plan(tool: String): String = JSONObject().put("actions", JSONArray().put(
            JSONObject().put("tool", tool).put("arguments", JSONObject().put("text", "  Abc  ").toString())
        )).toString()

        assertEquals("  Abc  ", JarvisCommands.parsePlan(plan("clipboard.copy")).single().params["text"])
        assertThrows(IllegalArgumentException::class.java) { JarvisCommands.parsePlan(plan("shell.run")) }
    }

    @Test
    fun communicatingAndDeviceInputRequireApproval() = runBlocking {
        val sms = JarvisCommands.action("sms.send", "recipient" to "+919999999999", "message" to "Test")
        val type = JarvisCommands.action("keyboard.type", "text" to "Text")
        for (action in listOf(sms, type)) {
            val result = AutonomousActionEngine.execute(app, action, null, DeviceSession(), approved = false)
            assertEquals(ToolExecutionStatus.CONFIRMATION_REQUIRED, result.status)
        }
        val read = JarvisCommands.action("screen.read")
        val result = AutonomousActionEngine.execute(app, read, null, DeviceSession(), approved = false)
        assertEquals(ToolExecutionStatus.PERMISSION_REQUIRED, result.status)
    }

    @Test
    fun downloadsAndApiRejectLocalAndInsecureEndpoints() {
        assertNull(JarvisHttp.url("https://127.0.0.1/test"))
        assertNull(JarvisHttp.url("https://[::1]/test"))
        assertNull(JarvisHttp.url("https://intranet.local/test"))
        assertNull(JarvisHttp.url("http://example.com/test"))
        assertNull(JarvisBrowserActivity.secureWebUrl("javascript:alert(1)"))
        assertNotNull(JarvisHttp.url("https://example.com/test"))
        assertEquals("https://example.com/", JarvisBrowserActivity.secureWebUrl("example.com"))
    }

    @Test
    fun workspaceWritesProtectExistingFilesAndPreserveUnicode() = runBlocking {
        suspend fun run(tool: String, vararg args: Pair<String, String>, approved: Boolean = false) =
            AutonomousActionEngine.execute(app, JarvisCommands.action(tool, *args), null, DeviceSession(), approved)

        val sample = "  নমস্কার and नमस्ते  "
        assertEquals(ToolExecutionStatus.COMPLETED, run(
            "files.write", "path" to "notes.txt", "content" to sample
        ).status)
        assertEquals(sample, run("files.read", "path" to "notes.txt").outputPayload)
        assertEquals(ToolExecutionStatus.FAILED, run("files.read", "path" to "../notes.txt").status)
        assertEquals(ToolExecutionStatus.CONFIRMATION_REQUIRED, run(
            "files.write", "path" to "notes.txt", "content" to "Overwrite"
        ).status)
        assertEquals(sample, run("files.read", "path" to "notes.txt").outputPayload)
        assertEquals(ToolExecutionStatus.COMPLETED, run(
            "files.write", "path" to "notes.txt", "content" to "New", "overwrite" to "true", approved = true
        ).status)
        assertEquals("New", run("files.read", "path" to "notes.txt").outputPayload)
    }
}
