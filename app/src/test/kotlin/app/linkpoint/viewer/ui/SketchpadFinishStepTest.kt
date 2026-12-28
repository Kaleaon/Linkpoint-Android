package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SketchpadFinishStepTest {
    @Test
    fun coalescedEditsMustDrainBeforeCloseOrPromotionCanComplete() {
        assertEquals(SketchpadFinishStep.WAIT, resolveSketchpadFinishStep(activeFlush = true, dirty = false, failed = false))
        assertEquals(SketchpadFinishStep.WAIT, resolveSketchpadFinishStep(activeFlush = true, dirty = true, failed = false))
        assertEquals(SketchpadFinishStep.FLUSH, resolveSketchpadFinishStep(activeFlush = false, dirty = true, failed = false))
        assertEquals(SketchpadFinishStep.WAIT, resolveSketchpadFinishStep(activeFlush = true, dirty = false, failed = false))
        assertEquals(SketchpadFinishStep.COMPLETE, resolveSketchpadFinishStep(activeFlush = false, dirty = false, failed = false))
    }

    @Test
    fun failedFlushIsNotTreatedAsCompletedEvenWithNoActiveWorker() {
        assertEquals(SketchpadFinishStep.FAILED, resolveSketchpadFinishStep(activeFlush = false, dirty = true, failed = true))
    }
}
