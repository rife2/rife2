/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import rife.engine.elements.AllowedHosts;
import rife.engine.elements.SecurityHeaders;
import rife.test.MockConversation;
import rife.test.MockResponse;

import static org.junit.jupiter.api.Assertions.*;

public class TestSecurityHeaders {
    static MockResponse response(Element... elements) {
        return new MockConversation(new Site() {
            public void setup() {
                before(elements);
                get("/", c -> c.print("reached"));
            }
        }).doRequest("/");
    }

    static void assertHeaders(MockResponse response, String type, String policy, String resource, String opener, String referrer) {
        assertEquals(type, response.getHeader("X-Content-Type-Options"));
        assertEquals(policy, response.getHeader("Content-Security-Policy"));
        assertEquals(resource, response.getHeader("Cross-Origin-Resource-Policy"));
        assertEquals(opener, response.getHeader("Cross-Origin-Opener-Policy"));
        assertEquals(referrer, response.getHeader("Referrer-Policy"));
    }

    @Test
    void testDefault() {
        assertHeaders(response(new SecurityHeaders()), "nosniff", "frame-ancestors 'self'", null, null, null);
    }

    @Test
    void testIsolated() {
        assertHeaders(response(new SecurityHeaders().isolated()),
            "nosniff", "frame-ancestors 'none'", "same-origin", "same-origin", "same-origin");
    }

    @Test
    void testSet() {
        var response = response(new SecurityHeaders()
            .set("content-security-policy", "default-src 'self'")
            .set("X-CONTENT-TYPE-OPTIONS", null)
            .set("X-Other", "1"));
        assertHeaders(response, null, "default-src 'self'", null, null, null);
        assertEquals("1", response.getHeader("X-Other"));
        assertTrue(response.getHeaderNames().contains("content-security-policy"));
        assertEquals(1, response.getHeaders("Content-Security-Policy").size());

        assertThrows(IllegalArgumentException.class, () -> new SecurityHeaders().set(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> new SecurityHeaders().set(" ", "x"));
    }

    @Test
    void testRefusalsAndErrorsHaveThem() {
        var refused = response(new SecurityHeaders(), new AllowedHosts("example.com"));
        assertEquals(403, refused.getStatus());
        assertHeaders(refused, "nosniff", "frame-ancestors 'self'", null, null, null);

        var error = new MockConversation(new Site() {
            public void setup() {
                before(new SecurityHeaders());
                get("/", c -> {
                    throw new IllegalStateException();
                });
                exception(c -> c.print("sorry"));
            }
        }).doRequest("/");
        assertEquals("sorry", error.getText());
        assertHeaders(error, "nosniff", "frame-ancestors 'self'", null, null, null);
    }

    @Test
    void testAGroupReplacesTheHeadersThatItSets() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                before(new SecurityHeaders().isolated());
                group("/shared", new Router() {
                    public void setup() {
                        before(new SecurityHeaders().set("Cross-Origin-Resource-Policy", "cross-origin"));
                        get("/image", c -> c.print("image"));
                        get("/own", c -> c.setHeader("Content-Security-Policy", "sandbox"));
                        get("/both", c -> c.addHeader("Content-Security-Policy", "sandbox"));
                    }
                });
            }
        });
        assertHeaders(conversation.doRequest("/shared/image"),
            "nosniff", "frame-ancestors 'self'", "cross-origin", "same-origin", "same-origin");
        assertEquals(1, conversation.doRequest("/shared/own").getHeaders("Content-Security-Policy").size());
        assertEquals("sandbox", conversation.doRequest("/shared/own").getHeader("Content-Security-Policy"));
        assertEquals(2, conversation.doRequest("/shared/both").getHeaders("Content-Security-Policy").size());
    }
}
