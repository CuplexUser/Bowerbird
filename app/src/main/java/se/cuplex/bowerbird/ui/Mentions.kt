package se.cuplex.bowerbird.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

private const val SHORTEST = 2
private const val MOST = 8

/** The part of a name typed so far after an @, or null when the cursor isn't in one. */
internal fun TextFieldValue.mention(): String? {
    if (!selection.collapsed) return null
    val before = text.take(selection.start)
    val word = before.takeLastWhile { !it.isWhitespace() }
    return word.takeIf { it.startsWith('@') }?.drop(1)?.takeIf { it.length >= SHORTEST }
}

/** Replaces the word at the cursor with [name], and goes on after it. */
internal fun TextFieldValue.withMention(name: String): TextFieldValue {
    val start = text.take(selection.start).dropLastWhile { !it.isWhitespace() }
    val rest = text.drop(selection.start).dropWhile { !it.isWhitespace() }.removePrefix(" ")
    val new = "$start@$name "
    return TextFieldValue(new + rest, TextRange(new.length))
}

/**
 * The names that go with [typed], out of [authors] with the latest first. Those that start with it
 * come before those that only have it somewhere. YouTube's names mostly have an @ of their own.
 */
internal fun matchingNames(typed: String, authors: List<String>): List<String> =
    authors.asSequence().map { it.removePrefix("@") }.distinct()
        .filter { it.contains(typed, ignoreCase = true) && !it.equals(typed, ignoreCase = true) }
        .sortedByDescending { it.startsWith(typed, ignoreCase = true) }.take(MOST).toList()
