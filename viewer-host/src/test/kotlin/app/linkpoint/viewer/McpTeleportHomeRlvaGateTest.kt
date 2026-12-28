package app.linkpoint.viewer

import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class McpTeleportHomeRlvaGateTest {

    @Test
    fun unrestrictedSessionAllowsMcpTeleportHome() {
        val rlva = RlvaEngine(enabled = true)
        assertNull(checkMcpTeleportHomeRlvaAllowed(rlva))
    }

    @Test
    fun tplmAloneBlocksMcpTeleportHome() {
        val rlva = RlvaEngine(enabled = true)
        val _ = rlva.processCommand(UUID.randomUUID(), "Collar", "@tplm=n")

        val result = checkMcpTeleportHomeRlvaAllowed(rlva)
        assertNotNull("Expected @tplm=n alone to block MCP Teleport Home", result)
        assertTrue(result!!.isError)
    }

    @Test
    fun tplocAloneBlocksMcpTeleportHome() {
        val rlva = RlvaEngine(enabled = true)
        val _ = rlva.processCommand(UUID.randomUUID(), "Collar", "@tploc=n")

        val result = checkMcpTeleportHomeRlvaAllowed(rlva)
        assertNotNull("Expected @tploc=n alone to block MCP Teleport Home", result)
        assertTrue(result!!.isError)
    }

    @Test
    fun bothTplmAndTplocBlockMcpTeleportHome() {
        val rlva = RlvaEngine(enabled = true)
        val _ = rlva.processCommand(UUID.randomUUID(), "Collar", "@tplm=n,tploc=n")

        val result = checkMcpTeleportHomeRlvaAllowed(rlva)
        assertNotNull("Expected @tplm=n and @tploc=n to block MCP Teleport Home", result)
        assertTrue(result!!.isError)
    }

    @Test
    fun disabledRlvaAllowsMcpTeleportHomeEvenWithStoredLocks() {
        val rlva = RlvaEngine(enabled = true)
        val _ = rlva.processCommand(UUID.randomUUID(), "Collar", "@tplm=n,tploc=n")
        rlva.enabled = false

        assertNull(checkMcpTeleportHomeRlvaAllowed(rlva))
    }
}
