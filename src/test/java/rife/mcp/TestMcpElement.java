/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.mcp;

import org.junit.jupiter.api.Test;
import rife.authentication.credentialsmanagers.RoleUserAttributes;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.elements.AuthConfig;
import rife.authentication.elements.TokenAuthenticated;
import rife.authentication.sessionvalidators.MemorySessionValidator;
import rife.authentication.tokenmanagers.MemoryTokens;
import rife.engine.Context;
import rife.engine.RequestMethod;
import rife.engine.Router;
import rife.engine.Site;
import rife.engine.TestServerRunner;
import rife.engine.TestTomcatRunner;
import rife.json.Json;
import rife.json.JsonObject;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rife.test.MockResponse;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

public class TestMcpElement {
    private static final String VERSION = "2026-07-28";

    private volatile CountDownLatch cancelled_ = new CountDownLatch(1);

    private McpServer server() {
        return new McpServer("shop", "1")
            .tool("greet", t -> t
                .input(Json.parseObject("{\"type\": \"object\", \"required\": [\"name\"], \"properties\": {\"name\": {\"type\": \"string\"}}}"))
                .handler(call -> McpResult.text("Hello " + call.arguments().getString("name") + " at " + McpElement.context(call).header("Host"))))
            .tool("work", t -> t.handler(call -> {
                call.progress(1, 2, "halfway");
                call.log(McpLogLevel.INFO, "work", "line 1\nline 2");
                return McpResult.text("done");
            }))
            .tool("fail", t -> t.handler(call -> {
                call.progress(1, null);
                throw new McpException(McpException.INVALID_PARAMS, "not now");
            }))
            .tool("forever", t -> t.handler(call -> {
                var progress = 0;
                while (!call.isCancelled()) {
                    call.progress(++progress, "x".repeat(1000));
                    Thread.sleep(5);
                }
                cancelled_.countDown();
                return McpResult.text("");
            }))
            .tool("wait", t -> t.handler(call -> {
                var gone = new CountDownLatch(1);
                call.onCancelled(gone::countDown);
                if (gone.await(8, TimeUnit.SECONDS)) {
                    cancelled_.countDown();
                }
                return McpResult.text("");
            }))
            .resource(new McpResource("shop://caf\u00e9".replace("\u00e9", "%C3%A9"), "cafe").reader(call -> "coffee"));
    }

    private static Site site(McpElement element) {
        return new Site() {
            public void setup() {
                route("/mcp", element);
            }
        };
    }

    private MockConversation conversation() {
        return new MockConversation(site(new McpElement(server())));
    }

    private static String body(String method, String params, String meta) {
        return "{\"jsonrpc\": \"2.0\", \"id\": 7, \"method\": \"" + method + "\", \"params\": {" + params + (params.isEmpty() ? "" : ", ") +
               "\"_meta\": {\"io.modelcontextprotocol/protocolVersion\": \"" + VERSION + "\", \"io.modelcontextprotocol/clientCapabilities\": {}" + meta + "}}}";
    }

    private static String callBody(String tool, String arguments) {
        return body("tools/call", "\"name\": \"" + tool + "\", \"arguments\": " + arguments, ", \"progressToken\": \"p\", \"io.modelcontextprotocol/logLevel\": \"info\"");
    }

    private static MockRequest post(String body) {
        return new MockRequest().method(RequestMethod.POST)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .body(body);
    }

    private static MockRequest call(String tool, String arguments) {
        return post(callBody(tool, arguments))
            .header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "tools/call").header("Mcp-Name", tool);
    }

    private static String text(JsonObject answer) {
        return answer.getObject("result").getArray("content").getObject(0).getString("text");
    }

    @Test
    void testCall() {
        var response = conversation().doRequest("/mcp", call("greet", "{\"name\": \"Zo\u00eb\"}").header("Host", "shop.example"));
        assertEquals(200, response.getStatus());
        assertEquals("application/json", response.getContentType().replaceFirst(";.*", ""));
        assertEquals("Hello Zo\u00eb at shop.example", text(Json.parseObject(response.getText())));
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
    }

    @Test
    void testStatuses() {
        var conversation = conversation();
        assertEquals(400, conversation.doRequest("/mcp", post("{")).getStatus());
        assertEquals(400, conversation.doRequest("/mcp", call("greet", "{}").header("Mcp-Name", "other")).getStatus());
        assertEquals(404, conversation.doRequest("/mcp", post(body("nope", "", "")).header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "nope")).getStatus());
        var notification = conversation.doRequest("/mcp", post("{\"jsonrpc\": \"2.0\", \"method\": \"notifications/initialized\"}"));
        assertEquals(202, notification.getStatus());
        assertEquals("", notification.getText());
    }

    @Test
    void testResourceNamesInAHeader() {
        var uri = "shop://caf%C3%A9";
        var request = post(body("resources/read", "\"uri\": \"" + uri + "\"", "")).header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "resources/read");
        assertEquals(400, conversation().doRequest("/mcp", request).getStatus());
        request = post(body("resources/read", "\"uri\": \"" + uri + "\"", "")).header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "resources/read").header("Mcp-Name", uri);
        var result = Json.parseObject(conversation().doRequest("/mcp", request).getText()).getObject("result");
        assertEquals("coffee", result.getArray("contents").getObject(0).getString("text"));
    }

    @Test
    void testAnEarlierClient() {
        var conversation = conversation();
        var response = conversation.doRequest("/mcp", post("""
            {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "c", "version": "1"}}}"""));
        assertEquals("2025-06-18", Json.parseObject(response.getText()).getObject("result").getString("protocolVersion"));
        assertNotNull(response.getHeader("Mcp-Session-Id"));
        var call = "{\"jsonrpc\": \"2.0\", \"id\": 2, \"method\": \"tools/call\", \"params\": {\"name\": \"work\", \"_meta\": {\"progressToken\": 3}}}";
        assertEquals(400, conversation.doRequest("/mcp", post(call)).getStatus());
        response = conversation.doRequest("/mcp", post(call).header("MCP-Protocol-Version", "2025-06-18"));
        // progress is sent, log messages aren't
        assertEquals(2, events(response).size());
    }

    private static List<JsonObject> events(MockResponse response) {
        assertEquals(200, response.getStatus());
        assertEquals("text/event-stream", response.getContentType().replaceFirst(";.*", ""));
        return response.getText().lines().filter(l -> !l.isEmpty()).map(l -> {
            assertTrue(l.startsWith("data: "), l);
            return Json.parseObject(l.substring(6));
        }).toList();
    }

    @Test
    void testStreaming() {
        var conversation = conversation();
        var response = conversation.doRequest("/mcp", call("work", "{}"));
        var events = events(response);
        assertEquals("no", response.getHeader("X-Accel-Buffering"));
        assertEquals(3, events.size());
        assertEquals("{\"progressToken\":\"p\",\"progress\":1,\"total\":2,\"message\":\"halfway\"}", events.get(0).getObject("params").toString());
        assertEquals("line 1\nline 2", events.get(1).getObject("params").getString("data"));
        assertEquals("done", text(events.get(2)));

        // an error after the stream started is part of it
        events = events(conversation.doRequest("/mcp", call("fail", "{}")));
        assertEquals("not now", events.get(1).getObject("error").getString("message"));
    }

    @Test
    void testPlainAnswersWithoutAStream() {
        for (var request : List.of(call("work", "{}").header("Accept", "application/json"), call("work", "{}").header("Accept", "*/*"))) {
            assertEquals("done", text(Json.parseObject(conversation().doRequest("/mcp", request).getText())));
        }
        var conversation = new MockConversation(site(new McpElement(server()).streaming(false)));
        assertEquals("done", text(Json.parseObject(conversation.doRequest("/mcp", call("work", "{}")).getText())));
        assertEquals(400, conversation.doRequest("/mcp", call("fail", "{}")).getStatus());
        // a client that didn't ask for progress only gets what it ignores
        var lines = conversation().doRequest("/mcp", post(body("tools/call", "\"name\": \"work\"", ""))
            .header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "tools/call").header("Mcp-Name", "work")).getText().lines().filter(l -> !l.isEmpty()).toList();
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).startsWith(":"));
        assertEquals("done", text(Json.parseObject(lines.get(1).substring(6))));
    }

    @Test
    void testWhatAHandlerPrintsIsDropped() {
        var server = new McpServer("shop", "1").tool("print", t -> t.handler(call -> {
            McpElement.context(call).print("printed");
            McpElement.context(call).setStatus(500);
            return McpResult.text("done");
        }));
        var response = new MockConversation(site(new McpElement(server))).doRequest("/mcp", call("print", "{}"));
        assertEquals(200, response.getStatus());
        assertEquals("done", text(Json.parseObject(response.getText())));
    }

    private static int statusFrom(McpElement element, String origin) {
        var response = new MockConversation(site(element)).doRequest("/mcp", call("greet", "{\"name\": \"a\"}").header("Origin", origin));
        assertEquals(response.getStatus() == 200 ? origin : null, response.getHeader("Access-Control-Allow-Origin"));
        assertEquals(response.getStatus() == 200 ? "Mcp-Session-Id" : null, response.getHeader("Access-Control-Expose-Headers"));
        return response.getStatus();
    }

    @Test
    void testOrigins() {
        var local = List.of("http://localhost", "http://localhost:6274", "https://127.0.0.1:8080", "http://[::1]:80");
        var others = List.of("null", "https://other.example", "http://localhost.other.example", "http://localhost:80.other.example", "");
        for (var origin : local) {
            assertEquals(403, statusFrom(new McpElement(server()), origin));
            assertEquals(200, statusFrom(new McpElement(server()).localOrigins(true), origin));
        }
        for (var origin : others) {
            assertEquals(403, statusFrom(new McpElement(server()).localOrigins(true).origins("https://shop.example"), origin), origin);
        }
        assertEquals(200, statusFrom(new McpElement(server()).origins("https://Shop.example/", "https://b.example:81"), "https://shop.example"));
        assertEquals(403, statusFrom(new McpElement(server()).origins("https://shop.example"), "http://localhost"));
        for (var wrong : List.of("shop.example", "https://shop.example/mcp", "null", "*")) {
            assertThrows(IllegalArgumentException.class, () -> new McpElement(server()).origins(wrong));
        }
    }

    @Test
    void testPreflight() {
        var conversation = new MockConversation(site(new McpElement(server()).origins("https://shop.example")));
        var response = conversation.doRequest("/mcp", new MockRequest().method(RequestMethod.OPTIONS)
            .header("Origin", "https://shop.example").header("Access-Control-Request-Headers", "mcp-method, content-type"));
        assertEquals(204, response.getStatus());
        assertEquals("https://shop.example", response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("mcp-method, content-type", response.getHeader("Access-Control-Allow-Headers"));
        assertEquals("Origin", response.getHeader("Vary"));
        assertEquals(403, conversation.doRequest("/mcp", new MockRequest().method(RequestMethod.OPTIONS).header("Origin", "https://other.example")).getStatus());
    }

    @Test
    void testRequestsThatArentRead() {
        var conversation = conversation();
        for (var method : List.of(RequestMethod.GET, RequestMethod.DELETE, RequestMethod.PUT)) {
            var response = conversation.doRequest("/mcp", new MockRequest().method(method));
            assertEquals(405, response.getStatus());
            assertEquals("POST", response.getHeader("Allow"));
            assertEquals("This MCP server only answers POST requests.", response.getText());
        }
        for (var type : List.of("text/plain", "application/json-seq", "multipart/form-data; boundary=a", "application/x-www-form-urlencoded")) {
            assertEquals(415, conversation.doRequest("/mcp", new MockRequest().method(RequestMethod.POST).header("Content-Type", type).body("{}")).getStatus(), type);
        }
        assertEquals(200, conversation.doRequest("/mcp", call("greet", "{\"name\": \"a\"}").header("Content-Type", "Application/JSON; charset=utf-8")).getStatus());

        var refusing = new MockConversation(site(new McpElement(server()) {
            protected void refused(Context c, int status) {
                c.setStatus(status);
                c.print("only programs, " + status);
            }
        }));
        assertEquals("only programs, 405", refusing.doRequest("/mcp").getText());
    }

    @Test
    void testLength() {
        var body = callBody("greet", "{\"name\": \"a\"}");
        var length = body.length();
        assertEquals(200, new MockConversation(site(new McpElement(server()).maxRequestLength(length))).doRequest("/mcp", call("greet", "{\"name\": \"a\"}")).getStatus());
        assertEquals(413, new MockConversation(site(new McpElement(server()).maxRequestLength(length - 1))).doRequest("/mcp", call("greet", "{\"name\": \"a\"}")).getStatus());

        // no more is read than needed
        var read = new int[1];
        var endless = new InputStream() {
            public int read() {
                read[0] += 1;
                return ' ';
            }
        };
        assertEquals(413, new MockConversation(site(new McpElement(server()).maxRequestLength(1000))).doRequest("/mcp",
            (MockRequest) new MockRequest().method(RequestMethod.POST).header("Content-Type", "application/json").bodyAsStream(endless)).getStatus());
        assertEquals(1001, read[0]);
        assertEquals("The request is longer than this MCP server allows.", new MockConversation(site(new McpElement(server()).maxRequestLength(5))).doRequest("/mcp", call("greet", "{}")).getText());
        assertThrows(IllegalArgumentException.class, () -> new McpElement(server()).maxRequestLength(0));
    }

    @Test
    void testBehindTokens() {
        var validator = new MemorySessionValidator();
        var users = validator.getCredentialsManager();
        users.addUser("annette", new RoleUserAttributes("secret"));
        var tokens = new MemoryTokens();
        var auth = new AuthConfig(validator);
        var server = new McpServer("shop", "1").cacheListsShared(Duration.ofMinutes(1))
            .tool("whoami", t -> t.handler(call -> McpResult.text(auth.identityAttribute(McpElement.context(call)).getLogin())));
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group(new Router() {
                    public void setup() {
                        before(new TokenAuthenticated(auth, tokens));
                        route("/mcp", new McpElement(server).origins("https://shop.example"));
                    }
                });
                route("/open", new McpElement(server));
            }
        });
        var bearer = "Bearer " + tokens.createToken(new RoleUserIdentity("annette", users.getAttributes("annette")), "Claude", null);
        assertEquals(401, conversation.doRequest("/mcp", call("whoami", "{}")).getStatus());
        assertEquals("annette", text(Json.parseObject(conversation.doRequest("/mcp", call("whoami", "{}").header("Authorization", bearer)).getText())));

        // a page of the site can send a token, when its origin is allowed
        assertEquals(200, conversation.doRequest("/mcp", call("whoami", "{}").header("Authorization", bearer).header("Origin", "https://shop.example")).getStatus());
        assertEquals(403, conversation.doRequest("/mcp", call("whoami", "{}").header("Authorization", bearer).header("Origin", "https://other.example")).getStatus());

        var list = body("tools/list", "", "");
        assertTrue(conversation.doRequest("/mcp", post(list).header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "tools/list").header("Authorization", bearer)).getText().contains("\"private\""));
        assertTrue(conversation.doRequest("/open", post(list).header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "tools/list")).getText().contains("\"public\""));
    }

    @Test
    void testContextOutsideOfARequest() {
        var server = new McpServer("shop", "1").tool("where", t -> t.handler(call -> McpResult.text(String.valueOf(McpElement.context(call)))));
        assertEquals("null", text(Json.parseObject(server.answer("""
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "where"}}"""))));
    }

    private static HttpRequest.Builder real(int port, String tool, String arguments) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp")).timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", VERSION).header("Mcp-Method", "tools/call").header("Mcp-Name", tool)
            .POST(HttpRequest.BodyPublishers.ofString(callBody(tool, arguments)));
    }

    private void checkRealServer(int port)
    throws Exception {
        var client = HttpClient.newHttpClient();
        assertEquals("Hello a at localhost:" + port, text(Json.parseObject(client.send(real(port, "greet", "{\"name\": \"a\"}").build(), HttpResponse.BodyHandlers.ofString()).body())));
        var streamed = client.send(real(port, "work", "{}").build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(streamed.headers().firstValue("Content-Type").orElseThrow().startsWith("text/event-stream"));
        assertEquals(3, streamed.body().lines().filter(l -> l.startsWith("data: ")).count());

        // a stream of unknown length is sent in chunks
        var body = callBody("greet", "{\"name\": \"a\"}");
        for (var padding : new int[]{0, 2000}) {
            var bytes = (body + " ".repeat(padding)).getBytes(StandardCharsets.UTF_8);
            try {
                var chunked = client.send(real(port, "greet", "{}").POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes))).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(padding == 0 ? 200 : 413, chunked.statusCode());
            } catch (HttpTimeoutException e) {
                throw e;
            } catch (IOException e) {
                // the rest isn't read, so the connection can be gone before
                // the client has the answer
                if (padding == 0) {
                    throw e;
                }
            }
        }

        // the client leaves
        var forever = client.send(real(port, "forever", "{}").build(), HttpResponse.BodyHandlers.ofInputStream());
        assertTrue(forever.body().read() != -1);
        forever.body().close();
        assertTrue(cancelled_.await(10, TimeUnit.SECONDS));

        // also when it didn't ask for progress
        cancelled_ = new CountDownLatch(1);
        forever = client.send(real(port, "forever", "{}").POST(HttpRequest.BodyPublishers.ofString(body("tools/call", "\"name\": \"forever\"", ""))).build(), HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(':', forever.body().read());
        forever.body().close();
        assertTrue(cancelled_.await(10, TimeUnit.SECONDS));

        // an earlier client says so
        cancelled_ = new CountDownLatch(1);
        var session = client.send(earlier(port, """
            {"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {"protocolVersion": "2025-11-25", "capabilities": {}, "clientInfo": {"name": "c", "version": "1"}}}""", "none"),
            HttpResponse.BodyHandlers.ofString()).headers().firstValue("Mcp-Session-Id").orElseThrow();
        forever = client.send(earlier(port, "{\"jsonrpc\": \"2.0\", \"id\": 2, \"method\": \"tools/call\", \"params\": {\"name\": \"forever\", \"_meta\": {\"progressToken\": 1}}}", session), HttpResponse.BodyHandlers.ofInputStream());
        assertEquals('d', forever.body().read());
        assertEquals(1, cancelled_.getCount());
        assertEquals(202, client.send(earlier(port, "{\"jsonrpc\": \"2.0\", \"method\": \"notifications/cancelled\", \"params\": {\"requestId\": 2}}", session), HttpResponse.BodyHandlers.ofString()).statusCode());
        assertTrue(cancelled_.await(10, TimeUnit.SECONDS));
        // the stream ends without an answer
        assertFalse(new String(forever.body().readAllBytes(), StandardCharsets.UTF_8).contains("\"result\""));
    }

    private static HttpRequest earlier(int port, String body, String session) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp")).timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", "2025-11-25").header("Mcp-Session-Id", session)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    @Test
    void testJetty()
    throws Exception {
        // a call that runs and its cancellation each need a thread, besides the ones of Jetty
        try (var runner = new TestServerRunner(site(new McpElement(server()).maxRequestLength(1500)), 16)) {
            checkRealServer(8181);

            // RIFE2 checks the connection of a handler that waits
            cancelled_ = new CountDownLatch(1);
            var waiting = HttpClient.newHttpClient().send(real(8181, "wait", "{}").build(), HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(':', waiting.body().read());
            waiting.body().close();
            assertTrue(cancelled_.await(7, TimeUnit.SECONDS));
        }
    }

    @Test
    void testTomcat()
    throws Exception {
        try (var runner = new TestTomcatRunner(site(new McpElement(server()).maxRequestLength(1500)))) {
            checkRealServer(8282);
        }
    }
}
