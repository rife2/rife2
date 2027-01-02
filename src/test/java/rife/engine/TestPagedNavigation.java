package rife.engine;

import org.htmlunit.ElementNotFoundException;
import org.htmlunit.WebClient;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Test;
import rife.test.MockConversation;
import rife.web.PagedNavigation;

import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TestPagedNavigation {
    HtmlPage page = null;

    @Test
    void testExtraParametersRideAlong()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/carried", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterInt("offset");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 80, 10, offset, 3, "offset",
                        java.util.Map.of("filter", new String[]{"kept"}));
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                page = webClient.getPage("http://localhost:8181/carried");
                var response = page.getWebResponse().getContentAsString();
                // every link keeps the extra parameter next to its own offset
                assertTrue(response.contains("?filter=kept&offset=10") ||
                           response.contains("?offset=10&filter=kept"), response);
                page = page.getAnchorByText("next").click();
                var next = page.getWebResponse().getContentAsString();
                assertTrue(next.startsWith("10 : "), next);
                assertTrue(next.contains("filter=kept&offset=20") ||
                           next.contains("offset=20&filter=kept"), next);
            }
        }
    }

    @Test
    void testPathInfoIsKept() {
        Element list = c -> {
            var t = c.template("paged_navigation");
            t.setValue("offset", "");
            PagedNavigation.generate(c, t, 80, 10, c.parameterInt("offset"), 1);
            c.print(t.getBlock("content"));
        };
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/captured", PathInfoHandling.CAPTURE, list);
                get("/category", PathInfoHandling.MAP(m -> m.p("name").s().p("offset", "\\d+"), m -> m.p("name")), list);
            }
        });

        // first, previous, next, last and the absolute ranges
        for (var path : List.of("/captured/foo", "/category/foo")) {
            assertEquals(List.of(0, 10, 30, 70, 10, 30).stream().map(offset -> "http://localhost" + path + "?offset=" + offset).toList(),
                links(conversation.doRequest(path + "?offset=20").getText()));
        }
        assertEquals(List.of(0, 10, 30, 70, 10, 30).stream().map(offset -> "http://localhost/category/foo/" + offset).toList(),
            links(conversation.doRequest("/category/foo/20").getText()));
        assertEquals("http://localhost/captured/%22%3E%3Cb%3E?offset=10", links(conversation.doRequest("/captured/\"><b>").getText()).get(0));
    }

    private static List<String> links(String html) {
        return Pattern.compile("href=\"([^\"]*)\"").matcher(html).results().map(match -> match.group(1)).toList();
    }

    @Test
    void testDefaults()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/defaults", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterInt("offset");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 80, 10, offset, 3);
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                // check the 'next' link
                page = webClient.getPage("http://localhost:8181/defaults");
                var response0 = page.getWebResponse().getContentAsString();
                assertEquals(response0, "0 : Pages: 8 ( first prev <a href=\"http://localhost:8181/defaults?offset=10\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  1  <a href=\"http://localhost:8181/defaults?offset=10\">2</a>  <a href=\"http://localhost:8181/defaults?offset=20\">3</a>  <a href=\"http://localhost:8181/defaults?offset=30\">4</a>  ...  )");
                page = page.getAnchorByText("next").click();
                var response10 = page.getWebResponse().getContentAsString();
                assertEquals(response10, "10 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=0\">prev</a> <a href=\"http://localhost:8181/defaults?offset=20\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  <a href=\"http://localhost:8181/defaults?offset=0\">1</a>  2  <a href=\"http://localhost:8181/defaults?offset=20\">3</a>  <a href=\"http://localhost:8181/defaults?offset=30\">4</a>  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  ...  )");
                page = page.getAnchorByText("next").click();
                var response20 = page.getWebResponse().getContentAsString();
                assertEquals(response20, "20 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=10\">prev</a> <a href=\"http://localhost:8181/defaults?offset=30\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  <a href=\"http://localhost:8181/defaults?offset=0\">1</a>  <a href=\"http://localhost:8181/defaults?offset=10\">2</a>  3  <a href=\"http://localhost:8181/defaults?offset=30\">4</a>  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  <a href=\"http://localhost:8181/defaults?offset=50\">6</a>  ...  )");
                page = page.getAnchorByText("next").click();
                var response30 = page.getWebResponse().getContentAsString();
                assertEquals(response30, "30 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=20\">prev</a> <a href=\"http://localhost:8181/defaults?offset=40\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  <a href=\"http://localhost:8181/defaults?offset=0\">1</a>  <a href=\"http://localhost:8181/defaults?offset=10\">2</a>  <a href=\"http://localhost:8181/defaults?offset=20\">3</a>  4  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  <a href=\"http://localhost:8181/defaults?offset=50\">6</a>  <a href=\"http://localhost:8181/defaults?offset=60\">7</a>  ...  )");
                page = page.getAnchorByText("next").click();
                var response40 = page.getWebResponse().getContentAsString();
                assertEquals(response40, "40 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=30\">prev</a> <a href=\"http://localhost:8181/defaults?offset=50\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  ...  <a href=\"http://localhost:8181/defaults?offset=10\">2</a>  <a href=\"http://localhost:8181/defaults?offset=20\">3</a>  <a href=\"http://localhost:8181/defaults?offset=30\">4</a>  5  <a href=\"http://localhost:8181/defaults?offset=50\">6</a>  <a href=\"http://localhost:8181/defaults?offset=60\">7</a>  <a href=\"http://localhost:8181/defaults?offset=70\">8</a>  )");
                page = page.getAnchorByText("next").click();
                var response50 = page.getWebResponse().getContentAsString();
                assertEquals(response50, "50 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=40\">prev</a> <a href=\"http://localhost:8181/defaults?offset=60\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  ...  <a href=\"http://localhost:8181/defaults?offset=20\">3</a>  <a href=\"http://localhost:8181/defaults?offset=30\">4</a>  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  6  <a href=\"http://localhost:8181/defaults?offset=60\">7</a>  <a href=\"http://localhost:8181/defaults?offset=70\">8</a>  )");
                page = page.getAnchorByText("next").click();
                var response60 = page.getWebResponse().getContentAsString();
                assertEquals(response60, "60 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=50\">prev</a> <a href=\"http://localhost:8181/defaults?offset=70\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  ...  <a href=\"http://localhost:8181/defaults?offset=30\">4</a>  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  <a href=\"http://localhost:8181/defaults?offset=50\">6</a>  7  <a href=\"http://localhost:8181/defaults?offset=70\">8</a>  )");
                page = page.getAnchorByText("next").click();
                var response70 = page.getWebResponse().getContentAsString();
                assertEquals(response70, "70 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=60\">prev</a> next last |  ...  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  <a href=\"http://localhost:8181/defaults?offset=50\">6</a>  <a href=\"http://localhost:8181/defaults?offset=60\">7</a>  8  )");
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("next"));

                // check the 'previous' link
                page = page.getAnchorByText("prev").click();
                assertEquals(response60, page.getWebResponse().getContentAsString());
                page = page.getAnchorByText("prev").click();
                assertEquals(response50, page.getWebResponse().getContentAsString());
                page = page.getAnchorByText("prev").click();
                assertEquals(response40, page.getWebResponse().getContentAsString());
                page = page.getAnchorByText("prev").click();
                assertEquals(response30, page.getWebResponse().getContentAsString());
                page = page.getAnchorByText("prev").click();
                assertEquals(response20, page.getWebResponse().getContentAsString());
                page = page.getAnchorByText("prev").click();
                assertEquals(response10, page.getWebResponse().getContentAsString());
                page = page.getAnchorByText("prev").click();
                assertEquals(response0, page.getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("prev"));

                // check the 'last' and 'first' links
                assertEquals(response0, page.getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("last").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("first"));
                page = page.getAnchorByText("next").click();
                assertEquals(response10, page.getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("last").click().getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("first").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response20, page.getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("last").click().getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("first").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response30, page.getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("last").click().getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("first").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response40, page.getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("last").click().getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("first").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response50, page.getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("last").click().getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("first").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response60, page.getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("last").click().getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("first").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response70, page.getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("last"));
                page = page.getAnchorByText("first").click();
                assertEquals(response0, page.getWebResponse().getContentAsString());

                // check the absolute links
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("1"));
                assertEquals(response10, page.getAnchorByText("2").click().getWebResponse().getContentAsString());
                assertEquals(response20, page.getAnchorByText("3").click().getWebResponse().getContentAsString());
                assertEquals(response30, page.getAnchorByText("4").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("5"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("6"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("7"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("8"));
                page = page.getAnchorByText("next").click();
                assertEquals(response10, page.getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("1").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("2"));
                assertEquals(response20, page.getAnchorByText("3").click().getWebResponse().getContentAsString());
                assertEquals(response30, page.getAnchorByText("4").click().getWebResponse().getContentAsString());
                assertEquals(response40, page.getAnchorByText("5").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("6"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("7"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("8"));
                page = page.getAnchorByText("next").click();
                assertEquals(response20, page.getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("1").click().getWebResponse().getContentAsString());
                assertEquals(response10, page.getAnchorByText("2").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("3"));
                assertEquals(response30, page.getAnchorByText("4").click().getWebResponse().getContentAsString());
                assertEquals(response40, page.getAnchorByText("5").click().getWebResponse().getContentAsString());
                assertEquals(response50, page.getAnchorByText("6").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("7"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("8"));
                page = page.getAnchorByText("next").click();
                assertEquals(response30, page.getWebResponse().getContentAsString());
                assertEquals(response0, page.getAnchorByText("1").click().getWebResponse().getContentAsString());
                assertEquals(response10, page.getAnchorByText("2").click().getWebResponse().getContentAsString());
                assertEquals(response20, page.getAnchorByText("3").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("4"));
                assertEquals(response40, page.getAnchorByText("5").click().getWebResponse().getContentAsString());
                assertEquals(response50, page.getAnchorByText("6").click().getWebResponse().getContentAsString());
                assertEquals(response60, page.getAnchorByText("7").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("8"));
                page = page.getAnchorByText("next").click();
                assertEquals(response40, page.getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("1"));
                assertEquals(response10, page.getAnchorByText("2").click().getWebResponse().getContentAsString());
                assertEquals(response20, page.getAnchorByText("3").click().getWebResponse().getContentAsString());
                assertEquals(response30, page.getAnchorByText("4").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("5"));
                assertEquals(response50, page.getAnchorByText("6").click().getWebResponse().getContentAsString());
                assertEquals(response60, page.getAnchorByText("7").click().getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("8").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response50, page.getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("1"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("2"));
                assertEquals(response20, page.getAnchorByText("3").click().getWebResponse().getContentAsString());
                assertEquals(response30, page.getAnchorByText("4").click().getWebResponse().getContentAsString());
                assertEquals(response40, page.getAnchorByText("5").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("6"));
                assertEquals(response60, page.getAnchorByText("7").click().getWebResponse().getContentAsString());
                assertEquals(response70, page.getAnchorByText("8").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response60, page.getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("1"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("2"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("3"));
                assertEquals(response30, page.getAnchorByText("4").click().getWebResponse().getContentAsString());
                assertEquals(response40, page.getAnchorByText("5").click().getWebResponse().getContentAsString());
                assertEquals(response50, page.getAnchorByText("6").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("7"));
                assertEquals(response70, page.getAnchorByText("8").click().getWebResponse().getContentAsString());
                page = page.getAnchorByText("next").click();
                assertEquals(response70, page.getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("1"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("2"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("3"));
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("4"));
                assertEquals(response40, page.getAnchorByText("5").click().getWebResponse().getContentAsString());
                assertEquals(response50, page.getAnchorByText("6").click().getWebResponse().getContentAsString());
                assertEquals(response60, page.getAnchorByText("7").click().getWebResponse().getContentAsString());
                assertThrows(ElementNotFoundException.class, () -> page.getAnchorByText("8"));
            }
        }
    }
    
    @Test
    void testNegativeOffset()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/defaults", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterInt("offset");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 80, 10, offset, 3);
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                page = webClient.getPage("http://localhost:8181/defaults?offset=-10");
                assertEquals(page.getWebResponse().getContentAsString(), "-10 : Pages: 8 ( first prev <a href=\"http://localhost:8181/defaults?offset=10\">next</a> <a href=\"http://localhost:8181/defaults?offset=70\">last</a> |  1  <a href=\"http://localhost:8181/defaults?offset=10\">2</a>  <a href=\"http://localhost:8181/defaults?offset=20\">3</a>  <a href=\"http://localhost:8181/defaults?offset=30\">4</a>  ...  )");
            }
        }
    }
    
    @Test
    void testOffsetEqualToCount()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/defaults", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterInt("offset");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 80, 10, offset, 3);
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                page = webClient.getPage("http://localhost:8181/defaults?offset=80");
                assertEquals(page.getWebResponse().getContentAsString(), "80 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=60\">prev</a> next last |  ...  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  <a href=\"http://localhost:8181/defaults?offset=50\">6</a>  <a href=\"http://localhost:8181/defaults?offset=60\">7</a>  8  )");
            }
        }
    }
    
    @Test
    void testOffsetLargerThanCount()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/defaults", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterInt("offset");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 80, 10, offset, 3);
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                page = webClient.getPage("http://localhost:8181/defaults?offset=800");
                assertEquals(page.getWebResponse().getContentAsString(), "800 : Pages: 8 ( <a href=\"http://localhost:8181/defaults?offset=0\">first</a> <a href=\"http://localhost:8181/defaults?offset=60\">prev</a> next last |  ...  <a href=\"http://localhost:8181/defaults?offset=40\">5</a>  <a href=\"http://localhost:8181/defaults?offset=50\">6</a>  <a href=\"http://localhost:8181/defaults?offset=60\">7</a>  8  )");
            }
        }
    }
    
    @Test
    void testCustom()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/custom", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterInt("myoff");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 10, 3, offset, 4, "myoff");
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                page = webClient.getPage("http://localhost:8181/custom");
                assertEquals(page.getWebResponse().getContentAsString(), "0 : Pages: 4 ( first prev <a href=\"http://localhost:8181/custom?myoff=3\">next</a> <a href=\"http://localhost:8181/custom?myoff=9\">last</a> |  1  <a href=\"http://localhost:8181/custom?myoff=3\">2</a>  <a href=\"http://localhost:8181/custom?myoff=6\">3</a>  <a href=\"http://localhost:8181/custom?myoff=9\">4</a>  )");
                page = page.getAnchorByText("next").click();
                assertEquals(page.getWebResponse().getContentAsString(), "3 : Pages: 4 ( <a href=\"http://localhost:8181/custom?myoff=0\">first</a> <a href=\"http://localhost:8181/custom?myoff=0\">prev</a> <a href=\"http://localhost:8181/custom?myoff=6\">next</a> <a href=\"http://localhost:8181/custom?myoff=9\">last</a> |  <a href=\"http://localhost:8181/custom?myoff=0\">1</a>  2  <a href=\"http://localhost:8181/custom?myoff=6\">3</a>  <a href=\"http://localhost:8181/custom?myoff=9\">4</a>  )");
                page = page.getAnchorByText("next").click();
                assertEquals(page.getWebResponse().getContentAsString(), "6 : Pages: 4 ( <a href=\"http://localhost:8181/custom?myoff=0\">first</a> <a href=\"http://localhost:8181/custom?myoff=3\">prev</a> <a href=\"http://localhost:8181/custom?myoff=9\">next</a> <a href=\"http://localhost:8181/custom?myoff=9\">last</a> |  <a href=\"http://localhost:8181/custom?myoff=0\">1</a>  <a href=\"http://localhost:8181/custom?myoff=3\">2</a>  3  <a href=\"http://localhost:8181/custom?myoff=9\">4</a>  )");
                page = page.getAnchorByText("next").click();
                assertEquals(page.getWebResponse().getContentAsString(), "9 : Pages: 4 ( <a href=\"http://localhost:8181/custom?myoff=0\">first</a> <a href=\"http://localhost:8181/custom?myoff=6\">prev</a> next last |  <a href=\"http://localhost:8181/custom?myoff=0\">1</a>  <a href=\"http://localhost:8181/custom?myoff=3\">2</a>  <a href=\"http://localhost:8181/custom?myoff=6\">3</a>  4  )");
            }
        }
    }

    @Test
    void testNegativeCount()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/negativecount", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterInt("myoff");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, -10, 3, offset, 4, "myoff");
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                page = webClient.getPage("http://localhost:8181/negativecount");
                assertEquals(page.getWebResponse().getContentAsString(), "0 : Pages: 0 ( first prev next last |  )");
            }
        }
    }

    @Test
    void testNoRangeCount()
    throws Exception {
        try (final var server = new TestServerRunner(new Site() {
            public void setup() {
                get("/norangecount", c -> {
                    var t = c.template("paged_navigation_norangecount");
                    var offset = c.parameterInt("offset");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 80, 10, offset, 3);
                    c.print(t.getBlock("content"));
                });
            }
        })) {
            try (final var webClient = new WebClient()) {
                page = webClient.getPage("http://localhost:8181/norangecount");
                assertEquals(page.getWebResponse().getContentAsString(), "0 : Pages: ( first prev <a href=\"http://localhost:8181/norangecount?offset=10\">next</a> <a href=\"http://localhost:8181/norangecount?offset=70\">last</a> |  1  <a href=\"http://localhost:8181/norangecount?offset=10\">2</a>  <a href=\"http://localhost:8181/norangecount?offset=20\">3</a>  <a href=\"http://localhost:8181/norangecount?offset=30\">4</a>  ...  )");
            }
        }
    }

    @Test
    void testOffsetBeyondInt() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/large", c -> {
                    var t = c.template("paged_navigation");
                    var offset = c.parameterLong("offset");
                    t.setValue("offset", offset);
                    PagedNavigation.generate(c, t, 30_000_000_000L, 10, offset, 1);
                    c.print(t.getBlock("content"));
                });
            }
        });
        var response = conversation.doRequest("/large?offset=3000000000").getText();
        assertTrue(response.contains("offset=2999999990\">300000000</a>"), response);
        assertTrue(response.contains("offset=3000000010\">300000002</a>"), response);
    }
}
