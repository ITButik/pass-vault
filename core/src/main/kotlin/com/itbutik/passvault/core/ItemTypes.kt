package com.itbutik.passvault.core

/** What a field holds. [code] is saved with each item, so never change one. */
enum class FieldKind(val code: String, val secret: Boolean = false) {
    TEXT("text"), SECRET("secret", true), NUMBER("number"), DATE("date"), LONG("long"),
    LONG_SECRET("long-secret", true), PIN("pin", true), CARD("card", true),
    EMAIL("email"), CHOICE("choice"), EXPIRY("expiry"), IFSC("ifsc");

    companion object {
        /** The kinds offered for the user's own fields (T6). */
        val FOR_USER = listOf(TEXT, SECRET, NUMBER, DATE, LONG)
        /** An unknown kind is treated as secret, so it is never shown by accident. */
        fun of(code: String) = entries.firstOrNull { it.code == code } ?: SECRET
    }
}

/** One field in a form. [more] fields sit behind the More fields button (T10). */
data class FieldSpec(val name: String, val kind: FieldKind = FieldKind.TEXT, val required: Boolean = false, val more: Boolean = false, val choices: List<String> = emptyList())

data class ItemType(val id: String, val name: String, val icon: String, val fields: List<FieldSpec>, val example: String = "My ${name.lowercase()}")

/** The built-in types. Required fields first, then the most used (T10). Never change an id. */
object ItemTypes {
    private fun need(name: String, kind: FieldKind = FieldKind.TEXT) = FieldSpec(name, kind, required = true)
    private fun more(name: String, kind: FieldKind = FieldKind.TEXT, choices: List<String> = emptyList()) = FieldSpec(name, kind, more = true, choices = choices)

    val BUILT_IN = listOf(
        ItemType("login", "Login", "globe", listOf(FieldSpec("Username"), need("Password", FieldKind.SECRET), FieldSpec("Website or app name")), "Shopping site"),
        ItemType("email", "Email", "mail", listOf(need("Email address", FieldKind.EMAIL), need("Password", FieldKind.SECRET), more("Provider"), more("Recovery email or phone"), more("App password", FieldKind.SECRET)), "Personal email"),
        ItemType("bank", "Banking", "bank", listOf(
            need("Bank name"), FieldSpec("Account number", FieldKind.NUMBER), FieldSpec("IFSC", FieldKind.IFSC), FieldSpec("Customer ID"), FieldSpec("Login password", FieldKind.SECRET),
            more("Account holder"), more("Registered mobile", FieldKind.NUMBER), more("Transaction password", FieldKind.SECRET), more("ATM PIN", FieldKind.PIN)), "Savings account"),
        ItemType("card", "Card", "card", listOf(
            need("Card number", FieldKind.CARD), FieldSpec("Expiry (MM/YY)", FieldKind.EXPIRY), FieldSpec("CVV", FieldKind.PIN), FieldSpec("Name on card"),
            more("Card type", FieldKind.CHOICE, listOf("Credit", "Debit", "Prepaid")), more("Bank"), more("Card PIN", FieldKind.PIN)), "Travel card"),
        ItemType("upi", "UPI app", "upi", listOf(
            need("App name"), FieldSpec("UPI ID"), FieldSpec("UPI PIN", FieldKind.PIN),
            more("App passcode", FieldKind.SECRET), more("Linked bank"), more("Registered mobile", FieldKind.NUMBER)), "Everyday UPI"),
        ItemType("wifi", "Wi-Fi", "wifi", listOf(need("Network name"), FieldSpec("Password", FieldKind.SECRET), more("Security type"), more("Router admin password", FieldKind.SECRET)), "Home Wi-Fi"),
        ItemType("note", "Secure note", "note", listOf(need("Note text", FieldKind.LONG_SECRET)), "Locker details"),
    )
    fun find(id: String) = BUILT_IN.firstOrNull { it.id == id }
}

/** Spots likely typing mistakes. These only warn: the user can still save (T5). */
object Checks {
    fun warning(kind: FieldKind, value: String): String? = when {
        value.isBlank() -> null
        kind == FieldKind.CARD && !cardLooksRight(value) -> "This card number doesn’t look right. You can still save."
        kind == FieldKind.EXPIRY && !Regex("(0[1-9]|1[0-2])/\\d\\d").matches(value.trim()) -> "Check the month and year. Use MM/YY, such as 08/29. You can still save."
        kind == FieldKind.IFSC && !Regex("[A-Za-z]{4}0[A-Za-z0-9]{6}").matches(value.trim()) -> "IFSC codes usually look like ABCD0123456. You can still save."
        kind == FieldKind.EMAIL && !Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(value.trim()) -> "This email address doesn’t look right. You can still save."
        kind == FieldKind.DATE && !dateLooksRight(value.trim()) -> "Check the date. Use DD/MM/YYYY. You can still save."
        else -> null
    }

    /** The standard card check digit (Luhn). */
    private fun cardLooksRight(value: String): Boolean {
        val digits = value.filterNot { it == ' ' || it == '-' }
        if (digits.length !in 12..19 || digits.any { it !in '0'..'9' }) return false
        return digits.reversed().mapIndexed { i, c -> val n = c - '0'; if (i % 2 == 0) n else if (n > 4) n * 2 - 9 else n * 2 }.sum() % 10 == 0
    }

    private fun dateLooksRight(value: String): Boolean {
        val m = Regex("(\\d\\d)/(\\d\\d)/(\\d{4})").matchEntire(value) ?: return false
        val (d, mo, y) = m.destructured
        return runCatching { java.time.LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.isSuccess
    }
}
