package app.linkpoint.core

import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RlvaHoverTextTest {

    @Test
    fun showHoverTextCommandsGateWorldAndHudIndependently() {
        val rlva = RlvaEngine(enabled = true)
        val worldObj = UUID.randomUUID()
        val hudObj = UUID.randomUUID()

        assertTrue(rlva.canShowHoverTextWorld())
        assertTrue(rlva.canShowHoverTextHud())

        // @showhovertextworld=n restricts world hovertext only.
        val _ = rlva.processCommand(worldObj, "WorldLock", "@showhovertextworld=n")
        assertFalse(rlva.canShowHoverTextWorld())
        assertTrue(rlva.canShowHoverTextHud())

        // @showhovertexthud=n restricts HUD hovertext only.
        val _ = rlva.processCommand(worldObj, "WorldLock", "@showhovertextworld=y")
        val _ = rlva.processCommand(hudObj, "HudLock", "@showhovertexthud=n")
        assertTrue(rlva.canShowHoverTextWorld())
        assertFalse(rlva.canShowHoverTextHud())

        // Releasing @showhovertexthud restores HUD hovertext.
        val _ = rlva.processCommand(hudObj, "HudLock", "@showhovertexthud=y")
        assertTrue(rlva.canShowHoverTextWorld())
        assertTrue(rlva.canShowHoverTextHud())
    }

    @Test
    fun showHoverTextAllAndAliasRestrictBothWorldAndHudWithMultiObjectOwnership() {
        val rlva = RlvaEngine(enabled = true)
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()

        // @showhovertextall=n blocks both world and HUD.
        val _ = rlva.processCommand(objA, "LockA", "@showhovertextall=n")
        assertFalse(rlva.canShowHoverTextWorld())
        assertFalse(rlva.canShowHoverTextHud())

        // Second object adds @showhovertext=n alias.
        val _ = rlva.processCommand(objB, "LockB", "@showhovertext=n")
        val _ = rlva.processCommand(objA, "LockA", "@showhovertextall=y")
        // objB still holds @showhovertext=n.
        assertFalse(rlva.canShowHoverTextWorld())
        assertFalse(rlva.canShowHoverTextHud())

        // Releasing objB via @clear restores both.
        val _ = rlva.processCommand(objB, "LockB", "@clear")
        assertTrue(rlva.canShowHoverTextWorld())
        assertTrue(rlva.canShowHoverTextHud())
    }

    @Test
    fun disabledEngineAllowsBothWorldAndHudHoverTextAndClassifiesCommands() {
        val rlva = RlvaEngine(enabled = true)
        val obj = UUID.randomUUID()
        val _ = rlva.processCommand(obj, "Lock", "@showhovertextall=n")
        assertFalse(rlva.canShowHoverTextWorld())
        assertFalse(rlva.canShowHoverTextHud())

        rlva.enabled = false
        assertTrue(rlva.canShowHoverTextWorld())
        assertTrue(rlva.canShowHoverTextHud())

        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("showhovertext"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("showhovertextall"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("showhovertexthud"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("showhovertextworld"))
    }

    @Test
    fun canShowHoverTextForObjectEnforcesGlobalAndPerObjectUuidLocks() {
        val rlva = RlvaEngine(enabled = true)
        val lockObj = UUID.randomUUID()
        val blockedTarget = UUID.randomUUID()
        val allowedTarget = UUID.randomUUID()

        assertTrue(rlva.canShowHoverTextForObject(blockedTarget, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(blockedTarget, isHud = true))
        assertTrue(rlva.canShowHoverTextForObject(null, isHud = false))

        // Per-object @showhovertext:<uuid>=n blocks only that UUID.
        val _ = rlva.processCommand(lockObj, "ObjectLock", "@showhovertext:$blockedTarget=n")
        assertTrue(rlva.canShowHoverTextWorld())
        assertTrue(rlva.canShowHoverTextHud())
        assertFalse(rlva.canShowHoverTextForObject(blockedTarget, isHud = false))
        assertFalse(rlva.canShowHoverTextForObject(blockedTarget, isHud = true))
        assertTrue(rlva.canShowHoverTextForObject(allowedTarget, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(allowedTarget, isHud = true))
        assertTrue(rlva.canShowHoverTextForObject(null, isHud = false))

        // Releasing the per-object lock restores visibility.
        val _ = rlva.processCommand(lockObj, "ObjectLock", "@showhovertext:$blockedTarget=y")
        assertTrue(rlva.canShowHoverTextForObject(blockedTarget, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(blockedTarget, isHud = true))

        // Global @showhovertextworld=n blocks world objects only, leaving HUD objects visible.
        val _ = rlva.processCommand(lockObj, "WorldLock", "@showhovertextworld=n")
        assertFalse(rlva.canShowHoverTextForObject(allowedTarget, isHud = false))
        assertFalse(rlva.canShowHoverTextForObject(null, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(allowedTarget, isHud = true))

        // Global @showhovertexthud=n blocks HUD objects only, leaving world objects visible.
        val _ = rlva.processCommand(lockObj, "WorldLock", "@showhovertextworld=y")
        val _ = rlva.processCommand(lockObj, "HudLock", "@showhovertexthud=n")
        assertTrue(rlva.canShowHoverTextForObject(allowedTarget, isHud = false))
        assertFalse(rlva.canShowHoverTextForObject(allowedTarget, isHud = true))
        assertFalse(rlva.canShowHoverTextForObject(null, isHud = true))

        // Global @showhovertextall=n blocks both world and HUD objects.
        val _ = rlva.processCommand(lockObj, "HudLock", "@showhovertexthud=y")
        val _ = rlva.processCommand(lockObj, "AllLock", "@showhovertextall=n")
        assertFalse(rlva.canShowHoverTextForObject(allowedTarget, isHud = false))
        assertFalse(rlva.canShowHoverTextForObject(allowedTarget, isHud = true))

        // Disabling RLVa restores all per-object checks.
        rlva.enabled = false
        assertTrue(rlva.canShowHoverTextForObject(allowedTarget, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(allowedTarget, isHud = true))
    }
}
