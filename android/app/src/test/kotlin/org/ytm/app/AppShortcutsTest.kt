package org.ytm.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AppShortcutsTest {
    @Test
    fun capsDynamicShortcutsByLauncherCapacityMinusStaticCount() {
        assertEquals(0, AppShortcuts.dynamicShortcutLimit(0))
        assertEquals(0, AppShortcuts.dynamicShortcutLimit(3))
        assertEquals(1, AppShortcuts.dynamicShortcutLimit(4))
        assertEquals(2, AppShortcuts.dynamicShortcutLimit(5))
        assertEquals(2, AppShortcuts.dynamicShortcutLimit(10))
    }
}
