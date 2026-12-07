package com.kodos.tablet

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UniversalSkillTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun store() = SkillStore(tmp.newFolder())
    private val yt = """{"app":"YouTube","package":"com.google.android.youtube","workflows":[{"id":"youtube.search_and_play","name":"search_and_play","params":["query"],
      "triggers":["play {query} on youtube","search youtube for {query}","search for {query} on youtube"],
      "steps":[{"do":"open_app","arg":"YouTube"},{"do":"tap","arg":"Search"},{"do":"type","arg":"{{query}}"},{"do":"press_enter"},{"do":"tap_match","arg":"[0-9]+ (minutes|hours)","skip":"^Mix"}],
      "expect":"re:Subscribe|Share","tests":[{"params":{"query":"lofi"}}]}]}"""

    @Test fun parameterisedSkillAccepted() { val s = store(); assertTrue(s.write("com.google.android.youtube.json", yt), s.write("com.google.android.youtube.json", yt).startsWith("Saved")) }
    @Test fun literalTypeTextRejected() = assertTrue(store().write("a.json", yt.replace("{{query}}", "my secret plan")).startsWith("Error"))
    @Test fun paramsNeedTests() = assertTrue(store().write("a.json", yt.replace(""","tests":[{"params":{"query":"lofi"}}]""", "")).contains("test"))
    @Test fun undeclaredParamRejected() = assertTrue(store().write("a.json", yt.replace("{{query}}", "{{other}}")).startsWith("Error"))
    @Test fun sensitiveTapRejected() = assertTrue(store().write("a.json", yt.replace("\"arg\":\"Search\"", "\"arg\":\"Send\"")).startsWith("Error"))
    @Test fun badRegexRejected() = assertTrue(store().write("a.json", yt.replace("[0-9]+ (minutes|hours)", "(")).startsWith("Error"))

    @Test fun rewriteMergesBumpsVersionAndKeepsHistory() {
        val s = store(); s.write("c.json", yt)
        val other = yt.replace("youtube.search_and_play", "youtube.open_home").replace("search_and_play", "open_home").replace(""","params":["query"]""", "").replace("""
      "triggers":["play {query} on youtube","search youtube for {query}","search for {query} on youtube"],""", "").replace("""{"do":"type","arg":"{{query}}"},""", "").replace(""","tests":[{"params":{"query":"lofi"}}]""", "")
        assertTrue(other, s.write("c.json", other).startsWith("Saved"))
        val j = s.skill("c.json")!!
        assertEquals(2, j.getInt("version")); assertEquals(2, j.getJSONArray("workflows").length()); assertEquals(1, s.history("c.json").size)
    }
    @Test fun duplicateIdInAnotherFileRejected() { val s = store(); s.write("a.json", yt); assertTrue(s.write("b.json", yt).contains("duplicate")) }

    @Test fun matchesTriggersAndExtractsParam() {
        val s = store(); s.write("a.json", yt); s.markVerified("a.json", mapOf("search_and_play" to true), "t")
        val refs = s.workflows()
        assertEquals("lofi hip hop", SkillMatcher.matchTrigger("play lofi hip hop on YouTube", refs)!!.second["query"])
        assertEquals("cats", SkillMatcher.matchTrigger("Please search YouTube for cats.", refs)!!.second["query"])
        assertEquals("rain sounds", SkillMatcher.matchTrigger("hey kodos can you search for rain sounds on youtube", refs)!!.second["query"])
        assertNull(SkillMatcher.matchTrigger("play lofi on spotify", refs))
        assertNull(SkillMatcher.matchTrigger("open youtube", refs))
    }
    @Test fun unverifiedWorkflowNeverMatches() { val s = store(); s.write("a.json", yt); assertNull(SkillMatcher.matchTrigger("play lofi on youtube", s.workflows())) }

    @Test fun fillSubstitutesAndSanitises() {
        assertEquals("a b", SkillStore.fill("{{x}}", mapOf("x" to "a\nb")))
        assertNull(SkillStore.fill("{{x}}", emptyMap()))
        assertEquals(100, SkillStore.fill("{{x}}", mapOf("x" to "z".repeat(300)))!!.length)
    }
    @Test fun brokenWorkflowIsDemotedAndQueuedForReverify() {
        val s = store(); s.write("a.json", yt); s.markVerified("a.json", mapOf("search_and_play" to true), "t"); s.takeDirty()
        s.markBroken("com.google.android.youtube", "search_and_play")
        assertFalse(s.workflows().first().verified); assertEquals(listOf("a.json"), s.takeDirty())
    }
    @Test fun protectedFilesCannotBeWritten() { val s = store(); for (n in listOf("AGENTS.md", "CLAUDE.md", "SECURITY.md")) assertTrue(s.write(n, "x").startsWith("Error")) }
    @Test fun skillDocRenders() { val s = store(); s.write("a.json", yt); val d = SkillDocs.render(s.skill("a.json")!!); assertTrue(d.contains("youtube.search_and_play")); assertTrue(d.contains("play {query} on youtube")) }
}
