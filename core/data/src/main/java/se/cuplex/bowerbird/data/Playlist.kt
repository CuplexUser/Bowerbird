package se.cuplex.bowerbird.data

import se.cuplex.bowerbird.model.Video

data class Playlist(
    val id: Long,
    val name: String,
    val count: Int,
    /** The picture of its first video. */
    val thumbnailUrl: String?,
)

/** A playlist from the user's account elsewhere. */
class ForeignPlaylist(val id: String, val name: String, val videos: List<Video>)
