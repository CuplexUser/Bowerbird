package se.cuplex.bowerbird.youtube.account

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import se.cuplex.bowerbird.model.Channel
import java.io.InputStream

/** The file that NewPipe and PipePipe export subscriptions to. */
object NewPipeFile {
    private val CHANNEL = Regex("UC[\\w-]{22}")

    /** The YouTube channels in it, because these apps have other sites too. */
    fun subscriptions(input: InputStream): List<Channel> =
        JsonParser.`object`().from(input).getArray("subscriptions").orEmpty()
            .filterIsInstance<JsonObject>()
            .mapNotNull { entry ->
                val id = CHANNEL.find(entry.getString("url").orEmpty())?.value
                id?.let { Channel("yt:$it", entry.getString("name").orEmpty()) }
            }
            .distinctBy { it.id }
}
