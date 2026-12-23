package net.ccbluex.documentmanager

import java.io.IOException

/** @agent claude-opus-5-6 */
public enum class Refusal {
    DUPLICATE,
    TOO_LARGE,
    NOT_ALLOWED,
    FULL,
    ADDRESS,
    OTHER;

    public companion object {
        public fun of(status: Int?): Refusal? =
            when (status) {
                400,
                415,
                422 -> OTHER
                403 -> NOT_ALLOWED
                413 -> TOO_LARGE
                507 -> FULL
                else -> null
            }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public open class ServiceException(
    public val service: String,
    public val status: Int?,
    message: String,
    cause: Throwable? = null,
    public val refusal: Refusal? = null,
) : IOException("$service: $message", cause) {
    public val isRejectedKey: Boolean
        get() = refusal == null && (status == 401 || status == 403)

    public val isOutOfCredit: Boolean
        get() =
            status == 402 ||
                message.orEmpty().contains("credit", ignoreCase = true) ||
                message.orEmpty().contains("quota", ignoreCase = true)

    public val isUnanswered: Boolean
        get() = status == null && refusal == null && this !is StillWorkingException

    public val isBusy: Boolean
        get() = status == 429 || status == 503 || status == 529

    public val isRefused: Boolean
        get() = status in 400..499 && status != 408 && !isBusy
}

/** @agent claude-opus-5-6 */
public class StillWorkingException(service: String) : ServiceException(service, null, "Still working on the last file")
