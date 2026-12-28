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
    fun canShowHoverTextForObjectEnforcesGlobalAndPerObjectLocks() {
        val rlva = RlvaEngine(enabled = true)
        val lockObj = UUID.randomUUID()
        val targetA = UUID.randomUUID()
        val targetB = UUID.randomUUID()

        assertTrue(rlva.canShowHoverTextForObject(targetA, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(targetA, isHud = true))
        assertTrue(rlva.canShowHoverTextForObject(null, isHud = false))

        // Per-object @showhovertext:<uuid>=n blocks only the targeted object without tripping global gates.
        val _ = rlva.processCommand(lockObj, "PerObjLock", "@showhovertext:$targetA=n")
        assertTrue(rlva.canShowHoverTextWorld())
        assertTrue(rlva.canShowHoverTextHud())
        assertFalse(rlva.canShowHoverTextForObject(targetA, isHud = false))
        assertFalse(rlva.canShowHoverTextForObject(targetA, isHud = true))
        assertTrue(rlva.canShowHoverTextForObject(targetB, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(null, isHud = false))

        // Global @showhovertextworld=n blocks world objects while leaving non-targeted HUDs readable.
        val _ = rlva.processCommand(lockObj, "PerObjLock", "@showhovertextworld=n")
        assertFalse(rlva.canShowHoverTextForObject(targetB, isHud = false))
        assertTrue(rlva.canShowHoverTextForObject(targetB, isHud = true))
        assertFalse(rlva.canShowHoverTextForObject(targetA, isHud = true))

        // Releasing world lock and applying @showhovertexthud=n blocks HUDs while allowing non-targeted world objects.
        val _ = rlva.processCommand(lockObj, "PerObjLock", "@showhovertextworld=y,showhovertexthud=n")
        assertTrue(rlva.canShowHoverTextForObject(targetB, isHud = false))
        assertFalse(rlva.canShowHoverTextForObject(targetB, isHud = true))
        assertFalse(rlva.canShowHoverTextForObject(targetA, isHud = false))

        // Releasing per-object lock and disabling engine restores access.
        val _ = rlva.processCommand(lockObj, "PerObjLock", "@showhovertext:$targetA=y")
        assertTrue(rlva.canShowHoverTextForObject(targetA, isHud = false))
        assertFalse(rlva.canShowHoverTextForObject(targetA, isHud = true))

        rlva.enabled = false
        assertTrue(rlva.canShowHoverTextForObject(targetA, isHud = true))
    }
}
