package com.kodos.tablet

import org.junit.Assert.*
import org.junit.Test

class CloudPlanTest {
    @Test fun tap() = assertEquals(CloudPlan.Step.Do(Action.Tap("Compose")), CloudPlan.parse("""Sure: {"action":"tap","label":"Compose"}"""))
    @Test fun done() = assertTrue(CloudPlan.parse("""{"action":"done","say":"ok"}""") is CloudPlan.Step.Done)
    @Test fun rejectsUnknownAction() = assertNull(CloudPlan.parse("""{"action":"shell","cmd":"rm -rf /"}"""))
    @Test fun rejectsHttpUrl() = assertNull(CloudPlan.parse("""{"action":"url","url":"http://evil.test"}"""))
    @Test fun rejectsBadScroll() = assertNull(CloudPlan.parse("""{"action":"scroll","direction":"sideways"}"""))
    @Test fun rejectsProse() = assertNull(CloudPlan.parse("I will open Gmail"))
}
