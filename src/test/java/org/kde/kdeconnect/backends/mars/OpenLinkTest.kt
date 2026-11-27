package org.kde.kdeconnect.backends.mars

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenLinkTest {
    @Test
    fun webLinksGiveTheirHost() {
        assertEquals("example.com", OpenLink.host("https://example.com"))
        assertEquals("example.com", OpenLink.host("http://example.com:8080/a?b=c#d"))
        assertEquals("Example.com", OpenLink.host("HTTPS://Example.com/path"))
        assertEquals("example.com", OpenLink.host("https://user@example.com/"))
    }

    @Test
    fun otherLinksAreDropped() {
        listOf(
            null,
            "",
            "file:///etc/passwd",
            "intent://scan#Intent;end",
            "javascript:alert(1)",
            "content://media/external",
            "https://",
            "https:///path",
            "https://exa mple.com",
            "https://example.com/\n",
            "ftp://example.com",
        ).forEach { assertNull(it, OpenLink.host(it)) }
    }

    @Test
    fun longLinksAreDropped() {
        assertNull(OpenLink.host("https://example.com/" + "a".repeat(8 * 1024)))
        assertEquals("example.com", OpenLink.host("https://example.com/" + "a".repeat(8 * 1024 - 20)))
    }

    @Test
    fun sharedTextGivesItsFirstWebLink() {
        assertEquals("https://example.com/a", OpenLink.webLinkIn("  https://example.com/a\n"))
        assertEquals("https://example.com/a", OpenLink.webLinkIn("Look at this https://example.com/a it's good"))
        assertEquals("https://one.example", OpenLink.webLinkIn("https://one.example https://two.example"))
    }

    @Test
    fun sharedTextWithoutAWebLinkGivesNone() {
        listOf("", "just a note", "mail me at someone@example.com", "file:///etc/passwd", "example.com")
            .forEach { assertNull(it, OpenLink.webLinkIn(it)) }
    }
}
