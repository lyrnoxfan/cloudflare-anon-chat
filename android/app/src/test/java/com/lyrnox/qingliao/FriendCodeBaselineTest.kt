package com.lyrnox.qingliao

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config
import java.util.Base64

/**
 * 1.3.3 基线好友码测试：锁定 QLF1. 编码逐字节一致与解析容错。
 * 依赖 android.util.Base64 / org.json，因此使用 Robolectric 提供真实 Android 实现。
 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FriendCodeBaselineTest {

    private fun code(json: String): String =
        "QLF1." + Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(Charsets.UTF_8))

    private fun assertInvalid(text: String) {
        try {
            FriendCode.parse(text)
            fail("应当抛出 IllegalArgumentException: $text")
        } catch (e: IllegalArgumentException) {
            assertEquals("好友码无效", e.message)
        }
    }

    @Test
    fun encode_matchesGoldenSample_unicodeName() {
        val expected = "QLF1.eyJ2IjoxLCJyIjoiMTIzNDU2Nzg5MCIsIm4iOiLlsI_mmI4iLCJwIjoiUGFzc3cwcmQhLXNlY3JldCJ9"
        assertEquals(expected, FriendCode.encode("1234567890", "小明", "Passw0rd!-secret"))
    }

    @Test
    fun encode_matchesGoldenSample_ascii() {
        val expected = "QLF1.eyJ2IjoxLCJyIjoicm9vbS1hYmMiLCJuIjoiQWxpY2UiLCJwIjoicEBzcyJ9"
        assertEquals(expected, FriendCode.encode("room-abc", "Alice", "p@ss"))
    }

    @Test
    fun encode_matchesGoldenSample_roomNameWithSuffix() {
        val expected = "QLF1.eyJ2IjoxLCJyIjoicjEiLCJuIjoi5bCP57qiIOeahOWlveWPi-aIvyIsInAiOiJhYmNkZWZnaGlqa2xtbm9wIn0"
        assertEquals(expected, FriendCode.encode("r1", "小红 的好友房", "abcdefghijklmnop"))
    }

    @Test
    fun parse_plainGoldenSample() {
        val p = FriendCode.parse("QLF1.eyJ2IjoxLCJyIjoiMTIzNDU2Nzg5MCIsIm4iOiLlsI_mmI4iLCJwIjoiUGFzc3cwcmQhLXNlY3JldCJ9")
        assertEquals(FriendCode.Parsed("1234567890", "小明", "Passw0rd!-secret"), p)
    }

    @Test
    fun parse_unicodeRoundTrip() {
        val original = FriendCode.Parsed("room-😀-1", "小红🌙 的好友房", "p@ss-口令-🔑")
        // roomId 正则不允许 emoji，改用合法 roomId；名称/口令允许 Unicode。
        val parsed = FriendCode.parse(FriendCode.encode("room-1", "小红🌙 的好友房", "p@ss-口令-🔑"))
        assertEquals(FriendCode.Parsed("room-1", "小红🌙 的好友房", "p@ss-口令-🔑"), parsed)
        assertEquals(original.name, parsed.name)
    }

    @Test
    fun parse_embeddedInSurroundingText() {
        val c = FriendCode.encode("room-9", "阿强", "secret-password")
        assertEquals(
            FriendCode.Parsed("room-9", "阿强", "secret-password"),
            FriendCode.parse("快加我好友！$c 谢谢～")
        )
    }

    @Test
    fun parse_acceptsStringVersion() {
        val c = code("""{"v":"1","r":"r1","n":"A","p":"B"}""")
        assertEquals(FriendCode.Parsed("r1", "A", "B"), FriendCode.parse(c))
    }

    @Test
    fun parse_skipsInvalidFragmentAndFindsNextValid() {
        val good = FriendCode.encode("room-2", "Bob", "password")
        val text = "QLF1.${"not-valid-base64"}.QLF1.bad $good"
        assertEquals(FriendCode.Parsed("room-2", "Bob", "password"), FriendCode.parse(text))
    }

    @Test
    fun parse_rejectsMissingPrefixAndEmptyCode() {
        assertInvalid("")
        assertInvalid("hello world")
        assertInvalid("QLF1.")
        assertInvalid("QLF1.!!!")
    }

    @Test
    fun parse_rejectsInvalidBase64() {
        assertInvalid("QLF1.@@@")
        assertInvalid("QLF1.A")
    }

    @Test
    fun parse_rejectsWrongVersionAndTypes() {
        assertInvalid(code("""{"v":2,"r":"r1","n":"A","p":"B"}"""))
        assertInvalid(code("""{"v":"2","r":"r1","n":"A","p":"B"}"""))
        assertInvalid(code("""{"r":"r1","n":"A","p":"B"}"""))
        assertInvalid(code("""{"v":true,"r":"r1","n":"A","p":"B"}"""))
    }

    @Test
    fun parse_rejectsBadRoomId() {
        assertInvalid(code("""{"v":1,"r":"","n":"A","p":"B"}"""))
        assertInvalid(code("""{"v":1,"r":"bad id","n":"A","p":"B"}"""))
        assertInvalid(code("""{"v":1,"r":"bad_id","n":"A","p":"B"}"""))
        assertInvalid(code("""{"v":1,"r":"${"a".repeat(81)}","n":"A","p":"B"}"""))
        assertInvalid(code("""{"v":1,"r":123,"n":"A","p":"B"}"""))
    }

    @Test
    fun parse_rejectsBadNameAndPassword() {
        assertInvalid(code("""{"v":1,"r":"r1","n":"","p":"B"}"""))
        assertInvalid(code("""{"v":1,"r":"r1","n":"${"a".repeat(81)}","p":"B"}"""))
        assertInvalid(code("""{"v":1,"r":"r1","n":"A","p":""}"""))
        assertInvalid(code("""{"v":1,"r":"r1","n":"A","p":"${"a".repeat(129)}"}"""))
        assertInvalid(code("""{"v":1,"r":"r1","n":null,"p":"B"}"""))
        assertInvalid(code("""{"v":1,"r":"r1","n":"A","p":123}"""))
        assertInvalid(code("""{"v":1,"r":"r1","n":"A"}"""))
    }

    @Test
    fun parse_acceptsBoundaryLengths() {
        val maxRoom = "a".repeat(80)
        val maxName = "n".repeat(80)
        val maxPw = "p".repeat(128)
        val parsed = FriendCode.parse(FriendCode.encode(maxRoom, maxName, maxPw))
        assertEquals(FriendCode.Parsed(maxRoom, maxName, maxPw), parsed)
        assertEquals("a", FriendCode.parse(FriendCode.encode("a", "n", "p")).roomId)
    }
}
