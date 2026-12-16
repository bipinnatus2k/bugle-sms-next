package dev.bipinnatus.messaging.arch.data.store

import dev.bipinnatus.messaging.arch.data.db.PartEntity

/** Joins the text parts of one message; used by read queries and notification projection. */
fun concatenatedText(parts: List<PartEntity>): String? {
    val pieces = parts.asSequence()
        .filter { it.contentType == "text/plain" || it.contentType == "text/html" }
        .mapNotNull { it.text }
        .filter { it.isNotEmpty() }
        .toList()
    return if (pieces.isEmpty()) null else pieces.joinToString("\n")
}
