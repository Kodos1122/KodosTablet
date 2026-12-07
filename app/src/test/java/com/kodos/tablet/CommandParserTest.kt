package com.kodos.tablet

import org.junit.Assert.*
import org.junit.Test

class CommandParserTest {
    private fun one(s: String) = CommandParser.parse(s).single()

    @Test fun open() = assertEquals(Action.OpenApp("Gmail"), one("Open Gmail"))
    @Test fun openWithPrefix() = assertEquals(Action.OpenApp("youtube"), one("KODOS, launch the youtube app"))
    @Test fun describe() = assertEquals(Action.Describe, one("What's on the screen?".trimEnd('?')))
    @Test fun url() = assertEquals(Action.OpenUrl("https://example.com"), one("open chrome and go to example.com"))
    @Test fun youtube() = assertEquals(Action.YouTube("lofi hip hop"), one("search youtube for lofi hip hop"))
    @Test fun email() {
        val a = one("compose an email to a@b.com subject Hello body Testing 123") as Action.Email
        assertEquals("a@b.com", a.to); assertEquals("Hello", a.subject); assertEquals("Testing 123", a.body)
    }
    @Test fun scroll() = assertEquals(Action.Scroll("down"), one("scroll down"))
    @Test fun stop() = assertEquals(Action.Stop, one("stop"))
    @Test fun sensitive() { assertTrue(CommandParser.isSensitiveLabel("Send")); assertFalse(CommandParser.isSensitiveLabel("Compose")) }
    @Test fun unknown() = assertTrue(one("blorp") is Action.Unknown)
}
