package io.github.oescal.sonydevicecenter.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRequestAdmissionTest {
    @Test fun secondStartIsExplicitlyRejectedAndCleanupUsesLatestStartId() {
        val admission=WatchRequestAdmission()
        assertTrue(admission.tryBegin(1))
        assertFalse(admission.tryBegin(2))
        var stoppedId=0
        admission.finish { stoppedId=it }
        assertEquals(2,stoppedId)
        assertTrue(admission.tryBegin(3))
        admission.finish { stoppedId=it }
        assertEquals(3,stoppedId)
    }
}
