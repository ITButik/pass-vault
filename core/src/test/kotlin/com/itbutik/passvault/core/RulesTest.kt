package com.itbutik.passvault.core

import com.itbutik.passvault.core.Rules.Problem.*
import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    @Test fun masterPassword() {
        assertEquals(TOO_SHORT, Rules.checkMaster("elevenchars", "elevenchars"))
        assertEquals(TOO_EASY, Rules.checkMaster("aaaaaaaaaaaa", "aaaaaaaaaaaa"))
        assertEquals(DIFFERENT, Rules.checkMaster("mango river 42", "mango river 43"))
        assertNull(Rules.checkMaster("mango river 42", "mango river 42"))
    }

    @Test fun recoveryCode() {
        assertEquals(TOO_SHORT, Rules.checkRecovery("a7x", "a7x"))
        for (easy in listOf("0000", "1234", "4321", "1212", "abcd", "QWER", "abab", "2580", "123456"))
            assertEquals(easy, TOO_EASY, Rules.checkRecovery(easy, easy))
        assertEquals(DIFFERENT, Rules.checkRecovery("k7m2", "k7m3"))
        assertNull(Rules.checkRecovery("k7m2", "k7m2 "))
    }

    @Test fun strength() {
        assertEquals(0, Rules.strength(""))
        assertEquals(1, Rules.strength("Sh0rt!"))
        assertEquals(2, Rules.strength("password1234"))
        assertEquals(2, Rules.strength("aaaaaaaaaaaaaaaaaaaaaaaa"))
        assertEquals(4, Rules.strength("mango river teacup violin"))
    }
}
