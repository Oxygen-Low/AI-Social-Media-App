package com.example.data.local

/**
 * Live progress for a text-generation run (feed pulse, event generation).
 *
 * [textTotal] is null while the count is still unknown (e.g. the first model
 * call is still drafting posts), which renders as an indeterminate bar.
 * [isTextPhase] flips to false the moment posts/comments are done: callers
 * hide the loading UI then, even if [imagesLeft] is still > 0, while image
 * generation keeps running in the background.
 */
data class GenerationProgress(
    val textDone: Int = 0,
    val textTotal: Int? = null,
    val imagesDone: Int = 0,
    val imagesTotal: Int = 0,
    val isTextPhase: Boolean = true
) {
    val textLeft: Int? = textTotal?.let { (it - textDone).coerceAtLeast(0) }

    val imagesLeft: Int = (imagesTotal - imagesDone).coerceAtLeast(0)

    val textFraction: Float? = textTotal?.takeIf { it > 0 }
        ?.let { (textDone.toFloat() / it.toFloat()).coerceIn(0f, 1f) }

    val imagesFraction: Float? = imagesTotal.takeIf { it > 0 }
        ?.let { (imagesDone.toFloat() / it.toFloat()).coerceIn(0f, 1f) }
}
