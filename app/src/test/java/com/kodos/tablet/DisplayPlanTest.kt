package com.kodos.tablet

import org.junit.Assert.*
import org.junit.Test

class DisplayPlanTest {
    @Test fun portraitPanelIsRotatedToLandscape() = assertEquals(2000 to 1200, DisplayPlan.landscape(1200, 2000))

    @Test fun exactNativeWhenHostSupportsIt() {
        val n = DisplayPlan.negotiate(2000, 1200, listOf(1920 to 1080, 2000 to 1200))
        assertTrue(n.exact); assertEquals(2000, n.width); assertEquals(1200, n.height)
    }

    @Test fun fallsBackToSameAspectNotStretch() {
        val n = DisplayPlan.negotiate(2000, 1200, listOf(1920 to 1080, 1920 to 1152, 1280 to 768))
        assertFalse(n.exact); assertEquals(1920, n.width); assertEquals(1152, n.height) // 5:3 preserved
        assertTrue(n.note.contains("same"))
    }

    @Test fun reportsLimitationWhenNoMatchingAspect() {
        val n = DisplayPlan.negotiate(2000, 1200, listOf(1920 to 1080, 1280 to 720))
        assertFalse(n.exact); assertEquals(2000, n.width); assertEquals(1200, n.height)
        assertTrue(n.note.contains("black bars"))
    }

    @Test fun touchCentreMapsToHostCentre() {
        val p = DisplayPlan.mapTouch(1000f, 600f, 2000, 1200, 2000, 1200, 1920, 1080, FitMode.FIT)!!
        assertEquals(960, p.x); assertEquals(540, p.y)
    }

    @Test fun touchInLetterboxBarIsRejected() {
        // 16:9 video (2000x1125 when fitted) on a 5:3 view -> ~37px bars at the top and bottom under FIT
        assertNull(DisplayPlan.mapTouch(1000f, 10f, 2000, 1200, 1920, 1080, 1920, 1080, FitMode.FIT))
        assertNull(DisplayPlan.mapTouch(1000f, 1195f, 2000, 1200, 1920, 1080, 1920, 1080, FitMode.FIT))
        assertNotNull(DisplayPlan.mapTouch(1000f, 600f, 2000, 1200, 1920, 1080, 1920, 1080, FitMode.FIT))
    }

    @Test fun cornersMapInsideDesktop() {
        val tl = DisplayPlan.mapTouch(0f, 0f, 2000, 1200, 2000, 1200, 2560, 1600, FitMode.FIT)!!
        val br = DisplayPlan.mapTouch(1999f, 1199f, 2000, 1200, 2000, 1200, 2560, 1600, FitMode.FIT)!!
        assertEquals(0, tl.x); assertEquals(0, tl.y)
        assertTrue(br.x in 2550..2559 && br.y in 1595..1599)
        assertTrue(DisplayPlan.validPoint(br, 2560, 1600)); assertFalse(DisplayPlan.validPoint(TouchPoint(2560, 0), 2560, 1600))
    }

    @Test fun fillModeCropsEdgesButNeverOutOfRange() {
        val p = DisplayPlan.mapTouch(0f, 0f, 2000, 1200, 1920, 1080, 1920, 1080, FitMode.FILL)!!
        assertTrue(p.x >= 0 && p.y >= 0)
    }

    @Test fun profileSelection() {
        assertEquals(Profile.MAX_PERFORMANCE, DisplayPlan.chooseProfile(90f, true, 866))
        assertEquals(Profile.BALANCED, DisplayPlan.chooseProfile(60f, true, 866))
        assertEquals(Profile.LOW_LATENCY, DisplayPlan.chooseProfile(90f, false, 866))
        assertEquals(Profile.LOW_LATENCY, DisplayPlan.chooseProfile(90f, true, 80))
        assertEquals(Profile.PRODUCTIVITY, DisplayPlan.chooseProfile(90f, true, 866, preferText = true))
    }
}
