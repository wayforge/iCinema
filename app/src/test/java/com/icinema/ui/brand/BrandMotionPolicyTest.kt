package com.icinema.ui.brand

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandMotionPolicyTest {
    @Test
    fun animationRequiresEnabledSystemMotionAndColdLaunch() {
        assertTrue(shouldAnimateBrandLaunch(animatorsEnabled = true, isColdLaunch = true))
        assertFalse(shouldAnimateBrandLaunch(animatorsEnabled = false, isColdLaunch = true))
        assertFalse(shouldAnimateBrandLaunch(animatorsEnabled = true, isColdLaunch = false))
    }

    @Test
    fun launchGateRunsOnlyOnceAndRestorationConsumesIt() {
        val gate = BrandLaunchGate()
        assertTrue(gate.consume(restored = false))
        assertFalse(gate.consume(restored = false))

        val restoredFirst = BrandLaunchGate()
        assertFalse(restoredFirst.consume(restored = true))
        assertFalse(restoredFirst.consume(restored = false))
    }
}
