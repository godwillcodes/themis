package codes.godwill.themis.core.digest

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JsonAndPromptTest {
    @Test
    fun `render is compact, keeps key order and escapes what it must`() {
        val v = Json.obj("b" to Json.str("q\"\\\n\r\t\u0001\u2028é"), "a" to JsonValue.Arr(listOf(Json.num(-3), JsonValue.Bool(true), JsonValue.Null)), "c" to Json.obj())
        val s = Json.render(v)
        assertEquals("{\"b\":\"q\\\"\\\\\\n\\r\\t\\u0001\\u2028é\",\"a\":[-3,true,null],\"c\":{}}", s)
        assertEquals(v, Json.parse(s))
    }

    @Test
    fun `parse accepts plain JSON`() {
        val v = Json.parse(" {\"a\" : [ 0, -1.5e+3, 2E-2, \"\\u00e9\\/\\b\\f\" ], \"b\": {}, \"c\": [] } ")
        val a = (v as JsonValue.Obj).fields.getValue("a") as JsonValue.Arr
        assertEquals(listOf("0", "-1.5e+3", "2E-2"), a.items.take(3).map { (it as JsonValue.Num).text })
        assertEquals("é/\b\u000c", (a.items[3] as JsonValue.Str).value)
    }

    @Test
    fun `parse is strict`() {
        val bad = listOf(
            "", " ", "{", "[1,]", "{\"a\":1,}", "{'a':1}", "{a:1}", "01", "-", "1.", ".5", "1e", "NaN", "Infinity", "+1",
            "\"\\x\"", "\"\\u12\"", "\"\\u12G4\"", "\"a\nb\"", "\"open", "[1 2]", "{\"a\" 1}", "{\"a\":1 \"b\":2}", "tru", "nul",
            "{\"a\":1}{}", "// x\n{}", "{\"a\":1,\"a\":2}", "[".repeat(Json.MAX_DEPTH + 1) + "]".repeat(Json.MAX_DEPTH + 1), "\u00a0{}", "[1]x",
        )
        for ((i, s) in bad.withIndex()) assertFailsWith<JsonError>("case $i") { Json.parse(s) }
        Json.parse("[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH))
        assertFailsWith<JsonError> { Json.parse(" ".repeat(Json.MAX_CHARS + 1)) }
        assertEquals("too_long", assertFailsWith<JsonError> { Json.parse("1" + " ".repeat(Json.MAX_CHARS)) }.reason)
        assertEquals("bad_number", assertFailsWith<JsonError> { Json.parse("01") }.reason)
        assertEquals("bad_number", assertFailsWith<JsonError> { Json.parse("[-01]") }.reason)
        assertEquals("duplicate_key", assertFailsWith<JsonError> { Json.parse("{\"a\":1,\"a\":1}") }.reason)
    }

    @Test
    fun `the prompt observes, forbids advice and figures, and names the reply shape`() {
        val s = DigestPrompt.SYSTEM
        for (must in listOf(
            "Observe and ask questions", "never recommend", "Never write a figure", "no digits", "no Roman numerals", "no currency words or signs",
            "{total.food}", "{up.fees}", "{M1}", "\"observations\"", "JSON only", "never a letter or another placeholder",
            "You may say how much went to any category, by placeholder; never advise about it or name a product, lender or bookmaker.",
            "Never use these words of advice", "Never use these words of financial products, lending or betting",
        )) {
            assertTrue(s.contains(must), "the prompt says: $must")
        }
        assertFalse(Regex("\\d").containsMatchIn(s.replace(Regex("\\{[A-Za-z0-9_.]+\\}|\\b[MP]\\d\\b"), "")), "the prompt itself writes no figure")
    }

    @Test
    fun `the prompt describes both kinds of amount key exactly`() {
        val s = DigestPrompt.SYSTEM
        for (must in listOf(
            "Keys starting with up. or above_avg. are rises", "keys starting with down. or below_avg. are falls",
            "only the size of the change, with no sign", "to match the key", "keep a rise and a fall in separate observations",
            "keys starting with total. or fees., and headline keys ending in .amount", "is a plain amount, never negative",
        )) assertTrue(s.contains(must), "the prompt says: $must")
        // The prefixes the prompt names are the ones the payload and the checker use.
        for (prefix in DigestRules.RISE_PREFIXES + DigestRules.FALL_PREFIXES) assertTrue(s.contains("$prefix."), prefix)
    }

    @Test
    fun `an object and an array hold their own copies, and a number is always valid`() {
        val source = linkedMapOf<String, JsonValue>("a" to Json.str("x"))
        val o = JsonValue.Obj(source)
        source["b"] = Json.str("leak")
        source.remove("a")
        assertEquals(listOf("a"), o.fields.keys.toList())
        assertEquals("{\"a\":\"x\"}", Json.render(o))
        @Suppress("UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> { (o.fields as MutableMap<String, JsonValue>)["b"] = Json.str("leak") }
        val items = arrayListOf<JsonValue>(Json.num(1))
        val a = JsonValue.Arr(items)
        items += Json.str("leak")
        assertEquals("[1]", Json.render(a))
        @Suppress("UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> { (a.items as MutableList<JsonValue>).add(Json.str("leak")) }
        // A payload's JSON cannot be changed after it is built.
        val p = DigestFixture.payload()
        val before = p.toJson()
        @Suppress("UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> { (p.json.fields as MutableMap<String, JsonValue>)["leak"] = Json.str("x") }
        assertEquals(before, p.toJson())

        for (bad in listOf("", "1;alert", "\"x\"", "01", "1.", "NaN", "1e", " 1", "--1")) assertFailsWith<IllegalArgumentException>(bad) { JsonValue.Num(bad) }
        for (ok in listOf("0", "-1", "1.5", "-1.5e+3", "2E-2")) assertEquals(ok, JsonValue.Num(ok).text)
        assertEquals(JsonValue.Num("12"), Json.num(12))
    }

    @Test
    fun `the request body is neutral JSON holding the prompt and the exact payload`() {
        val p = DigestFixture.payload()
        val body = Json.parse(DigestPrompt.requestBody(p)) as JsonValue.Obj
        assertEquals(listOf("system", "user"), body.fields.keys.toList())
        assertEquals(DigestPrompt.SYSTEM, (body.fields.getValue("system") as JsonValue.Str).value)
        val user = (body.fields.getValue("user") as JsonValue.Str).value
        assertEquals(p.toJson(), user.substringAfter("\n"))
        assertFalse(Regex("\\d").containsMatchIn(user.substringBefore("\n")))
    }
}
