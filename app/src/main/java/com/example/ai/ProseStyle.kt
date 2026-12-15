package com.example.ai

/**
 * Shared style rule appended to every generation prompt. It deliberately
 * names the characters in words instead of showing them, so the rule itself
 * does not prime the model to use them.
 */
internal const val PROSE_STYLE_RULE =
    "STYLE (strict): do not use em dashes or en dashes anywhere in the output. " +
        "Use commas, periods, colons, semicolons, or parentheses for pauses. " +
        "Hyphens inside compound words (ride-or-die, self-made) are fine. " +
        "Write like a person posting on social media, not like an essay."

private val NUMERIC_DASH_RANGE = Regex("(?<=\\d)\\s*[–—―]\\s*(?=\\d)")
private val SPACED_DOUBLE_HYPHEN = Regex("""\s+--+\s+""")
private val ANY_DASH = Regex("[–—―]")

/**
 * Replaces em dashes, en dashes and horizontal bars with ordinary
 * punctuation (a comma, or a hyphen for numeric ranges).
 * Hyphenated compounds ("ride-or-die") and negative numbers are untouched.
 * Deterministic and idempotent; intended for AI-authored prose only. Never
 * apply this to text the user wrote themselves.
 */
internal fun softenDashes(text: String): String {
    var s = text.trim()
    if (s.isEmpty()) return s
    s = NUMERIC_DASH_RANGE.replace(s, "-")
    s = SPACED_DOUBLE_HYPHEN.replace(s, ", ")
    s = ANY_DASH.replace(s, ", ")
    return s
        .replace(Regex("""[ \t]{2,}"""), " ")
        .replace(Regex("""\s+([,.;:!?])"""), "$1")
        .replace(Regex(""",+"""), ",")
        .replace(Regex(""",\s*([.!?;:])"""), "$1")
        .replace(Regex("""^[\s,]+"""), "")
        .replace(Regex("""[\s,]+$"""), "")
        .trim()
}

/**
 * Parse-boundary cleanup for generated prose: soften dashes first, then
 * apply the sentence/character clamp. [limitSentences] stays pure so its
 * other callers and tests are unaffected.
 */
internal fun generatedProse(text: String, maxSentences: Int, maxChars: Int): String =
    limitSentences(softenDashes(text), maxSentences, maxChars)
