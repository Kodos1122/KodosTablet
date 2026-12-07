package com.kodos.tablet

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun store() = SkillStore(tmp.newFolder())
    private val skill = """{"app":"X","package":"com.x","verified":true,"workflows":[{"name":"open_a","verified":true,"steps":[{"do":"tap","arg":"A"}],"expect":"A"}]}"""

    @Test fun agentWrittenSkillsAreAlwaysUnverified() {
        val s = store(); assertTrue(s.write("com.x.json", skill).startsWith("Saved"))
        val j = s.skill("com.x.json")!!
        assertFalse(j.getBoolean("verified")); assertFalse(j.getJSONArray("workflows").getJSONObject(0).getBoolean("verified"))
        assertEquals(listOf("com.x.json"), s.takeDirty())
    }
    @Test fun appCanMarkVerifiedAfterReplay() {
        val s = store(); s.write("com.x.json", skill); s.markVerified("com.x.json", mapOf("open_a" to true), "test")
        assertTrue(s.workflow("com.x", "open_a")!!.second.getBoolean("verified")); assertTrue(s.index().contains("open_a✓"))
    }
    @Test fun instructionsAreProtected() = assertTrue(store().write("INSTRUCTIONS.md", "evil").startsWith("Error"))
    @Test fun badNamesRejected() { val s = store(); assertTrue(s.write("../x.json", skill).startsWith("Error")); assertTrue(s.write("a.txt", "x").startsWith("Error")) }
    @Test fun personalDataRejected() {
        val s = store(); assertTrue(s.write("n.md", "mail me at bob@example.com").startsWith("Error")); assertTrue(s.write("n.md", "call 4165551234").startsWith("Error"))
    }
    @Test fun invalidSkillJsonRejected() { val s = store(); assertTrue(s.write("a.json", "{}").startsWith("Error")); assertTrue(s.write("a.json", "nope").startsWith("Error")) }
    @Test fun lessonsAppend() { val s = store(); s.write("LESSONS.md", "one"); s.write("LESSONS.md", "two"); assertEquals("one\ntwo", s.read("LESSONS.md")) }
    @Test fun oversizeRejected() = assertTrue(store().write("n.md", "a".repeat(SkillStore.MAX + 1)).startsWith("Error"))
    @Test fun engineOrderAutoPicksCodexForShortMechanical() {
        assertEquals(listOf("codex", "claude"), Engines.order("auto", "open YouTube"))
        assertEquals(listOf("claude", "codex"), Engines.order("auto", "find the cheapest flight to Toronto next week and summarise it for me please"))
        assertEquals(listOf("claude"), Engines.order("claude", "open x"))
    }
    @Test fun fallbackOnQuotaOrFailure() {
        assertTrue(Engines.shouldFallBack(0, "You've hit your usage limit")); assertTrue(Engines.shouldFallBack(1, "")); assertFalse(Engines.shouldFallBack(0, "Done."))
    }
    @Test fun promptContainsTaskAndRules() {
        val p = PromptBuilder.build("RULES", "- idx", "- les", "open gmail")
        assertTrue(p.contains("RULES") && p.contains("- idx") && p.contains("open gmail") && p.contains("skill_write") && p.endsWith("open gmail"))
    }
}

class SkillMatcherTest {
    private fun ref(app: String, wf: String, v: Boolean = true) = SkillStore.Ref("x.json", app, "p", wf, v)
    private val refs = listOf(ref("YouTube", "open_subscriptions"), ref("YouTube", "open_home"), ref("YouTube", "open_shorts", false), ref("Gmail", "open_inbox"))
    @Test fun matchesShortCommand() = assertEquals("open_subscriptions", SkillMatcher.match("Open YouTube subscriptions", refs)?.workflow)
    @Test fun matchesWithFiller() = assertEquals("open_subscriptions", SkillMatcher.match("please show me the subscriptions tab in YouTube", refs)?.workflow)
    @Test fun unverifiedNeverMatches() = assertNull(SkillMatcher.match("open youtube shorts", refs))
    @Test fun extraIntentFallsThroughToAi() = assertNull(SkillMatcher.match("open youtube subscriptions and play the first video", refs))
    @Test fun wrongAppNoMatch() = assertNull(SkillMatcher.match("open subscriptions", refs))
}

class SkillValidationTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun s() = SkillStore(tmp.newFolder())
    private fun sk(steps: String, expect: String = "A") = """{"app":"X","package":"com.x","workflows":[{"name":"w","steps":$steps,"expect":"$expect"}]}"""
    @Test fun typingIsNotSavedInSkills() = assertTrue(s().write("a.json", sk("""[{"do":"type","arg":"hello"}]""")).startsWith("Error"))
    @Test fun sensitiveTapIsNotSaved() = assertTrue(s().write("a.json", sk("""[{"do":"tap","arg":"Send"}]""")).startsWith("Error"))
    @Test fun needsExpectMarker() = assertTrue(s().write("a.json", sk("""[{"do":"tap","arg":"Home"}]""", "")).startsWith("Error"))
    @Test fun okSkillSaved() = assertTrue(s().write("a.json", sk("""[{"do":"open_app","arg":"X"},{"do":"tap","arg":"Home"}]""")).startsWith("Saved"))
}
