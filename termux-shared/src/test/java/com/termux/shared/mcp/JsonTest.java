package com.termux.shared.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 协议层手写 JSON 的回归测试：序列化、解析、类型读取与坏输入。 */
public class JsonTest {

    @Test
    public void quote_escapesSpecialCharacters() {
        String s = "he said \"hi\"\n\t\\ \b\f\r \u0001 中文";
        assertEquals("\"he said \\\"hi\\\"\\n\\t\\\\ \\b\\f\\r \\u0001 中文\"", Json.quote(s));
    }

    @Test
    public void obj_and_arr_roundTrip() {
        String json = Json.obj("a", 1, "b", "x\"y", "c", true,
            "d", new Json.Raw(Json.arr(1, "two", new Json.Raw(Json.obj("k", "v")))));
        assertEquals("{\"a\":1,\"b\":\"x\\\"y\",\"c\":true,\"d\":[1,\"two\",{\"k\":\"v\"}]}", json);

        Map<String, Object> m = Json.asObject(Json.parse(json));
        assertEquals(1L, m.get("a"));
        assertEquals("x\"y", m.get("b"));
        assertEquals(Boolean.TRUE, m.get("c"));
        List<?> arr = (List<?>) m.get("d");
        assertEquals(3, arr.size());
        assertEquals("two", arr.get(1));
        assertEquals("v", ((Map<?, ?>) arr.get(2)).get("k"));
    }

    @Test
    public void parse_handlesAllValueTypes() {
        Map<String, Object> m = Json.asObject(Json.parse(
            "{\"i\": -42, \"f\": 1.5, \"e\": 2e3, \"t\": true, \"f2\": false, \"n\": null,"
                + " \"s\": \"\\u4e2d\\u6587\\uD83D\\uDE00\", \"arr\": [1, [2, 3], {}]}"));
        assertEquals(-42L, m.get("i"));
        assertEquals(1.5, (Double) m.get("f"), 0.0);
        assertEquals(2000.0, (Double) m.get("e"), 0.0);
        assertEquals(Boolean.TRUE, m.get("t"));
        assertEquals(Boolean.FALSE, m.get("f2"));
        assertNull(m.get("n"));
        assertEquals("中文\uD83D\uDE00", m.get("s"));
        List<?> arr = (List<?>) m.get("arr");
        assertEquals(3, arr.size());
        assertEquals(1L, arr.get(0));
        assertEquals(2L, ((List<?>) arr.get(1)).get(0));
    }

    @Test
    public void parse_emptyObjectAndArray() {
        assertTrue(Json.asObject(Json.parse("{}")).isEmpty());
        assertTrue(((List<?>) Json.parse("[]")).isEmpty());
        assertTrue(((List<?>) Json.parse(" [ ] ")).isEmpty());
    }

    @Test
    public void parse_rejectsTrailingGarbage() {
        try {
            Json.parse("{\"a\":1} xyz");
            fail("应当抛出 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void parse_rejectsBadNumber() {
        try {
            Json.parse("{\"a\":1.2.3}");
            fail("应当抛出 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            Json.parse("{\"a\":+}");
            fail("应当抛出 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void accessors_coerceAndFallback() {
        Map<String, Object> m = Json.asObject(Json.parse(
            "{\"n\": 7, \"snum\":\"12\", \"d\": 0.9, \"sbool\":\"true\", \"bad\":\"x\"}"));
        assertEquals(7L, Json.num(m, "n", 0));
        assertEquals(12L, Json.num(m, "snum", 0));
        assertEquals(5L, Json.num(m, "missing", 5));
        assertEquals(5L, Json.num(m, "bad", 5));
        assertEquals(0.9, Json.dbl(m, "d", 0), 0.0);
        assertEquals(2.5, Json.dbl(m, "missing", 2.5), 0.0);
        assertTrue(Json.bool(m, "sbool", false));
        assertFalse(Json.bool(m, "missing", false));
        assertEquals("def", Json.str(m, "missing", "def"));
        assertEquals("7", Json.str(m, "n", ""));
        assertTrue(Json.asObject("not a map").isEmpty());
        assertTrue(Json.asObject(null).isEmpty());
        assertEquals("def", Json.str(null, "a", "def"));
    }

    @Test
    public void value_serializesMapAndList() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", java.util.Arrays.asList("x", 2));
        m.put("c", null);
        assertEquals("{\"a\":1,\"b\":[\"x\",2],\"c\":null}", Json.value(m));
    }
}