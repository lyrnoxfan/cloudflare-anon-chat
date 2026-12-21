package com.lyrnox.qingliao.core.network

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config

/** 2.0 ApiParser 契约测试（DATA-CONTRACT §1.5 / §2）。Robolectric 提供真实 org.json。 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApiParserContractTest {

    private fun assertParseError(block: () -> Unit) {
        try {
            block()
            fail("应抛出 ApiException(PARSE)")
        } catch (e: ApiException) {
            assertEquals(ApiErrorKind.PARSE, e.kind)
            assertEquals(0, e.status)
        }
    }

    @Test
    fun parseMessage_fullFieldsAndClientIdSnakeCase() {
        val m = ApiParser.parseMessage(
            JSONObject()
                .put("id", "m1")
                .put("client_id", "c-1")
                .put("clientId", "c-2")
                .put("nickname", "小明")
                .put("authorId", "s1")
                .put("author", "s2")
                .put("kind", "image")
                .put("text", "hi")
                .put("mine", true)
                .put("created", 123L)
                .put("deleted", 1)
                .put("filename", "a.png")
                .put("mime", "image/png")
                .put("size", 99L)
                .put("duration", 2.5)
        )
        assertEquals("m1", m.id)
        assertEquals("c-1", m.clientId)
        assertEquals("小明", m.nickname)
        assertEquals("s1", m.authorId)
        assertEquals("image", m.kind)
        assertEquals("hi", m.text)
        assertTrue(m.mine)
        assertEquals(123L, m.created)
        assertTrue(m.deleted)
        assertEquals("a.png", m.filename)
        assertEquals("image/png", m.mime)
        assertEquals(99L, m.size)
        assertEquals(2.5, m.duration, 0.0)
    }

    @Test
    fun parseMessage_fallbacksForNullsAndMissingFields() {
        val m = ApiParser.parseMessage(
            JSONObject()
                .put("id", "m2")
                .put("clientId", "camel")
                .put("author", "author-fallback")
                .put("text", JSONObject.NULL)
                .put("filename", JSONObject.NULL)
                .put("mime", JSONObject.NULL)
                .put("duration", JSONObject.NULL)
                .put("deleted", JSONObject.NULL)
                .put("kind", "sticker")
                .put("client_id", JSONObject.NULL)
        )
        assertEquals("camel", m.clientId)
        assertEquals("author-fallback", m.authorId)
        assertEquals("", m.text)
        assertEquals("", m.filename)
        assertEquals("", m.mime)
        assertEquals(0.0, m.duration, 0.0)
        assertFalse(m.deleted)
        assertEquals("text", m.kind)
    }

    @Test
    fun parseMessage_deletedAcceptsBoolNumberAndString() {
        assertTrue(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", true)).deleted)
        assertFalse(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", false)).deleted)
        assertTrue(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", 1)).deleted)
        assertFalse(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", 0)).deleted)
        assertTrue(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", "1")).deleted)
        assertTrue(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", "TRUE")).deleted)
        assertFalse(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", "false")).deleted)
        assertFalse(ApiParser.parseMessage(JSONObject().put("id", "a").put("deleted", "0")).deleted)
    }

    @Test
    fun parseMessage_durationNonFiniteOrBadStringBecomesZero() {
        assertEquals(0.0, ApiParser.parseMessage(JSONObject().put("id", "a").put("duration", "NaN")).duration, 0.0)
        assertEquals(0.0, ApiParser.parseMessage(JSONObject().put("id", "a").put("duration", "Infinity")).duration, 0.0)
        assertEquals(0.0, ApiParser.parseMessage(JSONObject().put("id", "a").put("duration", "abc")).duration, 0.0)
        assertEquals(1.25, ApiParser.parseMessage(JSONObject().put("id", "a").put("duration", "1.25")).duration, 0.0)
    }

    @Test
    fun parseMessage_invalidIdOrWrongFieldTypeThrowsParse() {
        assertParseError { ApiParser.parseMessage(JSONObject()) }
        assertParseError { ApiParser.parseMessage(JSONObject().put("id", "")) }
        assertParseError { ApiParser.parseMessage(JSONObject().put("id", 123)) }
        assertParseError { ApiParser.parseMessage(JSONObject().put("id", "a").put("text", 123)) }
        assertParseError { ApiParser.parseMessage(JSONObject().put("id", "a").put("nickname", JSONArray())) }
        assertParseError { ApiParser.parseMessage(JSONObject().put("id", "a").put("created", true)) }
        assertParseError { ApiParser.parseMessage(JSONObject().put("id", "a").put("client_id", 5)) }
    }

    @Test
    fun parseHistoryPage_keepsOpaqueNextAndDedupesNullNext() {
        val page = ApiParser.parseHistoryPage(
            JSONObject()
                .put("messages", JSONArray().put(JSONObject().put("id", "a")).put(JSONObject().put("id", "b")))
                .put("next", "YWJj=")
        )
        assertEquals(listOf("a", "b"), page.messages.map { it.id })
        assertEquals("YWJj=", page.next)

        assertNull(ApiParser.parseHistoryPage(JSONObject().put("messages", JSONArray())).next)
        assertNull(ApiParser.parseHistoryPage(JSONObject().put("messages", JSONArray()).put("next", JSONObject.NULL)).next)
        assertNull(ApiParser.parseHistoryPage(JSONObject().put("messages", JSONArray()).put("next", "   ")).next)
        assertTrue(ApiParser.parseHistoryPage(JSONObject()).messages.isEmpty())
        assertParseError { ApiParser.parseHistoryPage(JSONObject().put("messages", JSONArray().put("not-object"))) }
        assertParseError { ApiParser.parseHistoryPage(JSONObject().put("messages", JSONArray()).put("next", 5)) }
    }

    @Test
    fun parseSessionAndRoom() {
        val s = ApiParser.parseSession(JSONObject().put("id", "sid").put("nickname", "n").put("expires", 9L))
        assertEquals("sid", s.id)
        assertEquals("n", s.nickname)
        assertEquals(9L, s.expires)
        assertParseError { ApiParser.parseSession(JSONObject().put("id", "")) }
        assertParseError { ApiParser.parseSession(JSONObject().put("id", JSONObject.NULL)) }

        val r = ApiParser.parseRoom(JSONObject().put("id", "r1").put("name", "房"), fallbackId = "fb")
        assertEquals("r1", r.id)
        assertEquals("房", r.name)
        assertEquals("private", r.kind)
        assertEquals("fb", ApiParser.parseRoom(JSONObject().put("name", "x"), fallbackId = "fb").id)
        assertParseError { ApiParser.parseRoom(JSONObject()) }
    }

    @Test
    fun parseSearchHits_mapsSnippetFallbackAndUnknownKind() {
        val hits = ApiParser.parseSearchHits(
            JSONObject().put(
                "results",
                JSONArray()
                    .put(JSONObject().put("id", "h1").put("author", "a1").put("snippet", "片段").put("kind", "weird"))
                    .put(JSONObject().put("id", "h2").put("text", "回退").put("created", 5))
            )
        )
        assertEquals(2, hits.size)
        assertEquals("a1", hits[0].authorId)
        assertEquals("片段", hits[0].snippet)
        assertEquals("text", hits[0].kind)
        assertEquals("回退", hits[1].snippet)
        assertEquals(5L, hits[1].created)
        assertParseError {
            ApiParser.parseSearchHits(JSONObject().put("results", JSONArray().put(JSONObject().put("id", ""))))
        }
    }

    @Test
    fun parseUploadTicket_requiresIdAndUrl() {
        val t = ApiParser.parseUploadTicket(
            JSONObject().put("id", "u1").put("url", "https://x/u").put("mime", "image/png").put("expires", 10L)
        )
        assertEquals("u1", t.id)
        assertEquals("https://x/u", t.url)
        assertEquals(10L, t.expires)
        assertParseError { ApiParser.parseUploadTicket(JSONObject().put("id", "u1")) }
        assertParseError { ApiParser.parseUploadTicket(JSONObject().put("url", "/u")) }
    }

    @Test
    fun socketEvent_parsesAllKnownFramesAndIgnoresUnknown() {
        assertEquals(ChatSocketEvent.Ready, ApiParser.socketEvent("""{"type":"ready","livePeer":1}"""))
        assertEquals(ChatSocketEvent.Pong, ApiParser.socketEvent("""{"type":"pong"}"""))
        assertEquals(ChatSocketEvent.Deleted("m1"), ApiParser.socketEvent("""{"type":"deleted","id":"m1"}"""))
        assertEquals(ChatSocketEvent.Typing("s1", "小明"), ApiParser.socketEvent("""{"type":"typing","id":"s1","nickname":"小明"}"""))

        val msg = ApiParser.socketEvent("""{"type":"message","message":{"id":"m9","text":"hi"}}""")
        assertTrue(msg is ChatSocketEvent.Message)
        assertEquals("m9", (msg as ChatSocketEvent.Message).message.id)

        val presence = ApiParser.socketEvent(
            """{"type":"presence","members":[{"id":"a","nickname":"A"},{"id":"","nickname":""}],"count":1}"""
        )
        assertTrue(presence is ChatSocketEvent.Presence)
        assertEquals(1, (presence as ChatSocketEvent.Presence).members.size)
        assertEquals(1, presence.count)

        // count 小于 members 时以 members.size 为准
        val p2 = ApiParser.parsePresence(
            JSONObject().put("members", JSONArray().put(JSONObject().put("id", "a")).put(JSONObject().put("id", "b"))).put("count", 0)
        )
        assertEquals(2, p2.count)
    }

    @Test
    fun socketEvent_ignoresMalformedUnknownAndMissingFields() {
        assertNull(ApiParser.socketEvent("not json"))
        assertNull(ApiParser.socketEvent("""{"type":"unknown","x":1}"""))
        assertNull(ApiParser.socketEvent("""{"x":1}"""))
        assertNull(ApiParser.socketEvent("""{"type":"deleted","id":""}"""))
        assertNull(ApiParser.socketEvent("""{"type":"message"}"""))
        assertNull(ApiParser.socketEvent("""{"type":"message","message":{"id":""}}"""))
        assertNull(ApiParser.socketEvent("""{"type":"presence","members":"bad"}"""))
    }

    @Test
    fun apiException_errorKindsAndRetryable() {
        val retryable = listOf(
            ApiErrorKind.NETWORK, ApiErrorKind.TIMEOUT, ApiErrorKind.SERVER, ApiErrorKind.RATE_LIMITED
        )
        for (kind in ApiErrorKind.values()) {
            val ex = ApiException(500, "x", kind)
            assertEquals(kind in retryable, ex.retryable)
        }
        val e = ApiException(403, "房间授权已过期", ApiErrorKind.FORBIDDEN)
        assertTrue(e.isRoomAuthExpired)
        assertFalse(e.isSessionExpired)
        assertFalse(ApiException(403, "只能删除自己发送的消息", ApiErrorKind.FORBIDDEN).isRoomAuthExpired)
        assertTrue(ApiException(401, "x", ApiErrorKind.UNAUTHORIZED).isSessionExpired)
        assertEquals("x", ApiParser.optErrorMessage(JSONObject().put("error", "x")))
        assertEquals("", ApiParser.optErrorMessage(JSONObject().put("error", 5)))
    }
}
