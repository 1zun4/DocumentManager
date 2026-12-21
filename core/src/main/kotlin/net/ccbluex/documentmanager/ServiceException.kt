package net.ccbluex.documentmanager

import java.io.IOException

/** @agent claude-opus-5-5 */
public class ServiceException(
    public val service: String,
    public val status: Int?,
    message: String,
    cause: Throwable? = null,
) : IOException("$service: $message", cause) {
    public val isRejectedKey: Boolean
        get() = status == 401 || status == 403

    public val isOutOfCredit: Boolean
        get() =
            status == 402 ||
                message.orEmpty().contains("credit", ignoreCase = true) ||
                message.orEmpty().contains("quota", ignoreCase = true)

    public val isBusy: Boolean
        get() = status == 429 || status == 503 || status == 529
}
