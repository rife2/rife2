/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples;

import org.junit.jupiter.api.Test;
import rife.engine.RequestMethod;
import rife.json.Json;
import rife.json.JsonObject;
import rife.test.MockConversation;
import rife.test.MockRequest;

import static org.junit.jupiter.api.Assertions.*;

public class HelloMcpTest {
    final HelloMcp site_ = new HelloMcp();
    final MockConversation conversation_ = new MockConversation(site_);

    private MockRequest request(String token, String tool, String arguments) {
        return new MockRequest().method(RequestMethod.POST)
            .header("Content-Type", "application/json")
            .header("MCP-Protocol-Version", "2025-11-25")
            .header("Authorization", "Bearer " + token)
            .body("{\"jsonrpc\": \"2.0\", \"id\": 1, \"method\": \"tools/call\", \"params\": {\"name\": \"" + tool + "\", \"arguments\": " + arguments + "}}");
    }

    private JsonObject call(String token, String tool, String arguments) {
        return Json.parseObject(conversation_.doRequest("/mcp", request(token, tool, arguments)).getText()).getObject("result");
    }

    private static String text(JsonObject result) {
        return result.getArray("content").getObject(0).getString("text");
    }

    @Test
    void verifyExpenses() {
        var first = site_.createToken("testUser1");
        var second = site_.createToken("testUser2");

        var added = call(first, "add_expense", "{\"day\": \"2026-12-24\", \"amount\": \"12.50\", \"what\": \"Lunch\"}");
        assertEquals("{\"amount\":\"12.50\",\"day\":\"2026-12-24\",\"id\":1,\"what\":\"Lunch\"}", new JsonObject(new java.util.TreeMap<>(added.getObject("structuredContent"))).toString());
        call(first, "add_expense", "{\"day\": \"2026-12-24\", \"amount\": \"0.10\", \"what\": \"Parking\"}");
        call(second, "add_expense", "{\"day\": \"2026-12-24\", \"amount\": \"99.00\", \"what\": \"Shoes\"}");

        assertEquals("12.60", call(first, "find_expenses", "{}").getObject("structuredContent").getString("total"));
        assertEquals("12.50", call(first, "find_expenses", "{\"text\": \"lunch\"}").getObject("structuredContent").getString("total"));
        assertEquals("99.00", call(second, "find_expenses", "{}").getObject("structuredContent").getString("total"));

        var refused = call(second, "remove_expense", "{\"id\": 1}");
        assertTrue(refused.getBoolean("isError"));
        assertEquals("There's no expense 1, find_expenses gives the ids.", text(refused));
        assertFalse(call(first, "remove_expense", "{\"id\": 1}").getBoolean("isError"));
        assertEquals("0.10", call(first, "find_expenses", "{}").getObject("structuredContent").getString("total"));
    }

    @Test
    void verifyMistakes() {
        var token = site_.createToken("testUser1");
        assertEquals("amount has to match the regular expression ^\\d{1,6}\\.\\d\\d$ (Like 12.50)", text(call(token, "add_expense", "{\"day\": \"2026-12-24\", \"amount\": \"12,5\", \"what\": \"Lunch\"}")));
        assertEquals("day isn't a valid date", text(call(token, "add_expense", "{\"day\": \"2026-02-30\", \"amount\": \"12.50\", \"what\": \"Lunch\"}")));
        assertEquals(401, conversation_.doRequest("/mcp", request("wrong", "find_expenses", "{}")).getStatus());
    }
}
