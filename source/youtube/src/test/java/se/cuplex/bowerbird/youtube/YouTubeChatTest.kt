package se.cuplex.bowerbird.youtube

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.ChatPart
import se.cuplex.bowerbird.model.ChatRole

class YouTubeChatTest {
    private val chat = YouTubeChat()

    private fun text(id: String, badges: String = "[]") = """{"addChatItemAction":{"item":
        {"liveChatTextMessageRenderer":{"id":"$id","authorExternalChannelId":"UC1",
        "authorName":{"simpleText":"Ann"},"authorBadges":$badges,
        "message":{"runs":[{"text":"hi"}]}}}}}"""

    private fun badge(content: String) = """[{"liveChatAuthorBadgeRenderer":{$content}}]"""

    private fun added(json: String) =
        (chat.events(JSONArray("[$json]")).single() as ChatEvent.Added).message

    @Test
    fun `channel emoji are pictures and ordinary emoji are text`() {
        val parts = chat.parts(
            JSONObject(
                """{"runs":[{"text":"hi "},{"emoji":{"emojiId":"\uD83E\uDDA2"}},
                {"emoji":{"emojiId":"UC1/x","shortcuts":[":_wave:"],"isCustomEmoji":true,
                "image":{"thumbnails":[{"url":"https://a/24"},{"url":"https://a/48"}]}}}]}""",
            ),
        )
        assertEquals(
            listOf(ChatPart("hi "), ChatPart("\uD83E\uDDA2"), ChatPart(":_wave:", "https://a/48")),
            parts,
        )
    }

    @Test
    fun `messages can be taken away one by one or by author`() {
        val events = chat.events(
            JSONArray(
                """[${text("m1")},{"removeChatItemAction":{"targetItemId":"m1"}},
                {"removeChatItemByAuthorAction":{"externalChannelId":"UC1"}},
                {"updateLiveChatPollAction":{}}]""",
            ),
        )
        assertEquals("m1", (events[0] as ChatEvent.Added).message.id)
        assertEquals(ChatEvent.Removed("m1"), events[1])
        assertEquals(ChatEvent.AuthorRemoved("UC1"), events[2])
        assertEquals(3, events.size)
    }

    @Test
    fun `badges tell who is speaking`() {
        assertEquals(ChatRole.VIEWER, added(text("a")).role)
        assertEquals(ChatRole.OWNER, added(text("a", badge(""""icon":{"iconType":"OWNER"}"""))).role)
        assertEquals(
            ChatRole.MODERATOR, added(text("a", badge(""""icon":{"iconType":"MODERATOR"}"""))).role,
        )
        assertEquals(ChatRole.MEMBER, added(text("a", badge(""""customThumbnail":{}"""))).role)
    }

    @Test
    fun `paid messages and new members are recognized`() {
        val paid = added(
            """{"addChatItemAction":{"item":{"liveChatPaidMessageRenderer":{"id":"p",
            "authorName":{"simpleText":"Bo"},"purchaseAmountText":{"simpleText":"${'$'}5.00"}}}}}""",
        )
        assertEquals("$5.00", paid.paidAmount)
        assertEquals("", paid.text)
        val member = added(
            """{"addChatItemAction":{"item":{"liveChatMembershipItemRenderer":{"id":"m",
            "authorName":{"simpleText":"Cy"},"headerPrimaryText":{"runs":[{"text":"Member for "},
            {"text":"6 months"}]},"message":{"runs":[{"text":"Hello"}]}}}}}""",
        )
        assertEquals("Member for 6 months. Hello", member.text)
        assertEquals(ChatRole.MEMBER, member.role)
    }

    @Test
    fun `replayed messages know their moment`() {
        val timed = chat.timed(
            JSONObject(
                """{"actions":[{"replayChatItemAction":{"videoOffsetTimeMsec":"1500",
                "actions":[${text("m1")}]}}]}""",
            ),
        ).single()
        assertEquals(1_500L, timed.offsetMs)
    }
}
