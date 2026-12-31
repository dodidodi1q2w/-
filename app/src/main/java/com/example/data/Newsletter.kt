package com.example.data

import java.security.MessageDigest

/**
 * Shared newsletter schema (must stay identical to the website):
 * collection `newsletterSubscribers`, document id = SHA-256 hex of the
 * normalized email (trim + lowercase). The client only creates the
 * document; it never reads or lists subscribers.
 */
private val NEWSLETTER_EMAIL_REGEX =
    Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")

fun normalizeNewsletterEmail(rawEmail: String): String =
    rawEmail.trim().lowercase()

fun isValidNewsletterEmail(normalizedEmail: String): Boolean =
    normalizedEmail.length in 3..254 &&
        !normalizedEmail.contains(' ') &&
        NEWSLETTER_EMAIL_REGEX.matches(normalizedEmail)

fun newsletterDocumentId(normalizedEmail: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(normalizedEmail.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
