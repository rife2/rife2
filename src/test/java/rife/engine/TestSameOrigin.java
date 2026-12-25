/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import rife.config.RifeConfig;
import rife.engine.elements.SameOrigin;
import rife.test.MockConversation;
import rife.test.MockRequest;

import static org.junit.jupiter.api.Assertions.*;

public class TestSameOrigin {
    static class ProtectedSite extends Site {
        final Route home = route("/", c -> c.print("home"));
        final Route search = route("/search", c -> c.print("search"));
        SameOrigin element = new SameOrigin();

        public void setup() {
            before(element);
            group("/strict", new Router() {
                public void setup() {
                    before(new SameOrigin().links(false));
                    get("/data", c -> c.print("data"));
                }
            });
            group("/lax", new Router() {
                public void setup() {
                    before(new SameOrigin().origins("https://pay.example"));
                    post("/done", c -> c.print("done"));
                }
            });
        }

        ProtectedSite with(SameOrigin element) {
            this.element = element;
            return this;
        }
    }

    static int status(Site site, String url, RequestMethod method, String... headers) {
        var request = new MockRequest().method(method);
        for (var i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return new MockConversation(site).doRequest(url, request).getStatus();
    }

    static int link(Site site, String url) {
        return status(site, url, RequestMethod.GET, "Sec-Fetch-Site", "cross-site", "Sec-Fetch-Mode", "navigate", "Sec-Fetch-Dest", "document");
    }

    @ParameterizedTest
    @CsvSource({
        "GET,  same-origin, cors,     empty,    200",
        "POST, same-origin, navigate, document, 200",
        "GET,  Same-Origin, cors,     empty,    200",
        "GET,  none,        navigate, document, 200",
        "GET,  cross-site,  cors,     empty,    403",
        "GET,  cross-site,  no-cors,  image,    403",
        "GET,  same-site,   no-cors,  script,   403",
        "GET,  cross-site,  navigate, iframe,   403",
        "GET,  cross-site,  navigate, document, 200",
        "GET,  same-site,   navigate, document, 200",
        "HEAD, cross-site,  navigate, document, 403",
        "POST, cross-site,  navigate, document, 403",
        "POST, same-site,   navigate, document, 403",
        "GET,  cross-site,  no-cors,  document, 403",
        "GET,  whatever,    cors,     empty,    403"})
    void testSecFetchSite(RequestMethod method, String site, String mode, String dest, int status) {
        assertEquals(status, status(new ProtectedSite(), "/", method, "Sec-Fetch-Site", site, "Sec-Fetch-Mode", mode, "Sec-Fetch-Dest", dest));
    }

    @Test
    void testSecFetchSiteWinsFromTheOrigin() {
        // a form of a page with no-referrer, and a name that was pointed here
        assertEquals(200, status(new ProtectedSite(), "/", RequestMethod.POST, "Sec-Fetch-Site", "same-origin", "Origin", "null"));
        assertEquals(403, status(new ProtectedSite(), "/", RequestMethod.POST, "Sec-Fetch-Site", "cross-site", "Origin", "http://localhost"));
    }

    @ParameterizedTest
    @CsvSource({
        "http://localhost,          200",
        "HTTP://LOCALHOST,          200",
        "http://localhost:3000,     403",
        "https://localhost,         403",
        "http://localhost.evil.example, 403",
        "http://evil.example,       403",
        "null,                      403",
        "localhost,                 403",
        "http://,                   403",
        "'',                        403"})
    void testOnlyAnOrigin(String origin, int status) {
        for (var method : new RequestMethod[]{RequestMethod.GET, RequestMethod.POST}) {
            assertEquals(status, status(new ProtectedSite(), "/", method, "Origin", origin));
        }
    }

    @Test
    void testAProgramSendsNeither() {
        assertEquals(200, status(new ProtectedSite(), "/", RequestMethod.GET));
        assertEquals(200, status(new ProtectedSite(), "/", RequestMethod.POST));
    }

    @Test
    void testLinks() {
        assertEquals(200, link(new ProtectedSite(), "/search"));

        var none = new ProtectedSite().with(new SameOrigin().links(false));
        assertEquals(403, link(none, "/"));
        assertEquals(200, status(none, "/", RequestMethod.GET, "Sec-Fetch-Site", "none"));

        var one = new ProtectedSite();
        one.with(new SameOrigin().links(false).links(one.home));
        assertEquals(200, link(one, "/"));
        assertEquals(403, link(one, "/search"));
        assertEquals(200, status(one, "/search", RequestMethod.GET, "Sec-Fetch-Site", "same-origin"));

        var all = new ProtectedSite();
        all.with(new SameOrigin().links(all.home).links(true));
        assertEquals(200, link(all, "/search"));

        assertThrows(IllegalArgumentException.class, () -> new SameOrigin().links());
        assertThrows(IllegalArgumentException.class, () -> new SameOrigin().links((Route) null));
    }

    @Test
    void testOrigins() {
        var site = new ProtectedSite().with(new SameOrigin().origins("https://App.example/", "http://localhost:3000"));
        assertEquals(200, status(site, "/", RequestMethod.POST, "Origin", "https://app.example", "Sec-Fetch-Site", "cross-site"));
        assertEquals(200, status(site, "/", RequestMethod.POST, "Origin", "http://localhost:3000"));
        assertEquals(403, status(site, "/", RequestMethod.POST, "Origin", "https://app.example:8443", "Sec-Fetch-Site", "cross-site"));
        assertEquals(403, status(site, "/", RequestMethod.POST, "Origin", "http://app.example"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "example.com", "https://", "https://example.com/path", "https://a b"})
    void testInvalidOrigins(String origin) {
        assertThrows(IllegalArgumentException.class, () -> new SameOrigin().origins(origin));
    }

    @Test
    void testAGroupCanOnlyBeStricter() {
        assertEquals(403, link(new ProtectedSite(), "/strict/data"));
        assertEquals(403, status(new ProtectedSite(), "/lax/done", RequestMethod.POST, "Origin", "https://pay.example"));
    }

    @Test
    void testSupplierAndClass() {
        for (var with_class : new boolean[]{true, false}) {
            var site = new Site() {
                @SuppressWarnings("unchecked")
                public void setup() {
                    if (with_class) {
                        before(SameOrigin.class);
                    } else {
                        before(() -> new SameOrigin().links(false));
                    }
                    get("/", c -> c.print("reached"));
                }
            };
            assertEquals(403, status(site, "/", RequestMethod.GET, "Origin", "null"));
            assertEquals(with_class ? 200 : 403, link(site, "/"));
        }
    }

    @Test
    void testRefusal() {
        var response = new MockConversation(new ProtectedSite()).doRequest("/", new MockRequest().header("Origin", "null"));
        assertEquals(403, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertTrue(response.getContentType().startsWith("text/plain"));
        assertEquals("This site doesn't allow this request from a page of another site.", response.getText());

        assertEquals(418, status(new ProtectedSite().with(new SameOrigin() {
            protected void refused(Context c) {
                c.setStatus(418);
            }
        }), "/", RequestMethod.GET, "Origin", "null"));
    }

    @Test
    void testInsideAnApp()
    throws Exception {
        try (var runner = new SiteRunner().scheme("app").serverName("com.example.my_app").start(new ProtectedSite())) {
            assertEquals(200, runner.handle("/", new SiteRequest(RequestMethod.POST).header("Origin", "app://com.example.my_app")).getStatus());
            assertEquals(200, runner.handle("/", new SiteRequest(RequestMethod.GET)).getStatus());
            assertEquals(403, runner.handle("/", new SiteRequest(RequestMethod.POST).header("Origin", "app://other")).getStatus());
            assertEquals(403, runner.handle("/", new SiteRequest(RequestMethod.POST).header("Origin", "http://com.example.my_app")).getStatus());
            assertEquals(403, runner.handle("/", new SiteRequest(RequestMethod.POST).header("Origin", "null")).getStatus());
        }
    }

    @Test
    void testServer()
    throws Exception {
        try (var ignored = new TestServerRunner(new ProtectedSite())) {
            assertTrue(post("localhost:8181", "http://localhost:8181").endsWith("home"));
            assertTrue(post("[::1]:8181", "http://[::1]:8181").endsWith("home"));
            assertTrue(post("localhost:8181", "http://localhost:3000").startsWith("HTTP/1.1 403"));
            assertTrue(post("localhost:8181", "http://localhost").startsWith("HTTP/1.1 403"));
            assertTrue(post("localhost:8181", " HTTP://LocalHost:8181/ ").endsWith("home"));
            // behind a proxy that handles HTTPS and passes on the host
            assertTrue(post("example.com", "https://example.com").endsWith("home"));

            // behind one that replaces the host
            assertTrue(post("backend:8181", "https://example.com").startsWith("HTTP/1.1 403"));
            RifeConfig.engine().setProxyRootUrl("https://Example.com/app");
            try {
                assertTrue(post("backend:8181", "https://example.com").endsWith("home"));
                assertTrue(post("backend:8181", "https://example.co").startsWith("HTTP/1.1 403"));
            } finally {
                RifeConfig.engine().setProxyRootUrl(null);
            }
        }
    }

    private static String post(String host, String origin)
    throws Exception {
        return TestAllowedHosts.raw("POST / HTTP/1.1\r\nHost: " + host + "\r\nOrigin: " + origin + "\r\nContent-Length: 0\r\n");
    }
}
