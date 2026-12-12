package com.mero.data.friends

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendLinkTest {
    @Test fun webAndAppLinksAndBareCodes() {
        assertEquals("K7pQ2xMa", FriendLink.parse("https://meroapp.pages.dev/f/K7pQ2xMa"))
        assertEquals("K7pQ2xMa", FriendLink.parse("mero://f/K7pQ2xMa/"))
        assertEquals("K7pQ2xMa", FriendLink.parse(" K7pQ2xMa "))
    }

    @Test fun notACode() {
        assertNull(FriendLink.parse("https://meroapp.pages.dev/f/short"))
        assertNull(FriendLink.parse("not a code"))
    }

    @Test fun linkForACode() = assertEquals("https://meroapp.pages.dev/f/K7pQ2xMa", FriendLink.forCode("K7pQ2xMa"))
}
