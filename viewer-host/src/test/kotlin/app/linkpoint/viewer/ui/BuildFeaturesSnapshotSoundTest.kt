package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.ObjectSound
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SoundFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BuildFeaturesSnapshotSoundTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun buildFeaturesSnapshotPreservesSimObjectSoundAndHandlesNull() {
        val soundId = UUID.fromString("99999999-8888-4777-8666-555555555555")
        val sound = ObjectSound(
            soundId = soundId,
            gain = 0.72f,
            flags = SoundFlags.LOOP or SoundFlags.SYNC_MASTER,
            radius = 14.5f,
        )
        val withSound = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            sound = sound,
        )
        val snapshot = BuildFeaturesSnapshot.from(withSound)
        assertEquals(sound, snapshot.sound)

        val withoutSound = SimObject(
            localId = 102L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            sound = null,
        )
        assertNull(BuildFeaturesSnapshot.from(withoutSound).sound)
        assertTrue(BuildStudioTab.entries.contains(BuildStudioTab.SOUND))
    }
}
