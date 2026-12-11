/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

public class TestServerRootUrl {
    static class RootSite extends Site {
        Route root = get("/root", c -> c.print("[" + c.webappRootUrl() + "]"));
    }

    // the HTTP client of the JDK doesn't let a test choose the Host header
    private static String send(String host)
    throws IOException {
        try (var socket = new Socket("localhost", 8181)) {
            var request = "GET /root HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            var response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return response.substring(response.indexOf('[') + 1, response.lastIndexOf(']'));
        }
    }

    @Test
    void testTheHostCantBreakOutOfTheRootUrl()
    throws Exception {
        try (final var server = new TestServerRunner(new RootSite())) {
            assertEquals("http://localhost:8181/", send("localhost:8181"));
            assertEquals("http://x%27%2Balert%281%29%2B%27/", send("x'+alert(1)+'"));
        }
    }
}
