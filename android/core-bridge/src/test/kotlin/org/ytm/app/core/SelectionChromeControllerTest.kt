package org.ytm.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionChromeControllerTest {
    @Test
    fun tracksNestedSelectionAcquireAndRelease() {
        val chrome = SelectionChromeController()
        assertFalse(chrome.active)

        chrome.acquire()
        assertTrue(chrome.active)

        chrome.acquire()
        assertTrue(chrome.active)

        chrome.release()
        assertTrue(chrome.active)

        chrome.release()
        assertFalse(chrome.active)

        // Extra release must never underflow below zero.
        chrome.release()
        assertFalse(chrome.active)
        chrome.acquire()
        assertTrue(chrome.active)
    }
}
