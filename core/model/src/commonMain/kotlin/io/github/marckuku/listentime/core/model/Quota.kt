package io.github.marckuku.listentime.core.model

import kotlin.time.Instant

/** The listening time (听时) left on an account, as last reported by the server. */
class Quota(
    val remainingSeconds: Long,
    val newDevice: Boolean,
    val checkedAt: Instant,
) {
    init {
        if (remainingSeconds < 0) throw XmlyException("invalid_quota")
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is Quota &&
            remainingSeconds == other.remainingSeconds &&
            newDevice == other.newDevice &&
            checkedAt == other.checkedAt)

    override fun hashCode(): Int {
        var result = remainingSeconds.hashCode()
        result = 31 * result + newDevice.hashCode()
        result = 31 * result + checkedAt.hashCode()
        return result
    }
}