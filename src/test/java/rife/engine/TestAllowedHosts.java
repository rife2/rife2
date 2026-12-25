/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import rife.engine.elements.AllowedHosts;
import rife.test.MockConversation;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

public class TestAllowedHosts {
    static Site site(AllowedHosts hosts) {
        return new Site() {
            public void setup() {
                before(hosts);
                get("/", c -> c.print("reached"));
            }
        };
    }

    static int status(AllowedHosts hosts, String name) {
        return new MockConversation(site(hosts)).serverName(name).doRequest("/").getStatus();
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "LocalHost", "localhost.", "app.localhost", "127.0.0.1", "192.168.1.20", "255.255.255.255",
        "[::1]", "[0:0:0:0:0:0:0:1]", "[FE80::1]", "[::ffff:127.0.0.1]"})
    void testLocalAllows(String name) {
        assertEquals(200, status(AllowedHosts.local(), name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"evil.example", "localhost.evil.example", "evillocalhost", "127.0.0.1.evil.example", "studio.local",
        "127.1", "2130706433", "256.1.1.1", "1.2.3.4.5", "1.2.3", "127.0.0.1..", "[]", "[evil]", "[a]", ".", ""})
    void testLocalRefuses(String name) {
        assertEquals(403, status(AllowedHosts.local(), name));
    }

    @Test
    void testLocalWithOtherNames() {
        var hosts = AllowedHosts.local("Studio.local");
        assertEquals(200, status(hosts, "studio.local"));
        assertEquals(200, status(hosts, "localhost"));
        assertEquals(403, status(hosts, "evil.example"));
    }

    @Test
    void testOnlyTheProvidedNames() {
        var hosts = new AllowedHosts("example.com", "www.example.com.", "m\u00fcller.example", "[::1]");
        for (var name : new String[]{"example.com", "EXAMPLE.com", "example.com.", "www.example.com", "xn--mller-kva.example", "[::1]"}) {
            assertEquals(200, status(hosts, name), name);
        }
        for (var name : new String[]{"localhost", "127.0.0.1", "sub.example.com", "example.com.evil.example", "evilexample.com"}) {
            assertEquals(403, status(hosts, name), name);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "https://example.com", "example.com:8080", "example.com/", "*.example.com", ".example.com", "a..b", "::1", "stra\u00dfe.example"})
    void testNamesThatCanNeverMatch(String name) {
        assertThrows(IllegalArgumentException.class, () -> new AllowedHosts(name));
        assertThrows(IllegalArgumentException.class, () -> AllowedHosts.local(name));
    }

    @Test
    void testNamesAreNeeded() {
        assertThrows(IllegalArgumentException.class, AllowedHosts::new);
        assertThrows(IllegalArgumentException.class, () -> new AllowedHosts((String) null));
        assertThrows(IllegalArgumentException.class, () -> new AllowedHosts((String[]) null));
    }

    @Test
    void testRefusal() {
        var response = new MockConversation(site(AllowedHosts.local())).serverName("evil.example").doRequest("/");
        assertEquals(403, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertTrue(response.getContentType().startsWith("text/plain"));
        assertEquals("This site doesn't answer to this host name.", response.getText());
    }

    @Test
    void testCustomRefusal() {
        var response = new MockConversation(site(new AllowedHosts("example.com") {
            protected void refused(Context c) {
                c.setStatus(421);
                c.print("elsewhere");
            }
        })).doRequest("/");
        assertEquals(421, response.getStatus());
        assertEquals("elsewhere", response.getText());
    }

    @Test
    void testRefusedNamesAreLoggedOnceAndWithALimit()
    throws Exception {
        // the names that other tests used count too
        var names = AllowedHosts.class.getDeclaredField("LOGGED");
        names.setAccessible(true);
        ((Set<?>) names.get(null)).clear();

        var logged = new ArrayList<String>();
        var handler = new Handler() {
            public void publish(LogRecord record) {
                if (record.getMessage().contains("AllowedHosts")) logged.add(record.getMessage());
            }

            public void flush() {
            }

            public void close() {
            }
        };
        var logger = Logger.getLogger("rife.engine");
        logger.addHandler(handler);
        logger.setUseParentHandlers(false);
        try {
            for (var n = 0; n < 110; ++n) {
                for (var i = 0; i < 2; ++i) {
                    status(AllowedHosts.local(), "a\nb" + n + "x".repeat(300));
                }
            }
        } finally {
            logger.removeHandler(handler);
            logger.setUseParentHandlers(true);
        }
        assertEquals(100, logged.size());
        assertEquals(100, logged.stream().distinct().count());
        assertTrue(logged.stream().allMatch(m -> m.contains("a?b") && m.length() < 220), logged::toString);
    }

    @Test
    void testASiteRunnerSetsItsOwnName()
    throws Exception {
        try (var runner = new SiteRunner().scheme("myapp").serverName("app").start(site(AllowedHosts.local()))) {
            assertEquals("reached", runner.handle("/").getText());
        }
    }

    @Test
    void testServer()
    throws Exception {
        try (var ignored = new TestServerRunner(site(AllowedHosts.local()))) {
            assertTrue(raw("GET / HTTP/1.1\r\nHost: localhost:8181\r\n").endsWith("reached"));
            assertTrue(raw("GET / HTTP/1.1\r\nHost: LOCALHOST.:8181\r\n").endsWith("reached"));
            assertTrue(raw("GET / HTTP/1.1\r\nHost: [::1]:8181\r\n").endsWith("reached"));
            assertTrue(raw("GET / HTTP/1.0\r\n").endsWith("reached"));
            assertTrue(raw("GET / HTTP/1.1\r\nHost: evil.example:8181\r\n").startsWith("HTTP/1.1 403"));
            assertTrue(raw("GET / HTTP/1.1\r\nHost: evil.example\r\nX-Forwarded-Host: localhost\r\n").startsWith("HTTP/1.1 403"));
        }
    }

    static String raw(String request)
    throws IOException {
        try (var socket = new Socket("localhost", 8181)) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write((request + "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1).trim();
        }
    }
}
