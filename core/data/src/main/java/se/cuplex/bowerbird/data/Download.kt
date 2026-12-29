package se.cuplex.bowerbird.data

import se.cuplex.bowerbird.model.Video

enum class DownloadState { WAITING, DONE, FAILED }

/** A video that is saved on the phone, or is going to be. */
data class Download(
    val video: Video,
    val state: DownloadState,
    /** The size of the finished file. */
    val bytes: Long?,
    val description: String,
    /** Why it failed. */
    val error: String?,
)
