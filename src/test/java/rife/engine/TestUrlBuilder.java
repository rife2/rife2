/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import rife.test.MockConversation;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class TestUrlBuilder {
    static class UrlSite extends Site {
        final Route item = get("/item", c -> {});
        final Route mapped = get("/mapped", PathInfoHandling.MAP(m -> m.p("id", "\\d+")), c -> {});
        final Route alternatives = get("/wheel", PathInfoHandling.MAP(
            m -> m.t("number/").p("type", "\\d+"),
            m -> m.p("type", "[a-z]+")), c -> {});
    }

    @Test
    void testPathInfoLaterMapping() {
        var site = new UrlSite();
        assertEquals("https://example.com/wheel/number/7", new UrlBuilder("https://example.com/", site.alternatives).param("type", "7").toString());
        assertEquals("https://example.com/wheel/birth", new UrlBuilder("https://example.com/", site.alternatives).param("type", "birth").toString());
        assertEquals("https://example.com/wheel?type=Birth", new UrlBuilder("https://example.com/", site.alternatives).param("type", "Birth").toString());
    }

    @Test
    void testWithoutContext() {
        var site = new UrlSite();
        assertEquals("https://example.com/item?id=3", new UrlBuilder("https://example.com/", site.item).param("id", "3").toString());
        assertEquals("https://example.com/mapped/42", new UrlBuilder("https://example.com/", site.mapped).param("id", "42").toString());
        assertEquals("https://example.com/item#top", new UrlBuilder("https://example.com/", site.item).fragment("top").toString());
    }

    @Test
    void testKeepPathInfo() {
        var conversation = new MockConversation(new Site() {
            final Route other = get("/other", PathInfoHandling.CAPTURE, c -> {});

            public void setup() {
                Element same = c -> c.print(c.urlFor(c.route()).keepPathInfo());
                get("/plain", same);
                get("/capture", PathInfoHandling.CAPTURE, same);
                get("/", PathInfoHandling.MAP(m -> m.t("root").s().p("name")), same);
                get("/encoded", PathInfoHandling.MAP(m -> m.p("name", ".+")), same);
                get("/archive", PathInfoHandling.MAP(m -> m.p("year").s().p("month").s().p("day", "\\d+"), m -> m.p("year").s().p("day")),
                    c -> c.print(c.urlFor(c.route()).keepPathInfo().param("day", "last")));
                get("/static", PathInfoHandling.MAP(m -> m.t("all"), m -> m.p("name")), same);
                get("/without", PathInfoHandling.CAPTURE, c -> c.print(c.urlFor(c.route())));
                get("/to-other", PathInfoHandling.CAPTURE, c -> c.print(c.urlFor(other).keepPathInfo()));
                get("/manual", PathInfoHandling.CAPTURE, c -> c.print(c.urlFor(c.route()).keepPathInfo().pathInfo("set")));
                get("/list", PathInfoHandling.MAP(m -> m.p("name").s().p("offset", "\\d+"), m -> m.p("name")),
                    c -> c.print(c.urlFor(c.route()).keepPathInfo().param("offset", c.parameter("to")).param("x", "y")));
                get("/ordered", PathInfoHandling.MAP(m -> m.t("feed").s().p("name").s().p("offset"), m -> m.p("name").s().p("offset")),
                    c -> c.print(c.urlFor(c.route()).keepPathInfo().param("offset", "20")));
                get("/strict", PathInfoHandling.MAP(m -> m.p("name").s().p("offset", "\\d+"), m -> m.p("offset", "\\d+"), m -> m.t("all")),
                    c -> c.print(c.urlFor(c.route()).keepPathInfo().param("offset", "no")));
                get("/default", PathInfoHandling.MAP(m -> m.t("all"), m -> m.p("name")),
                    c -> c.print(c.urlFor(c.route()).keepPathInfo().param("name", "set")));
                get("/filled", PathInfoHandling.MAP(m -> m.p("name")),
                    c -> c.print(c.urlFor(c.route()).keepPathInfo().param("name", "set")));
            }
        });

        for (var path : List.of("/plain", "/capture", "/capture/a/b", "/capture/a%20%C3%A9%2Fb+c", "/root/1", "/encoded/%E9", "/static/foo", "/static/all")) {
            assertEquals("http://localhost" + path, conversation.doRequest(path).getText());
        }
        assertEquals("http://localhost/capture/a", conversation.doRequest("/capture/a?unrelated=1").getText());
        assertEquals("http://localhost/capture/%22%27%3C%3E%26", conversation.doRequest("/capture/\"'<>&").getText());

        assertEquals("http://localhost/without", conversation.doRequest("/without/a").getText());
        assertEquals("http://localhost/other", conversation.doRequest("/to-other/a").getText());
        assertEquals("http://localhost/manual/set", conversation.doRequest("/manual/a").getText());

        assertEquals("http://localhost/list/foo?offset=20&x=y", conversation.doRequest("/list/foo?to=20").getText());
        assertEquals("http://localhost/list/foo/20?x=y", conversation.doRequest("/list/foo/10?to=20").getText());
        assertEquals("http://localhost/ordered/foo/20", conversation.doRequest("/ordered/foo/10").getText());
        // a value that doesn't fit in the path info
        assertEquals("http://localhost/list/foo?offset=no&x=y", conversation.doRequest("/list/foo/10?to=no").getText());
        // without a value
        assertEquals("http://localhost/list/foo?offset=null&x=y", conversation.doRequest("/list/foo/10").getText());
        // no other mapping has all the values of the request
        assertEquals("http://localhost/archive/2026/12/31?day=last", conversation.doRequest("/archive/2026/12/31").getText());
        assertEquals("http://localhost/strict/foo/10?offset=no", conversation.doRequest("/strict/foo/10").getText());
        assertEquals("http://localhost/strict/10?offset=no", conversation.doRequest("/strict/10").getText());
        assertEquals("http://localhost/default/all?name=set", conversation.doRequest("/default/all").getText());
        assertEquals("http://localhost/default/set", conversation.doRequest("/default/foo").getText());
        assertEquals("http://localhost/filled/set", conversation.doRequest("/filled/foo").getText());
    }
}
