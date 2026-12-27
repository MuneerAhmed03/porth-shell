package com.porth.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkRouterTest {
    private val router = DeepLinkRouter("https://local/index.html", arrayOf("kitchen://", "https://kitchen.example.org"))

    @Test fun equivalentLinksHaveTheSameLocalRoute() {
        val expected = "https://local/index.html#/history/1?filter=a%20b#note"
        assertEquals(expected, router.destination("kitchen://history/1?filter=a%20b#note"))
        assertEquals(expected, router.destination("https://KITCHEN.example.org/history/1?filter=a%20b#note"))
    }

    @Test fun unsupportedLinksDoNotRequestNavigation() {
        listOf(null, "other://history", "kitchen:opaque", "https://kitchen.example.org.evil",
            "https://kitchen.example.org:444/history", "https://user@kitchen.example.org").forEach {
            assertNull(router.destination(it))
        }
    }
}
