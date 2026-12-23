/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.mcp;

import rife.engine.Server;
import rife.engine.Site;
import rife.json.JsonObject;

import java.util.Base64;

// The tools and resources that the official MCP conformance suite asks for,
// which the build command mcp-conformance runs against it.
public class ConformanceSite extends Site {
    static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";
    static final String WAV = "UklGRiYAAABXQVZFZm10IBAAAAABAAEAQB8AAAB9AAACABAAZGF0YQIAAAA=";

    static JsonObject block(String type, String data, String mime) {
        return new JsonObject().set("type", type).set("data", data).set("mimeType", mime);
    }

    static JsonObject embedded(String uri, String mime, String text) {
        return new JsonObject().set("type", "resource").object("resource", r -> r.set("uri", uri).set("mimeType", mime).set("text", text));
    }

    private static McpResult log(McpCall call) {
        for (var message : new String[]{"Tool execution started", "Tool processing data", "Tool execution completed"}) {
            call.log(McpLogLevel.INFO, null, message);
        }
        return McpResult.text("logged");
    }

    static McpServer server() {
        return new McpServer("conformance", "1")
            .tool("test_simple_text", t -> t.description("Text").handler(c -> McpResult.text("This is a simple text response for testing.")))
            .tool("test_image_content", t -> t.description("Image").handler(c -> McpResult.text("image").content(block("image", PNG, "image/png"))))
            .tool("test_audio_content", t -> t.description("Audio").handler(c -> McpResult.text("audio").content(block("audio", WAV, "audio/wav"))))
            .tool("test_embedded_resource", t -> t.description("Resource").handler(c -> McpResult.text("resource").content(embedded("test://embedded-resource", "text/plain", "This is an embedded resource content."))))
            .tool("test_multiple_content_types", t -> t.description("Mixed").handler(c -> McpResult.text("Multiple content types test:")
                .content(block("image", PNG, "image/png"))
                .content(embedded("test://mixed-content-resource", "application/json", "{\"test\":\"data\",\"value\":123}"))))
            .tool("test_tool_with_logging", t -> t.description("Logging").handler(ConformanceSite::log))
            .tool("test_logging_tool", t -> t.description("Logging").handler(ConformanceSite::log))
            .tool("test_error_handling", t -> t.description("Error").handler(c -> {
                throw new McpToolException("This tool intentionally returns an error for testing");
            }))
            .tool("test_tool_with_progress", t -> t.description("Progress").handler(c -> {
                for (var percentage : new int[]{0, 50, 100}) {
                    c.progress(percentage, 100, "at " + percentage);
                }
                return McpResult.text("done");
            }))
            .resource(new McpResource("test://static-binary", "static-binary").mimeType("image/png").binaryReader(c -> Base64.getDecoder().decode(PNG)))
            .resource(new McpResource("test://static-text", "static-text").mimeType("text/plain").reader(c -> "This is the content of the static text resource."));
    }

    public void setup() {
        route("/mcp", new McpElement(server()).localOrigins(true));
    }

    public static void main(String[] args) {
        new Server().host("127.0.0.1").port(Integer.parseInt(args[0])).start(new ConformanceSite());
    }
}
