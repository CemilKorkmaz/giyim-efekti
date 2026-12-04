package com.cemil.tshirtlab.core

/**
 * Progress of a long running on-device job. Rendered directly by the UI, so every stage must be
 * informative enough for the user to understand what the phone is doing right now.
 */
sealed interface WorkProgress {
    data class Preparing(val message: String) : WorkProgress
    data class Running(
        val stage: String,
        val fraction: Float,
        val detail: String = "",
    ) : WorkProgress

    data class Done(val millis: Long) : WorkProgress
}

/** Raised for problems the user can act on (missing model file, unsupported photo, ...). */
class TShirtLabException(message: String, cause: Throwable? = null) : Exception(message, cause)
