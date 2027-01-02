/*
 * Copyright 2001-2027 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import rife.engine.exceptions.RouterAlreadyDeployedException;
import rife.ioc.HierarchicalProperties;
import rife.servlet.RifeFilter;
import rife.test.MockConversation;
import rife.test.MockRequest;

import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

public class TestPassThrough {
    @TempDir
    static Path files_;

    @BeforeAll
    static void createFiles()
    throws Exception {
        for (var file : new String[]{"styles.css", "app.js", "tags/static.js", "deferred/static.js", "plain/static.js"}) {
            var path = files_.resolve(file);
            Files.createDirectories(path.getParent());
            Files.writeString(path, "the file");
        }
    }

    private interface Sender {
        // the status and the body
        String send(String method, String path)
        throws Exception;
    }

    private interface Check {
        void with(Sender sender)
        throws Exception;
    }

    private static void routes(Router router) {
        router.get("/styles.css", c -> c.print("the route"));
        router.get("/tags", PathInfoHandling.MAP(m -> m.p("tag")), c -> c.print("tag " + c.parameter("tag")));
        router.post("/tags", PathInfoHandling.MAP(m -> m.p("tag")), c -> c.print("posted " + c.parameter("tag")));
        router.get("/deferred", PathInfoHandling.CAPTURE, Context::defer);
        router.get("/plain", c -> c.print("plain"));
    }

    private static Site site(PassThrough order, boolean fallback) {
        return new Site() {
            public void setup() {
                if (order != null) {
                    passThrough(order);
                }
                routes(this);
                if (fallback) {
                    fallback(c -> c.print("fallback"));
                }
            }
        };
    }

    private static String get(Sender sender, String path)
    throws Exception {
        return sender.send("GET", path);
    }

    private static void inServer(Site site, Check check)
    throws Exception {
        var server = TestReloadEndpoint.startServer(8288, site, files_.toString());
        try {
            var client = HttpClient.newHttpClient();
            check.with((method, path) -> {
                var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:8288" + path))
                    .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
                return response.statusCode() + ":" + (response.statusCode() == 200 ? response.body() : "");
            });
        } finally {
            server.stop();
        }
    }

    private static void inRunner(Site site, Check check)
    throws Exception {
        try (var runner = new SiteRunner().staticResourceBase(files_.toString()).start(site)) {
            check.with((method, path) -> {
                var response = runner.handle(path, new SiteRequest(RequestMethod.valueOf(method)));
                return response.getStatus() + ":" + (response.getStatus() == 200 ? response.getText() : "");
            });
        }
    }

    private static void everywhere(Supplier<Site> site, Check check)
    throws Exception {
        inServer(site.get(), check);
        inRunner(site.get(), check);
    }

    private static void verifyBeforeRoutes(Sender sender)
    throws Exception {
        assertEquals("200:the file", get(sender, "/styles.css"));
        assertEquals("200:the file", get(sender, "/tags/static.js"));
        assertEquals("404:", get(sender, "/tags/node.js"));
        assertEquals("200:tag node", get(sender, "/tags/node"));
    }

    @Test
    void testBeforeRoutes()
    throws Exception {
        everywhere(() -> site(null, true), TestPassThrough::verifyBeforeRoutes);
        everywhere(() -> site(PassThrough.BEFORE_ROUTES, true), TestPassThrough::verifyBeforeRoutes);
    }

    @Test
    void testAfterRoutes()
    throws Exception {
        everywhere(() -> site(PassThrough.AFTER_ROUTES, false), sender -> {
            assertEquals("200:the route", get(sender, "/styles.css"));
            assertEquals("200:tag node.js", get(sender, "/tags/node.js"));
            assertEquals("200:tag static.js", get(sender, "/tags/static.js"));
            assertEquals("200:tag node.js", get(sender, "/tags/node.js;jsessionid=abc"));
            assertEquals("200:tag node.js", get(sender, "/tags/node.js;v=1.js"));
            assertEquals("200:posted node.js", sender.send("POST", "/tags/node.js"));
            assertEquals("200:", sender.send("HEAD", "/tags/node.js"));

            // without a matching route
            assertEquals("200:the file", get(sender, "/app.js"));
            assertEquals("200:the file", get(sender, "/plain/static.js"));
            assertEquals("404:", get(sender, "/missing.js"));
            assertEquals("404:", get(sender, "/tags/a/node.js"));
            assertEquals("404:", sender.send("HEAD", "/missing.js"));
            assertFalse(sender.send("PUT", "/tags/node.js").startsWith("200"));

            assertEquals("200:the file", get(sender, "/deferred/static.js"));
        });
    }

    @Test
    void testFallbackIsNoMatch()
    throws Exception {
        everywhere(() -> site(PassThrough.AFTER_ROUTES, true), sender -> {
            assertEquals("200:the file", get(sender, "/app.js"));
            assertEquals("404:", get(sender, "/missing.js"));
            assertEquals("404:", get(sender, "/plain/missing.js"));
            assertEquals("200:tag node.js", get(sender, "/tags/node.js"));
            assertEquals("200:fallback", get(sender, "/missing"));
        });
    }

    @Test
    void testUnknownMethodIsPassedThrough()
    throws Exception {
        inServer(site(PassThrough.AFTER_ROUTES, false), sender ->
            assertFalse(sender.send("PROPFIND", "/tags/static.js").startsWith("500")));
    }

    @Test
    void testGroups()
    throws Exception {
        everywhere(() -> new Site() {
            public void setup() {
                get("/styles.css", c -> c.print("the route"));
                group("/after", new Router() {
                    public void setup() {
                        passThrough(PassThrough.AFTER_ROUTES);
                        routes(this);
                        group("/inherited", new Router() {
                            public void setup() {
                                routes(this);
                            }
                        });
                        group("/before", new Router() {
                            public void setup() {
                                passThrough(PassThrough.BEFORE_ROUTES);
                                routes(this);
                            }
                        });
                    }
                });
            }
        }, sender -> {
            assertEquals("200:the file", get(sender, "/styles.css"));
            assertEquals("200:the route", get(sender, "/after/styles.css"));
            assertEquals("200:tag node.js", get(sender, "/after/inherited/tags/node.js"));
            assertEquals("404:", get(sender, "/after/before/tags/node.js"));
        });
    }

    @Test
    void testMockConversation() {
        var request = new MockRequest().method(RequestMethod.POST);
        var conversation = new MockConversation(site(PassThrough.AFTER_ROUTES, true));
        assertEquals("tag node.js", conversation.doRequest("/tags/node.js").getText());
        assertEquals("posted node.js", conversation.doRequest("/tags/node.js", request).getText());
        assertEquals(404, conversation.doRequest("/missing.js").getStatus());
    }

    @Test
    void testContextPath()
    throws Exception {
        try (var runner = new SiteRunner().contextPath("/app").start(site(PassThrough.AFTER_ROUTES, false))) {
            assertEquals("tag node.js", runner.handle("/app/tags/node.js").getText());
        }

        assertFalse(isPassedByFilter(PassThrough.AFTER_ROUTES, "/app", "/app/tags/node.js"));
        assertTrue(isPassedByFilter(PassThrough.AFTER_ROUTES, "/app", "/app/missing.js"));
        assertTrue(isPassedByFilter(null, "/app", "/app/tags/node.js"));
        // what isn't inside the context path isn't looked at
        for (var order : new PassThrough[]{null, PassThrough.AFTER_ROUTES}) {
            assertTrue(isPassedByFilter(order, "/longer/context/path", "/styles.css"));
        }
    }

    @Test
    void testFilterWithoutSite()
    throws Exception {
        assertTrue(isPassedBy(new RifeFilter(), "", "/styles.css"));
    }

    private static boolean isPassedByFilter(PassThrough order, String contextPath, String uri)
    throws Exception {
        var filter = new RifeFilter();
        filter.init(new HierarchicalProperties(), new Site() {
            public void setup() {
                if (order != null) {
                    passThrough(order);
                }
                get("/styles.css", c -> {});
                get("/tags", PathInfoHandling.MAP(m -> m.p("tag")), c -> {});
            }
        });
        return isPassedBy(filter, contextPath, uri);
    }

    private static boolean isPassedBy(RifeFilter filter, String contextPath, String uri)
    throws Exception {
        var loader = TestPassThrough.class.getClassLoader();
        var request = (HttpServletRequest) Proxy.newProxyInstance(loader, new Class[]{HttpServletRequest.class}, (proxy, method, arguments) -> switch (method.getName()) {
            case "getMethod" -> "GET";
            case "getRequestURI" -> uri;
            case "getContextPath" -> contextPath;
            case "getParameterNames" -> Collections.emptyEnumeration();
            default -> null;
        });
        var response = (HttpServletResponse) Proxy.newProxyInstance(loader, new Class[]{HttpServletResponse.class}, (proxy, method, arguments) -> null);
        var passed = new AtomicBoolean();
        filter.doFilter(request, response, (q, r) -> passed.set(true));
        return passed.get();
    }

    @Test
    void testWarning() {
        var messages = TestUnreachableRoutes.warningsWhileSettingUp(new Site() {
            public void setup() {
                get("/never.css", c -> c.print("never reached"));
                group("/after", new Router() {
                    public void setup() {
                        passThrough(PassThrough.AFTER_ROUTES);
                        get("/reached.css", c -> c.print("reached"));
                    }
                });
            }
        });
        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).contains("'/never.css'"), messages.toString());
    }

    @Test
    void testRefused() {
        var site = new Site();
        assertThrows(IllegalArgumentException.class, () -> site.passThrough(null));
        site.deploy();
        assertThrows(RouterAlreadyDeployedException.class, () -> site.passThrough(PassThrough.AFTER_ROUTES));
    }
}
