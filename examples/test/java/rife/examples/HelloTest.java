/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples;

import org.junit.jupiter.api.Test;
import rife.database.Datasource;
import rife.engine.RequestMethod;
import rife.engine.SiteRequest;
import rife.engine.SiteRunner;
import rife.test.MockRequest;
import rife.examples.apis.MyService;
import rife.examples.services.HelloService;
import rife.test.MockConversation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelloTest {
    @Test
    void verifyHelloTomcat() {
        var m = new MockConversation(new HelloTomcat());
        assertEquals("Hello Tomcat", m.doRequest("/hello").getText());
    }

    @Test
    void verifyHelloWorld() {
        var m = new MockConversation(new HelloWorld());
        assertEquals("Hello World", m.doRequest("/hello").getText());
    }


    @Test
    void verifyHelloLink() {
        var m = new MockConversation(new HelloLink());
        assertEquals("Hello World Link", m.doRequest("/link")
            .getParsedHtml().getLinkWithText("Hello")
            .follow().getText());
    }

    @Test
    void verifyHelloGroup() {
        var m = new MockConversation(new HelloGroup());
        assertEquals("before hello inside after", m.doRequest("/group/hello").getText());
        assertEquals("before bonjour inside after", m.doRequest("/group/bonjour").getText());
    }

    @Test
    void verifyHelloTemplate() {
        var m = new MockConversation(new HelloTemplate());
        var response = m.doRequest("/template");
        var t = response.getTemplate();
        assertEquals("Bonjour", t.getValue("message"));
        // the date renderer output is the current time, only assert that
        // it rendered instead of raising RendererNotFoundException
        assertFalse(response.getText().contains("Exception"));
        var link = t.getValue("route:templateHello");
        assertEquals("Hello World Template", m.doRequest(link).getText());
    }

    @Test
    void verifyHelloAuthentication() {
        var m = new MockConversation(new HelloAuthentication());
        var login = m.doRequest("/login").getParsedHtml().getFormWithName("credentials");
        login.setParameter("login", "testUser2");
        login.setParameter("password", "wrong");
        var refused = login.submit();
        assertEquals("The login or the password isn't right.<br>", refused.getTemplate().getValue("errors:*"));

        login = refused.getParsedHtml().getFormWithName("credentials");
        login.setParameter("login", "testUser2");
        login.setParameter("password", "x");
        assertEquals("The login or the password isn't right.<br>", login.submit().getTemplate().getValue("errors:*"));

        // an empty form has two errors, which are one message
        login.setParameter("login", "");
        login.setParameter("password", "");
        assertEquals("The login or the password isn't right.<br>", login.submit().getTemplate().getValue("errors:*"));

        login.setParameter("login", "testUser2");
        login.setParameter("password", "testPassword2");
        login.submit();
        var landing = m.doRequest("/authentication");
        assertTrue(landing.getText().contains("Hello testUser2!"), landing.getText());

        // a link from another page can't log out
        assertEquals(404, m.doRequest("/logout").getStatus());
        var logout = landing.getParsedHtml().getDocument().selectFirst("form");
        assertEquals("post", logout.attr("method"));
        assertEquals("Logged out", m.doRequest(logout.attr("action"), new MockRequest().method(RequestMethod.POST)).getParsedHtml().getDocument().body().text());
        assertFalse(m.doRequest("/authentication").getText().contains("Hello testUser2!"));
    }

    @Test
    void verifyHelloForm() {
        var m = new MockConversation(new HelloForm());
        var r = m.doRequest("/form").getParsedHtml()
            .getFormWithName("hello").parameter("name", "John").submit();
        assertEquals("Hello John", r.getParsedHtml()
            .getDocument().body()
            .getElementById("greeting").text());
    }

    @Test
    void verifyHelloErrors() {
        var m = new MockConversation(new HelloErrors());
        assertEquals("It's not here!", m.doRequest("/treasure").getText());
        assertEquals("Oh no: the error", m.doRequest("/error").getText());
    }

    @Test
    void verifyHelloPathInfoMapping() {
        var m = new MockConversation(new HelloPathInfoMapping());
        assertEquals("Jimmy", m.doRequest("/mapping/Jimmy").getText());
        assertEquals("Jimmy Joe", m.doRequest("/mapping/Jimmy/Joe").getText());
    }

    @Test
    void verifyHelloDependencyInjection() {
        var m = new MockConversation(new HelloDependencyInjection(new HelloService()));
        m.properties().put("datasource", new Datasource("org.h2.Driver",
            "jdbc:h2:./embedded_dbs/h2/hello", "sa", "", 5));

        assertEquals("Hello World<br>org.h2.Driver", m.doRequest("/service1").getText());
        assertEquals("Hello World<br>org.hsqldb.jdbcDriver", m.doRequest("/service2").getText());

        m = new MockConversation(new HelloDependencyInjection(new MyService() {
            public String serviceApi() {
                return "Test Service";
            }
        }));
        m.properties().put("datasource", new Datasource("org.h2.Driver",
            "jdbc:h2:./embedded_dbs/h2/hello", "sa", "", 5));
        assertEquals("Test Service<br>org.h2.Driver", m.doRequest("/service1").getText());
        assertEquals("Test Service<br>org.hsqldb.jdbcDriver", m.doRequest("/service2").getText());
    }


    @Test
    void verifyHelloFormGeneration() {
        var m = new MockConversation(new HelloFormGeneration());
        var r = m.doRequest("/form").getParsedHtml()
            .getFormWithName("hello").submit();
        assertEquals("mandatory:title<br>mandatory:email<br>mandatory:body<br>", r.getTemplate().getValue("errors:*"));
        assertEquals("""
            <label>Title<br>
                  <input type="text" name="title" size="50" minlength="1" maxlength="120" required="required" />
                </label><br>
                <label>Email<br>
                  <input type="email" name="email" size="50" minlength="1" maxlength="100" required="required" />
                </label><br>
                <label>Body<br>
                  <textarea name="body" cols="50" required="required"></textarea>
                </label><br>""", r.getTemplate().getValue("form-fields").trim());
        var form = r.getParsedHtml().getFormWithName("hello");
        form.setParameter("title", "some title");
        form.setParameter("email", "someone@domain..com");
        form.setParameter("body", "some body");
        r = form.submit();
        assertEquals("invalid:email<br>", r.getTemplate().getValue("errors:*"));
        assertEquals("""
            <label>Title<br>
                  <input type="text" name="title" size="50" value="some title" minlength="1" maxlength="120" required="required" />
                </label><br>
                <label>Email<br>
                  <input type="email" name="email" size="50" value="someone@domain..com" minlength="1" maxlength="100" required="required" />
                </label><br>
                <label>Body<br>
                  <textarea name="body" cols="50" required="required">some body</textarea>
                </label><br>""", r.getTemplate().getValue("form-fields").trim());
        form = r.getParsedHtml().getFormWithName("hello");
        form.setParameter("email", "some@email.com");
        r = form.submit();
        assertEquals("""
            <h2>Title</h2>
              <p>some title</p>
              <h2>Email</h2>
              <p>some@email.com</p>
              <h2>Body</h2>
              <p>some body</p>""", r.getTemplate().getValue("content").trim());
    }

    @Test
    void verifyHelloSse() {
        try (var m = new MockConversation(new HelloSse())) {
            var page = m.doRequest("/").getText();
            assertTrue(page.contains("sse-connect=\"http://localhost/clock\""));
            assertTrue(page.contains("The server time is"));
        }
    }

    @Test
    void verifyHelloSseDatabase() {
        try (var m = new MockConversation(new HelloSseDatabase())) {
            var events = m.doRequest("/events");

            m.doRequest("/add", new MockRequest().method(RequestMethod.POST).parameter("description", "Buy milk"));
            m.doRequest("/toggle?id=1", new MockRequest().method(RequestMethod.POST));
            m.doRequest("/delete?id=1", new MockRequest().method(RequestMethod.POST));

            var received = events.getEvents();
            assertEquals(3, received.size());
            assertEquals("inserted", received.get(0).getName());
            assertTrue(received.get(0).getId().endsWith("-1"));
            assertTrue(received.get(0).getData().contains("Buy milk"));
            assertEquals("updated", received.get(1).getName());
            assertTrue(received.get(1).getData().contains("hx-swap-oob=\"true\""));
            assertEquals("deleted", received.get(2).getName());
            assertTrue(received.get(2).getData().contains("hx-swap-oob=\"delete\""));

            // the page embeds the last event ID for a gapless stream connection
            assertTrue(m.doRequest("/").getText().contains("?lastEventId=" + received.get(2).getId()));
        }
    }

    @Test
    void verifyHelloSseSvg() {
        try (var m = new MockConversation(new HelloSseSvg())) {
            var page = m.doRequest("/").getText();
            assertTrue(page.contains("sse-connect=\"http://localhost/clock\""));
            // the initial render embeds the fully rendered clock
            assertTrue(page.contains("<svg"));
            assertTrue(page.contains("rotate("));
            assertTrue(page.contains("real time"));

            // the speed of the clock is server state, changing it from one
            // request reaches every connected stream
            var stream = m.doRequest("/clock");
            m.doRequest("/faster", new MockRequest().method(RequestMethod.POST));
            m.doRequest("/backwards", new MockRequest().method(RequestMethod.POST));

            var events = stream.getEvents();
            assertTrue(events.stream().anyMatch(e -> "clock".equals(e.getName())));
            var speeds = events.stream()
                .filter(e -> "speed".equals(e.getName()))
                .map(e -> e.getData())
                .toList();
            assertTrue(speeds.contains("Now running <strong>2x faster</strong>"));
            assertTrue(speeds.contains("Now running <strong>2x backwards</strong>"));
        }
    }

    @Test
    void verifyHelloSseWorkflow() {
        try (var m = new MockConversation(new HelloSseWorkflow())) {
            assertTrue(m.doRequest("/").getText().contains("Standing by"));
        }
    }

    @Test
    void verifyHelloSiteRunner() {
        try (var runner = new SiteRunner().scheme("hello").serverName("app").start(new HelloSiteRunner())) {
            assertEquals("hello runner", runner.handle("/greet", new SiteRequest(RequestMethod.POST)
                .contentType("application/x-www-form-urlencoded")
                .body("name=runner")).getText());

            var first = runner.handle("/count").getText();
            assertTrue(first.startsWith("1 "));
            var link = first.substring(first.indexOf("href='") + 6, first.lastIndexOf("'"));
            assertTrue(runner.handle(link).getText().startsWith("2 "));

            assertFalse(runner.handle("/missing").isHandled());
        }
    }
}
