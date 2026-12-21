package com.lyrnox.qingliao

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config

/**
 * 1.3.3 基线 Api 解析测试。
 * QingliaoApi.toMessage 是私有方法；此处通过反射直接验证 wire JSON → ChatMessage 的字段映射。
 * 2.0 新解析契约见 ApiParserContractTest。
 */
@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApiParsingBaselineTest {

    private lateinit var api: QingliaoApi
    private lateinit var toMessage: java.lang.reflect.Method

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("qingliao_auth", Context.MODE_PRIVATE).edit().clear().commit()
        api = QingliaoApi(ctx)
        toMessage = QingliaoApi::class.java.getDeclaredMethod("toMessage", JSONObject::class.java)
        toMessage.isAccessible = true
    }

    private fun parse(json: JSONObject): ChatMessage =
        toMessage.invoke(api, json) as ChatMessage

    @Test
    fun parse_fullMessage() {
        val json = JSONObject()
            .put("id", "m1")
            .put("nickname", "小明")
            .put("authorId", "sess-1")
            .put("kind", "image")
            .put("text", "hello")
            .put("mine", true)
            .put("created", 1700000000123L)
            .put("deleted", false)
            .put("filename", "a.png")
            .put("mime", "image/png")
            .put("size", 2048L)
            .put("duration", 1.5)
        val m = parse(json)
        assertEquals("m1", m.id)
        assertEquals("小明", m.nickname)
        assertEquals("sess-1", m.authorId)
        assertEquals("image", m.kind)
        assertEquals("hello", m.text)
        assertTrue(m.mine)
        assertEquals(1700000000123L, m.created)
        assertFalse(m.deleted)
        assertEquals("a.png", m.filename)
        assertEquals("image/png", m.mime)
        assertEquals(2048L, m.size)
        assertEquals(1.5, m.duration, 0.0)
    }

    @Test
    fun parse_authorFallbackAndDefaults() {
        val json = JSONObject().put("id", "m2").put("author", "sess-2")
        val m = parse(json)
        assertEquals("m2", m.id)
        assertEquals("sess-2", m.authorId)
        assertEquals("text", m.kind)
        assertEquals("", m.text)
        assertEquals("", m.nickname)
        assertFalse(m.mine)
        assertEquals(0L, m.created)
        assertFalse(m.deleted)
        assertEquals("", m.filename)
        assertEquals("", m.mime)
        assertEquals(0L, m.size)
        assertEquals(0.0, m.duration, 0.0)
    }

    @Test
    fun parse_deletedAcceptsIntAndBoolean() {
        assertTrue(parse(JSONObject().put("id", "a").put("deleted", 1)).deleted)
        assertFalse(parse(JSONObject().put("id", "a").put("deleted", 0)).deleted)
        assertTrue(parse(JSONObject().put("id", "a").put("deleted", true)).deleted)
        assertFalse(parse(JSONObject().put("id", "a").put("deleted", false)).deleted)
    }

    @Test
    fun parse_mineDefaultsFalseAndUsesBoolean() {
        assertFalse(parse(JSONObject().put("id", "a")).mine)
        // Android org.json optBoolean 会把字符串 "true" 解析为 true
        assertTrue(parse(JSONObject().put("id", "a").put("mine", "true")).mine)
        assertFalse(parse(JSONObject().put("id", "a").put("mine", "yes")).mine)
        assertTrue(parse(JSONObject().put("id", "a").put("mine", true)).mine)
    }

    @Test
    fun parse_durationNonNumericFallsBackToZero() {
        assertEquals(0.0, parse(JSONObject().put("id", "a").put("duration", "abc")).duration, 0.0)
        assertEquals(2.0, parse(JSONObject().put("id", "a").put("duration", "2.0")).duration, 0.0)
    }

    @Test
    fun parse_missingNumericFieldsFallBackToZero() {
        val m = parse(JSONObject().put("id", "a").put("created", "not-a-number").put("size", "x"))
        assertEquals(0L, m.created)
        assertEquals(0L, m.size)
    }

    @Test
    fun baselineQuirk_nullStringsBecomeLiteralNull() {
        // 1.3.3 使用 optString(key, "")，JSONObject.NULL 会被转成 "null"。
        // 2.0 契约要求 null → 空串，由 ApiParserContractTest 断言新实现。
        val m = parse(JSONObject().put("id", "a").put("text", JSONObject.NULL).put("filename", JSONObject.NULL))
        assertEquals("null", m.text)
        assertEquals("null", m.filename)
    }
}
