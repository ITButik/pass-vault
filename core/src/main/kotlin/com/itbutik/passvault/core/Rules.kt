package com.itbutik.passvault.core

/** Rules for passwords and codes the user chooses, checked before anything is saved. */
object Rules {
    const val MASTER_MIN = 12
    const val RECOVERY_MIN = 4
    const val UNIQUE_MIN = 8

    enum class Problem { TOO_SHORT, TOO_EASY, DIFFERENT }

    fun checkMaster(first: String, second: String): Problem? = when {
        length(first) < MASTER_MIN -> Problem.TOO_SHORT
        first.toSet().size < 4 -> Problem.TOO_EASY
        first != second -> Problem.DIFFERENT
        else -> null
    }

    /** L7. That it differs from the master password is checked by [Items.uniqueKey]. */
    fun checkUnique(first: String, second: String): Problem? = when {
        length(first) < UNIQUE_MIN -> Problem.TOO_SHORT
        first.toSet().size < 4 || isEasyCode(first) -> Problem.TOO_EASY
        first != second -> Problem.DIFFERENT
        else -> null
    }

    fun checkRecovery(first: String, second: String): Problem? = when {
        length(first.trim()) < RECOVERY_MIN -> Problem.TOO_SHORT
        isEasyCode(first.trim()) -> Problem.TOO_EASY
        first.trim() != second.trim() -> Problem.DIFFERENT
        else -> null
    }

    /** Repeats (0000, 1212), runs (1234, dcba, qwer), and a few codes everyone tries first. */
    fun isEasyCode(code: String): Boolean {
        val c = code.lowercase()
        val repeats = (1..c.length / 2).any { n -> c.length % n == 0 && c == c.take(n).repeat(c.length / n) }
        val runs = RUNS.any { it.contains(c) || it.reversed().contains(c) }
        return repeats || runs || c in COMMON
    }

    /** 0 = nothing typed, 1 = too short, 2 = fair, 3 = good, 4 = strong (F1). */
    fun strength(password: String): Int {
        val n = length(password)
        if (n == 0) return 0
        if (n < MASTER_MIN) return 1
        val lower = password.lowercase()
        // Characters that merely repeat or continue the one before add almost nothing.
        val fresh = 1 + lower.zipWithNext().count { (a, b) -> b - a !in -1..1 }
        val common = COMMON_WORDS.sumOf { w -> if (lower.contains(w)) w.length - 1 else 0 }
        val kinds = listOf<(Char) -> Boolean>(Char::isLowerCase, Char::isUpperCase, Char::isDigit, { c -> !c.isLetterOrDigit() })
            .count { password.any(it) }
        val score = fresh - common + (kinds - 1) * 2
        return when { score < 14 -> 2; score < 20 -> 3; else -> 4 }
    }

    private fun length(s: String) = s.codePointCount(0, s.length)
    private val RUNS = listOf("01234567890", "abcdefghijklmnopqrstuvwxyz", "qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val COMMON = setOf("2580", "1122", "6969", "2468", "1357", "pass", "love", "abc123", "admin", "india", "test", "1230", "1004", "2000")
    private val COMMON_WORDS = listOf("password", "qwerty", "admin", "welcome", "letmein", "iloveyou", "123456", "master", "vault")
}
