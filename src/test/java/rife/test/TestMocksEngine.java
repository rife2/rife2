/*
 * Copyright 2001-2024 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.test;

import org.junit.jupiter.api.Test;
import rife.config.RifeConfig;
import rife.engine.*;
import rife.ioc.HierarchicalProperties;
import rife.template.TemplateFactory;
import rife.tools.IntegerUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.TimeZone;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

public class TestMocksEngine {
    @Test
    void testSimplePlain() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/simple/plain", c -> {
                    c.setContentType("text/plain");
                    c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                });
            }
        });

        var response = conversation.doRequest("http://localhost/simple/plain");
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());
    }

    @Test
    void testPrettyExceptionStatus() {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setLogEngineExceptions(false);
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    get("/error", c -> {
                        c.setStatus(201);
                        throw new RuntimeException("route failure");
                    });
                }
            });

            var response = conversation.doRequest("http://localhost/error");
            assertEquals(500, response.getStatus());
            assertTrue(response.getText().contains("route failure"));
        }
    }

    @Test
    void testRedirectPermanent() {
        var conversation = new MockConversation(new Site() {
            final Route target = get("/target", c -> c.print("target"));

            public void setup() {
                get("/moved", c -> c.redirectPermanent(target));
                post("/moved", c -> c.redirectPermanent("/target"));
                get("/temporary", c -> c.redirect(target));
            }
        });

        var response = conversation.doRequest("http://localhost/moved");
        assertEquals(301, response.getStatus());
        assertEquals("http://localhost/target", response.getHeader("Location"));

        response = conversation.doRequest("http://localhost/moved", new MockRequest().method(RequestMethod.POST));
        assertEquals(308, response.getStatus());
        assertEquals("/target", response.getHeader("Location"));

        response = conversation.doRequest("http://localhost/temporary");
        assertEquals(302, response.getStatus());
        assertEquals("http://localhost/target", response.getHeader("Location"));
    }

    @Test
    void testPassThroughSuffix() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/robots.txt", c -> c.print("User-agent: *"));
            }
        });

        assertEquals(404, conversation.doRequest("http://localhost/robots.txt").getStatus());

        var without_txt = new HashSet<>(RifeConfig.engine().getPassThroughSuffixes());
        without_txt.remove("txt");
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setPassThroughSuffixes(without_txt);
            var response = conversation.doRequest("http://localhost/robots.txt");
            assertEquals(200, response.getStatus());
            assertEquals("User-agent: *", response.getText());
        }
    }

    @Test
    void testSetupProperties() {
        System.setProperty("TestMocksEngine.system", "leaked");
        try {
            var properties = new HierarchicalProperties().put("setting", "value");
            var conversation = new MockConversation(new Site() {
                String setting_;
                String system_;

                public void setup() {
                    setting_ = properties().getValueString("setting");
                    system_ = properties().getValueString("TestMocksEngine.system");
                    get("/setting", c -> c.print(setting_ + ":" + system_));
                }
            }, properties);

            assertSame(properties, conversation.properties());
            assertEquals("value:null", conversation.doRequest("/setting").getText());
        } finally {
            System.clearProperty("TestMocksEngine.system");
        }
    }

    @Test
    void testPrettyInitExceptionStatus() {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setLogEngineExceptions(false);
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    throw new RuntimeException("setup failure");
                }
            });

            var response = conversation.doRequest("http://localhost/anything");
            assertEquals(500, response.getStatus());
            assertTrue(response.getText().contains("setup failure"));
        }
    }

    @Test
    void testSimpleHtml() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/simple/html", c -> c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo()));
            }
        });

        var response = conversation.doRequest("http://localhost/simple/html");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());
    }

    @Test
    void testSimpleHead() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = head("/simple/plain", c -> c.setContentType("text/plain"));
            }
        });

        MockResponse response = conversation.doRequest("http://localhost/simple/plain",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());

        response = conversation.doRequest("http://localhost/simple/plain");
        assertEquals(404, response.getStatus());
    }

    @Test
    void testGetAnswersHead() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/page", c -> {
                    c.setContentType("text/plain");
                    c.addHeader("X-Method", c.method().name());
                    c.addCookie(new CookieBuilder("visited", "yes"));
                    c.print("page");
                });
                get("/info", PathInfoHandling.CAPTURE, c -> c.print("info:" + c.pathInfo()));
                get("/explicit-after", c -> c.addHeader("X-Route", "get"));
                head("/explicit-after", c -> c.addHeader("X-Route", "head"));
                head("/explicit-before", c -> c.addHeader("X-Route", "head"));
                get("/explicit-before", c -> c.addHeader("X-Route", "get"));
                post("/post", c -> c.print("post"));
                head("/prefix", PathInfoHandling.CAPTURE, c -> c.addHeader("X-Route", "head"));
                get("/prefix/page", c -> c.addHeader("X-Route", "get"));
            }
        });

        var head = new MockRequest().method(RequestMethod.HEAD);
        var response = conversation.doRequest("/page", head);
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("HEAD", response.getHeader("X-Method"));
        assertEquals(List.of("visited"), response.getNewCookieNames());
        assertEquals("", response.getText());
        assertEquals(0, response.getBytes().length);

        assertEquals("page", conversation.doRequest("/page").getText());

        response = conversation.doRequest("/info/more", new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());

        assertEquals("head", conversation.doRequest("/explicit-after", new MockRequest().method(RequestMethod.HEAD)).getHeader("X-Route"));
        assertEquals("head", conversation.doRequest("/explicit-before", new MockRequest().method(RequestMethod.HEAD)).getHeader("X-Route"));
        assertEquals("get", conversation.doRequest("/explicit-after").getHeader("X-Route"));
        assertEquals("get", conversation.doRequest("/explicit-before").getHeader("X-Route"));

        assertEquals(404, conversation.doRequest("/post", new MockRequest().method(RequestMethod.HEAD)).getStatus());

        assertEquals("head", conversation.doRequest("/prefix/page", new MockRequest().method(RequestMethod.HEAD)).getHeader("X-Route"));
        assertEquals("get", conversation.doRequest("/prefix/page").getHeader("X-Route"));
    }

    @Test
    void testTrailingSlash() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/plain", c -> c.print("plain"));
                get("/both", c -> c.print("both plain"));
                get("/both", PathInfoHandling.CAPTURE, c -> c.print("both path info:" + c.pathInfo()));
                get("/slash/", PathInfoHandling.CAPTURE, c -> c.print("slash path info:" + c.pathInfo()));
                get("/slash", c -> c.print("slash plain"));
                fallback(c -> c.print("fallback"));
            }
        });

        assertEquals("fallback", conversation.doRequest("/plain/").getText());
        assertEquals("both path info:", conversation.doRequest("/both/").getText());
        assertEquals("slash path info:", conversation.doRequest("/slash/").getText());
    }

    @Test
    void testSimpleHeadGet() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headGet("/simple/plain", c -> {
                    c.setContentType("text/plain");
                    if (c.request().getMethod() != RequestMethod.HEAD) {
                        c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                    }
                });
            }
        });

        MockResponse response = conversation.doRequest("http://localhost/simple/plain");
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());

        response = conversation.doRequest("http://localhost/simple/plain",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("", response.getText());
    }

    @Test
    void testSimpleHeadPost() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headPost("/simple/plain", c -> {
                    c.setContentType("text/plain");
                    if (c.request().getMethod() != RequestMethod.HEAD) {
                        c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                    }
                });
            }
        });

        var response = conversation.doRequest("http://localhost/simple/plain",
            new MockRequest().method(RequestMethod.POST));
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());

        response = conversation.doRequest("http://localhost/simple/plain",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("", response.getText());
    }

    @Test
    void testSimpleHeadGetPost() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headGetPost("/simple/plain", c -> {
                    c.setContentType("text/plain");
                    if (c.request().getMethod() != RequestMethod.HEAD) {
                        c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                    }
                });
            }
        });

        MockResponse response = conversation.doRequest("http://localhost/simple/plain");
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());

        response = conversation.doRequest("http://localhost/simple/plain",
            new MockRequest().method(RequestMethod.POST));
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());

        response = conversation.doRequest("http://localhost/simple/plain",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("text/plain; charset=UTF-8", response.getContentType());
        assertEquals("", response.getText());
    }

    @Test
    void testSimplePathInfo() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/simple/pathinfo", PathInfoHandling.CAPTURE, c -> c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo()));
            }
        });

        MockResponse response;

        response = conversation.doRequest("http://localhost/simple/pathinfo/some/path");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:some/path", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfo/");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfo");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfo/another_path_info");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:another_path_info", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfoddd");
        assertEquals(404, response.getStatus());
    }

    @Test
    void testSimpleHeadGetPathInfo() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headGet("/simple/pathinfo", PathInfoHandling.CAPTURE,
                    c -> {
                        if (c.request().getMethod() != RequestMethod.HEAD) {
                            c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                        }
                    });
            }
        });

        MockResponse response = conversation.doRequest("http://localhost/simple/pathinfo/some/path");
        assertEquals(200, response.getStatus());
        assertEquals("Just some text 127.0.0.1:some/path", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfo/some/path",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());
    }

    @Test
    void testSimpleHeadPostPathInfo() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headPost("/simple/pathinfo", PathInfoHandling.CAPTURE,
                    c -> {
                        if (c.request().getMethod() != RequestMethod.HEAD) {
                            c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                        }
                    });
            }
        });

        MockResponse response = conversation.doRequest("http://localhost/simple/pathinfo/some/path",
            new MockRequest().method(RequestMethod.POST));
        assertEquals(200, response.getStatus());
        assertEquals("Just some text 127.0.0.1:some/path", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfo/some/path",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());
    }

    @Test
    void testSimpleHeadGetPostPathInfo() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headGetPost("/simple/pathinfo", PathInfoHandling.CAPTURE,
                    c -> {
                        if (c.request().getMethod() != RequestMethod.HEAD) {
                            c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                        }
                    });
            }
        });

        MockResponse response = conversation.doRequest("http://localhost/simple/pathinfo/some/path");
        assertEquals(200, response.getStatus());
        assertEquals("Just some text 127.0.0.1:some/path", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfo/some/path",
            new MockRequest().method(RequestMethod.POST));
        assertEquals(200, response.getStatus());
        assertEquals("Just some text 127.0.0.1:some/path", response.getText());

        response = conversation.doRequest("http://localhost/simple/pathinfo/some/path",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());
    }

    @Test
    void testPathInfoMapping() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/pathinfo/map", PathInfoHandling.MAP(m -> m.t("text").s().p("param1").s().t("x").p("param2", "\\d+")), c -> {
                    c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                    c.print(":" + c.parameter("param1"));
                    c.print(":" + c.parameter("param2"));
                });
            }
        });

        MockResponse response;

        response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/val1/x4321:val1:4321", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/ddd");
        assertEquals(404, response.getStatus());
    }

    @Test
    void testPathInfoMappingWithCapturingGroups() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/pathinfo/groups", PathInfoHandling.MAP(m -> m.p("slug", "([a-z]+)(-[a-z]+)*").s().p("id", "\\d+")),
                    c -> c.print(c.parameter("slug") + ":" + c.parameter("id")));
            }
        });

        assertEquals("hello-big-world:42", conversation.doRequest("http://localhost/pathinfo/groups/hello-big-world/42").getText());
    }

    @Test
    void testHeadGetPathInfoMapping() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headGet("/pathinfo/map", PathInfoHandling.MAP(m ->
                        m.t("text").s().p("param1").s().t("x").p("param2", "\\d+")),
                    c -> {
                        c.setContentType("text/html");
                        if (c.request().getMethod() != RequestMethod.HEAD) {
                            c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                            c.print(":" + c.parameter("param1"));
                            c.print(":" + c.parameter("param2"));
                        }
                    });
            }
        });

        var response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/val1/x4321:val1:4321", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/ddd");
        assertEquals(404, response.getStatus());
    }

    @Test
    void testHeadPostPathInfoMapping() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headGetPost("/pathinfo/map", PathInfoHandling.MAP(m ->
                        m.t("text").s().p("param1").s().t("x").p("param2", "\\d+")),
                    c -> {
                        c.setContentType("text/html");
                        if (c.request().getMethod() != RequestMethod.HEAD) {
                            c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                            c.print(":" + c.parameter("param1"));
                            c.print(":" + c.parameter("param2"));
                        }
                    });
            }
        });

        var response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321",
            new MockRequest().method(RequestMethod.POST));
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/val1/x4321:val1:4321", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/ddd");
        assertEquals(404, response.getStatus());
    }

    @Test
    void testHeadGetPostPathInfoMapping() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var ignore = headGetPost("/pathinfo/map", PathInfoHandling.MAP(
                        m -> m.t("text").s().p("param1").s().t("x").p("param2", "\\d+")),
                    c -> {
                        if (c.request().getMethod() != RequestMethod.HEAD) {
                            c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                            c.print(":" + c.parameter("param1"));
                            c.print(":" + c.parameter("param2"));
                        }
                    });
            }
        });

        var response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/val1/x4321:val1:4321", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321",
            new MockRequest().method(RequestMethod.POST));
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/val1/x4321:val1:4321", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321",
            new MockRequest().method(RequestMethod.HEAD));
        assertEquals(200, response.getStatus());
        assertEquals("", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/ddd");
        assertEquals(404, response.getStatus());
    }

    @Test
    void testPathInfoMappingMultiple() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/pathinfo/map",
                    PathInfoHandling.MAP(
                        m -> m.t("text").s().p("param1"),
                        m -> m.t("text").s().p("param1").s().t("x").p("param2", "\\d+")
                    ), c -> {
                        c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                        c.print(":" + c.parameter("param1"));
                        c.print(":" + c.parameter("param2"));
                    });
            }
        });

        MockResponse response;

        response = conversation.doRequest("http://localhost/pathinfo/map/text/val1/x4321");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/val1/x4321:val1:4321", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/text/val1");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/val1:val1:null", response.getText());

        response = conversation.doRequest("http://localhost/pathinfo/map/ddd");
        assertEquals(404, response.getStatus());
    }

    @Test
    void testPathInfoMappingUrlGeneration() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var path_info = get("/pathinfo/map", PathInfoHandling.MAP(m -> m.t("text").s().p("param1").s().t("x").p("param2", "\\d+")), c -> {
                    c.print("Just some text " + c.remoteAddr() + ":" + c.pathInfo());
                    c.print(":" + c.parameter("param1"));
                    c.print(":" + c.parameter("param2"));
                });
                get("/", c ->
                    c.print(c.urlFor(path_info).param("param1", "v1").param("param2", "412"))
                );
            }
        });

        MockResponse response;

        response = conversation.doRequest("http://localhost/");
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("http://localhost/pathinfo/map/text/v1/x412", response.getText());

        response = conversation.doRequest(response.getText());
        assertEquals(200, response.getStatus());
        assertEquals("text/html; charset=UTF-8", response.getContentType());
        assertEquals("Just some text 127.0.0.1:text/v1/x412:v1:412", response.getText());
    }

    @Test
    void testHeaders() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/headers", c -> {
                    c.addHeader("Content-Disposition", "attachment; filename=thefile.zip");
                    var cal = Calendar.getInstance(TimeZone.getTimeZone("GMT"));
                    cal.set(2002, Calendar.OCTOBER, 25, 19, 20, 58);
                    c.addDateHeader("DateHeader", cal.getTimeInMillis());
                    c.addHeader("IntHeader", 1212);

                    c.print("headers");
                });
            }
        });

        var response = conversation.doRequest("http://localhost/headers");
        assertEquals(200, response.getStatus());

        assertTrue(response.getHeaderNames().size() > 3);
        assertEquals("attachment; filename=thefile.zip", response.getHeader("Content-Disposition"));
        assertEquals("Fri, 25 Oct 2002 19:20:58 GMT", response.getHeader("DateHeader"));
        assertEquals("1212", response.getHeader("IntHeader"));
    }

    @Test
    void testWrongServerRootUrl() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/simple/html", c -> c.print("Just some text " + c.remoteAddr() + ":" + c.remoteHost() + ":" + c.pathInfo()));
            }
        });

        assertNull(conversation.doRequest("http://10.0.0.1/simple/html"));
    }

    // a server leaves the default port of either scheme out of its links
    @Test
    void testTheDefaultPortIsLeftOutOfTheRootUrl() {
        var site = new Site() {
            public void setup() {
                get("/root", c -> c.print(c.webappRootUrl()));
            }
        };

        assertEquals("https://localhost/", new MockConversation(site).scheme("https").serverPort(443).doRequest("/root").getText());
        assertEquals("http://localhost/", new MockConversation(site).scheme("http").serverPort(80).doRequest("/root").getText());
        assertEquals("https://localhost:8443/", new MockConversation(site).scheme("https").serverPort(8443).doRequest("/root").getText());
    }

    @Test
    void testAFullUrlMatchesTheConversationWithOrWithoutItsDefaultPort() {
        var site = new Site() {
            public void setup() {
                get("/p", c -> c.print("p"));
                get("/", c -> c.print("home"));
            }
        };

        var https = new MockConversation(site).scheme("https").serverPort(443);
        assertEquals("p", https.doRequest("https://localhost/p").getText());
        assertEquals("p", https.doRequest("https://localhost:443/p").getText());
        assertEquals("p", https.doRequest("https://localhost:443/p?a=1").getText());
        assertEquals("home", https.doRequest("https://localhost").getText());
        assertEquals("home", https.doRequest("https://localhost?a=1").getText());
        assertEquals("home", https.doRequest("https://localhost;jsessionid=abc").getText());
        assertEquals("home", https.doRequest("https://localhost#top").getText());
        assertEquals("p", https.doRequest("HTTPS://LOCALHOST/p").getText());
        assertNull(https.doRequest("https://localhost:8443/p"));
        assertNull(https.doRequest("https://localhostx/p"));
        assertNull(https.doRequest("https://localhost.example.com/p"));
        assertNull(https.doRequest("http://localhost/p"));

        var http = new MockConversation(site);
        assertEquals("p", http.doRequest("http://localhost/p").getText());
        assertEquals("p", http.doRequest("http://localhost:80/p").getText());
        assertNull(http.doRequest("http://localhost:9999/p"));

        var other = new MockConversation(site).serverPort(8080);
        assertEquals("p", other.doRequest("http://localhost:8080/p").getText());
        assertNull(other.doRequest("http://localhost/p"));
        assertNull(other.doRequest("http://localhost:80801/p"));
    }

    @Test
    void testAPathWithAnAddressInItsQueryIsntAFullUrl() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/login", c -> c.print("login " + c.parameter("next")));
                get("/go", PathInfoHandling.CAPTURE, c -> c.print("go " + c.pathInfo()));
            }
        });

        assertEquals("login https://localhost/account", conversation.doRequest("/login?next=https://localhost/account").getText());
        assertEquals("login https://example.com/", conversation.doRequest("http://localhost/login?next=https://example.com/").getText());
        assertEquals("login null", conversation.doRequest("/login#https://example.com/").getText());
        assertEquals("login https://localhost/account", conversation.doRequest("login?next=https://localhost/account").getText());
        assertEquals("login null", conversation.doRequest("login#https://example.com/").getText());
        assertEquals("go https://example.com", conversation.doRequest("/go/https://example.com").getText());
        assertEquals("login https://localhost/account", conversation.doRequest("login?next=https://localhost/account#top").getText());
        // a single slash doesn't make it a full URL, so it's routed as a path
        assertEquals(404, conversation.doRequest("https:/localhost/login").getStatus());
        assertNull(conversation.doRequest("https://example.com/login?next=http://localhost/"));
    }

    // a hash route can hold a question mark that isn't the start of a query
    @Test
    void testALinkWithAQuestionMarkInItsFragmentIsParsed() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/page", c -> c.print("<a href=\"#/items?id=1\">route</a><a href=\"/list?page=2#/items?id=1\">list</a>"));
            }
        });

        var links = conversation.doRequest("/page").getParsedHtml().getLinks();
        assertEquals(0, links.get(0).getParameters().size());
        assertArrayEquals(new String[]{"2"}, links.get(1).getParameters().get("page"));
        assertEquals(1, links.get(1).getParameters().size());
    }

    @Test
    void testALinkOnHttpsCanBeFollowed() {
        var site = new Site() {
            Route target;

            public void setup() {
                target = get("/target", c -> c.print("arrived"));
                get("/go", c -> c.redirect(c.urlFor(target)));
            }
        };

        var conversation = new MockConversation(site).scheme("https").serverPort(443);
        var location = conversation.doRequest("/go").getHeader("Location");
        assertEquals("https://localhost/target", location);
        assertEquals("arrived", conversation.doRequest(location).getText());
    }

    @Test
    void testCookies() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/cookies1", c -> {
                    if (c.hasCookie("cookie1") &&
                        c.hasCookie("cookie2") &&
                        c.hasCookie("cookie3")) {
                        c.addCookie(new CookieBuilder("cookie3", c.cookieValue("cookie1")));
                        c.addCookie(new CookieBuilder("cookie4", c.cookieValue("cookie2")));
                    }

                    c.print("source");
                });

                get("/cookies2", c -> c.print(c.cookieValue("cookie2") + "," + c.cookieValue("cookie3") + "," + c.cookieValue("cookie4")));
            }
        });
        conversation
            .cookie("cookie1", "this is the first cookie")
            .cookie("cookie2", "this is the second cookie")
            .cookie("cookie3", "this is the third cookie");

        var response = conversation.doRequest("/cookies1");

        // check if the correct cookies were returned
        assertEquals("this is the first cookie", conversation.getCookie("cookie3").getValue());
        assertEquals("this is the second cookie", conversation.getCookie("cookie4").getValue());

        // new page with cookie context
        conversation.cookie("cookie4", "this is the fourth cookie");
        response = conversation.doRequest("/cookies2");
        assertEquals("this is the second cookie,this is the first cookie,this is the fourth cookie", response.getText());
    }

    @Test
    void testContentlength() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/contentlength", c -> {
                    var out = "this goes out";
                    c.setContentLength(out.length());
                    var outputstream = c.outputStream();
                    outputstream.write(out.getBytes(StandardCharsets.ISO_8859_1));
                });
            }
        });

        var response = conversation.doRequest("/contentlength");
        assertEquals(13, response.getContentLength());
        assertEquals("this goes out", response.getText());
    }

    @Test
    void testDynamicContenttype() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/dynamiccontenttype", c -> {
                    switch (c.parameter("switch")) {
                        case "text" -> c.setContentType("text/plain");
                        case "html" -> c.setContentType("text/html");
                    }
                });
            }
        });

        assertEquals("text/plain; charset=UTF-8", conversation.doRequest("/dynamiccontenttype?switch=text").getContentType());
        assertEquals("text/html; charset=UTF-8", conversation.doRequest("/dynamiccontenttype?switch=html").getContentType());
    }

    @Test
    void testBinary() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/binary", c -> c.outputStream().write(IntegerUtils.intToBytes(87634675)));
            }
        });

        var response = conversation.doRequest("/binary");
        var integer_bytes = response.getBytes();
        assertEquals(87634675, IntegerUtils.bytesToInt(integer_bytes));
    }

    @Test
    void testPrintAndWriteBuffer() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/printandwrite_buffer", c -> {
                    c.enableTextBuffer(true);

                    c.print("print1");
                    c.outputStream().write("write2".getBytes(c.response().getCharacterEncoding()));
                    c.print("print3");
                    c.outputStream().write("write4".getBytes(c.response().getCharacterEncoding()));
                });
            }
        });

        assertEquals("write2write4print1print3", conversation.doRequest("/printandwrite_buffer").getText());
    }

    @Test
    void testPrintAndWriteNoBuffer() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/printandwrite_nobuffer", c -> {
                    c.enableTextBuffer(false);

                    c.print("print1");
                    c.outputStream().write("write2".getBytes(c.response().getCharacterEncoding()));
                    c.print("print3");
                    c.outputStream().write("write4".getBytes(c.response().getCharacterEncoding()));
                });
            }
        });

        assertEquals("print1write2print3write4", conversation.doRequest("/printandwrite_nobuffer").getText());
    }

    @Test
    void testGenerateForm() {
        var conversation = new MockConversation(new GenerateFormSite());
        assertEquals(TemplateFactory.HTML.get("formbuilder_fields_out_constrained_values").getContent(), conversation.doRequest("/form").getText());
        assertEquals(TemplateFactory.HTML.get("formbuilder_fields").getContent(), conversation.doRequest("/form?remove=1").getText());
    }

    @Test
    void testGenerateFormPrefix() {
        var conversation = new MockConversation(new GenerateFormSite());
        assertEquals(TemplateFactory.HTML.get("formbuilder_form_prefix_out_constrained_values").getContent(), conversation.doRequest("/form?prefix=1").getText());
        assertEquals(TemplateFactory.HTML.get("formbuilder_form_prefix").getContent(), conversation.doRequest("/form?prefix=1&remove=1").getText());
    }

    @Test
    void testGenerateEmptyForm() {
        var conversation = new MockConversation(new GenerateEmptyFormSite());
        assertEquals(TemplateFactory.HTML.get("formbuilder_fields_out_constrained_empty").getContent(), conversation.doRequest("/form_empty").getText());
        assertEquals(TemplateFactory.HTML.get("formbuilder_fields").getContent(), conversation.doRequest("/form_empty?remove=1").getText());
    }

    @Test
    void testGenerateEmptyFormPrefix() {
        var conversation = new MockConversation(new GenerateEmptyFormSite());
        assertEquals(TemplateFactory.HTML.get("formbuilder_form_prefix_out_constrained_empty").getContent(), conversation.doRequest("/form_empty?prefix=1").getText());
        assertEquals(TemplateFactory.HTML.get("formbuilder_form_prefix").getContent(), conversation.doRequest("/form_empty?prefix=1&remove=1").getText());
    }


    @Test
    void testFallbacks() {
        var conversation = new MockConversation(new FallbacksSite());

        assertEquals("/one", conversation.doRequest("/one").getText());
        assertEquals("/two", conversation.doRequest("/two").getText());
        assertEquals("fallback1", conversation.doRequest("/ones").getText());
        assertEquals("/two", conversation.doRequest("/two/info").getText());
        assertEquals("fallback1", conversation.doRequest("/twos").getText());

        assertEquals("fallback1", conversation.doRequest("/prefix1").getText());
        assertEquals("/prefix1/three", conversation.doRequest("/prefix1/three").getText());
        assertEquals("fallback1", conversation.doRequest("/prefix1/threes").getText());

        assertEquals("fallback2", conversation.doRequest("/prefix1/prefix2").getText());
        assertEquals("/prefix1/prefix2/four", conversation.doRequest("/prefix1/prefix2/four").getText());
        assertEquals("fallback2", conversation.doRequest("/prefix1/prefix2/fours").getText());

        assertEquals("fallback4", conversation.doRequest("/prefix1/prefix2/prefix3").getText());
        assertEquals("/prefix1/prefix2/prefix3/five", conversation.doRequest("/prefix1/prefix2/prefix3/five").getText());
        assertEquals("/prefix1/prefix2/prefix3/five", conversation.doRequest("/prefix1/prefix2/prefix3/five/info").getText());
        assertEquals("fallback4", conversation.doRequest("/prefix1/prefix2/prefix3/fives").getText());

        assertEquals("/prefix1/prefix2/six", conversation.doRequest("/prefix1/prefix2/six").getText());
        assertEquals("fallback2", conversation.doRequest("/prefix1/prefix2/sixs").getText());

        assertEquals("/seven", conversation.doRequest("/seven").getText());
        assertEquals("fallback1", conversation.doRequest("/sevens").getText());
    }

    @Test
    void testQueryParametersMatchServers()
    throws Exception {
        var site = new Site() {
            public void setup() {
                get("/params", c -> c.print(c.parameter("plus") + "|" + c.parameter("padded") + "|" + c.parameter("flag")));
            }
        };
        var query = "/params?plus=a+b%2Bc&padded=YWI=&flag";
        var expected = "a b+c|YWI=|";

        assertEquals(expected, new MockConversation(site).doRequest(query).getText());
        try (final var server = new TestServerRunner(site)) {
            assertEquals(expected, getText("http://localhost:8181" + query));
        }
        try (final var server = new TestTomcatRunner(site)) {
            assertEquals(expected, getText("http://localhost:8282" + query));
        }
    }

    private static String getText(String url)
    throws Exception {
        var request = HttpRequest.newBuilder(new URI(url)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).body();
    }

    @Test
    void testRequestsAfterDestroy() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/status", c -> {
                    c.session().setAttribute("seen", "yes");
                    c.print("up");
                });
                get("/seen", c -> c.print(c.session().attribute("seen")));
            }
        });
        conversation.doRequest("/status");
        conversation.destroy();
        // a conversation keeps routing and keeps its sessions after it was destroyed
        assertEquals("up", conversation.doRequest("/status").getText());
        assertEquals("yes", conversation.doRequest("/seen").getText());
    }

    @Test
    void testCookieValuesStayUnchecked() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/set", c -> c.addCookie(new CookieBuilder("search", "two words")));
            }
        });
        conversation.doRequest("/set");
        assertEquals("two words", conversation.getCookieValue("search"));
    }

    @Test
    void testReusedRequest() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/echo", c -> c.print(c.parameter("v")));
            }
        });
        var request = new MockRequest().parameter("v", "set");
        assertEquals("set", conversation.doRequest("/echo", request).getText());
        assertEquals("set", conversation.doRequest("/echo?v=url", request).getText());
    }

    @Test
    void testSessionCookie() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/session", c -> c.print(c.session().isNew()));
            }
        }).contextPath("/ctx");
        assertEquals("true", conversation.doRequest("/session").getText());
        var cookie = conversation.getCookie("JSESSIONID");
        assertEquals("/", cookie.getPath());
        assertFalse(cookie.isHttpOnly());
        assertEquals("false", conversation.doRequest("/session").getText());
    }

    @Test
    void testSessionUrlsAndTimeout() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/create", c -> c.print(c.session().id() + "|" + c.response().encodeURL("/next") + "|" + c.session().maxInactiveInterval()));
            }
        });
        var parts = conversation.doRequest("/create").getText().split("\\|");
        // a conversation keeps session ids in URLs and its sessions don't time out
        assertEquals("/next;jsessionid=" + parts[0], parts[1]);
        assertEquals("0", parts[2]);
    }

    @Test
    void testMockRequestNeedsConversation() {
        try (var runner = new SiteRunner().start(new Site())) {
            assertThrows(IllegalStateException.class, () -> runner.handle("/", new MockRequest()));
        }
    }

    @Test
    void testCancelledRequestHandledAgain() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/echo", c -> c.print("echo"));
            }
        });
        var request = new MockRequest();
        assertEquals("echo", conversation.doRequest("/echo", request).getText());
        request.cancel();
        assertEquals("echo", conversation.doRequest("/echo", request).getText());
    }

    @Test
    void testNoStaticFiles() {
        var conversation = new MockConversation(new Site());
        // the file is in META-INF/resources of the test classpath
        assertEquals(404, conversation.doRequest("/site-runner-webjar.txt").getStatus());
    }

    @Test
    void testAFormWithoutAnActionGoesToItsPage() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                route("/form", c -> c.print("<html><body>" + c.method() + " " + new TreeSet<>(c.parameterNames()) +
                                            "<form name='post' method='post'><input type='text' name='a' value='1'></form>" +
                                            "<form name='get' action=''><input type='text' name='b' value='2'></form></body></html>"));
            }
        });

        for (var url : List.of("/form?page=3", "http://localhost/form?page=3")) {
            var html = conversation.doRequest(url).getParsedHtml();
            var post = html.getFormWithName("post");
            assertNull(post.getAction());
            assertTrue(post.submit().getText().contains("POST [a, page]"));
            // the form that comes back is on the same page
            assertTrue(post.submit().getParsedHtml().getFormWithName("post").submit().getText().contains("POST [a, page]"));

            // GET is what a form uses without a method, and its parameters replace the query
            var get = html.getFormWithName("get");
            assertNull(get.getMethod());
            assertTrue(get.submit().getText().contains("GET [b]"));
        }
    }
}
