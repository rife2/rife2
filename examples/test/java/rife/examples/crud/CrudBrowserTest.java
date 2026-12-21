/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.html.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import rife.engine.Server;
import rife.examples.HelloCrud;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Goes through the administrations with a browser against a real server,
 * for what a browser does on its own: submitting a GET form, following a
 * redirect to a row, and keeping the session of a login.
 * <p>Every test stays within one administration, since they share a server.
 */
class CrudBrowserTest {
    private static final String ROOT = "http://localhost:8197";

    private static Server server_;
    private static HelloCrud site_;

    @BeforeAll
    static void start() {
        site_ = new HelloCrud();
        server_ = new Server().port(8197);
        server_.start(site_);
        site_.install();
    }

    @AfterAll
    static void stop() {
        site_.remove();
        server_.stop();
    }

    private static WebClient browser() {
        var client = new WebClient();
        client.getOptions().setCssEnabled(false);
        client.getOptions().setJavaScriptEnabled(false);
        return client;
    }

    private static String flash(HtmlPage page) {
        HtmlElement flash = page.getFirstByXPath("//p[contains(@class,'crud-flash')]");
        return flash == null ? null : flash.getTextContent();
    }

    private static List<String> column(HtmlPage page, String property) {
        return page.<HtmlElement>getByXPath("//td[contains(@class,'crud-col-" + property + " ')]").stream()
            .map(cell -> cell.getTextContent().trim()).toList();
    }

    private static HtmlElement row(HtmlPage page, String firstCell) {
        HtmlElement row = page.getFirstByXPath("//tbody/tr[td[1][normalize-space()='" + firstCell + "']]");
        assertNotNull(row, "no row " + firstCell + " on " + page.getUrl());
        return row;
    }

    // clicks what a row offers under a label, whether that's a link or the
    // button of a form
    private static HtmlPage press(HtmlElement row, String label)
    throws Exception {
        HtmlElement control = row.getFirstByXPath(".//a[starts-with(normalize-space(), '" + label + "')] | .//button[starts-with(normalize-space(), '" + label + "') or @title='" + label + "']");
        assertNotNull(control, "row doesn't offer " + label);
        return control.click();
    }

    private static HtmlPage save(HtmlPage page)
    throws Exception {
        return page.<HtmlElement>getFirstByXPath("//form[@class='crud-form']//button[@type='submit']").click();
    }

    @Test
    void theShopKeepsTheStateOfItsListThroughAConfirmedAction()
    throws Exception {
        try (var client = browser()) {
            HtmlPage page = client.getPage(ROOT + "/shop/");
            assertEquals("Overview · Corner Shop", page.getTitleText());
            // the styles of the administration and the ones of the shop are both there
            var styles = page.<HtmlLink>getByXPath("//link[@rel='stylesheet']");
            assertEquals(2, styles.size());
            for (var style : styles) {
                var css = client.getPage(page.getFullyQualifiedUrl(style.getHrefAttribute())).getWebResponse();
                assertEquals(200, css.getStatusCode());
                assertEquals("text/css", css.getContentType());
            }
            assertTrue(styles.get(0).getWebResponse(true).getContentAsString().contains("@layer crud"));

            page = page.<HtmlAnchor>getFirstByXPath("//ul[@class='crud-cards']//a[span='Orders']").click();
            assertEquals(ROOT + "/shop/orders", page.getUrl().toString());

            // sorted the other way round, the search form still submits the sort
            page = page.getAnchorByText("Reference").click();
            page = page.<HtmlAnchor>getFirstByXPath("//th[contains(@class,'crud-col-reference')]/a").click();
            assertEquals("CS-1007", column(page, "reference").get(0));
            var search = page.<HtmlForm>getFirstByXPath("//form[@class='crud-search']");
            search.getInputByName("crudSearch").setValue("example.com");
            page = search.<HtmlElement>getFirstByXPath(".//button").click();
            assertEquals("crudSort=reference&crudDir=desc&crudSearch=example.com", page.getUrl().getQuery());
            assertEquals("CS-1007", column(page, "reference").get(0));

            // the second page of that, where a paid order waits to be shipped
            page = page.<HtmlAnchor>getFirstByXPath("//nav[@class='crud-pages']//a[.='2']").click();
            assertEquals(List.of("CS-1002", "CS-1001"), column(page, "reference"));
            var state = page.getUrl().getQuery();
            assertTrue(state.contains("crudOffset=5"), state);

            // shipping asks first, through a GET form that carries the state along
            page = press(row(page, "CS-1002"), "Ship");
            assertEquals("Ship: Order \"CS-1002\" · Corner Shop", page.getTitleText());
            assertTrue(page.getUrl().getPath().endsWith("/shop/orders/action/ship/2"));
            for (var part : state.split("&")) {
                assertTrue(page.getUrl().getQuery().contains(part), page.getUrl().getQuery() + " lost " + part);
            }
            assertEquals("paid", site_.shop.orders.restore(2).getStatus());

            page = save(page);
            assertEquals("Order CS-1002 is on its way.", flash(page));
            assertEquals("shipped", site_.shop.orders.restore(2).getStatus());
            // back on the same page of the same search, at the row
            assertEquals("/shop/orders", page.getUrl().getPath());
            for (var part : state.split("&")) {
                assertTrue(page.getUrl().getQuery().contains(part), page.getUrl().getQuery() + " lost " + part);
            }
            assertEquals("crud-row-2", page.getUrl().getRef());
            assertNotNull(page.getElementById("crud-row-2"));
            assertEquals(List.of("CS-1002", "CS-1001"), column(page, "reference"));

            // the message is shown once
            page = (HtmlPage) page.refresh();
            assertNull(flash(page));
        }
    }

    @Test
    void theNewsroomKeepsItsLoginAndItsRoles()
    throws Exception {
        try (var client = browser()) {
            client.getOptions().setThrowExceptionOnFailingStatusCode(false);

            // asking for a page of the administration leads to the login first
            HtmlPage page = client.getPage(ROOT + "/newsroom/admin/articles");
            assertEquals("/newsroom/login", page.getUrl().getPath());
            var credentials = page.getFormByName("credentials");
            credentials.getInputByName("login").setValue("erin.e");
            credentials.getInputByName("password").setValue("headline");
            page = credentials.<HtmlElement>getFirstByXPath(".//input[@type='submit']").click();
            assertEquals("Overview · The Harbour Gazette", page.getTitleText());

            page = page.<HtmlAnchor>getFirstByXPath("//nav[@id='crud-main-menu']//a[.='Articles']").click();
            assertEquals("page", page.<HtmlAnchor>getFirstByXPath("//nav[@id='crud-main-menu']//a[.='Articles']").getAttribute("aria-current"));

            // the menu of the site isn't an editor's to arrange
            HtmlPage refused = client.getPage(ROOT + "/newsroom/admin/menu");
            assertEquals(403, refused.getWebResponse().getStatusCode());
            assertEquals("Not allowed · The Harbour Gazette", refused.getTitleText());

            // a draft goes to review and then onto the site
            page = press(row(page, "Rowing club takes the regional cup"), "Submit for review");
            assertEquals("'Rowing club takes the regional cup' is waiting for review.", flash(page));
            assertEquals("crud-row-4", page.getUrl().getRef());
            page = press(row(page, "Rowing club takes the regional cup"), "Publish");
            assertEquals("Publish \"Rowing club takes the regional cup\"", page.<HtmlElement>getFirstByXPath("//h1").getTextContent());
            // cancelling goes back without publishing
            page = page.getAnchorByText("Cancel").click();
            assertEquals("review", site_.newsroom.stories.restore(4).getStatus());
            // it can't go out without a summary
            page = save(press(row(page, "Rowing club takes the regional cup"), "Publish"));
            assertEquals("'Rowing club takes the regional cup' needs a summary before it's published.", flash(page));
            assertEquals("review", site_.newsroom.stories.restore(4).getStatus());
            page = press(row(page, "Rowing club takes the regional cup"), "Edit");
            page.<HtmlElement>getHtmlElementById("crud-summary").type("Sanne's crew won by two lengths.");
            page = save(page);
            page = save(press(row(page, "Rowing club takes the regional cup"), "Publish"));
            assertEquals("'Rowing club takes the regional cup' is on the site.", flash(page));
            assertEquals("published", site_.newsroom.stories.restore(4).getStatus());

            HtmlElement logout = page.getFirstByXPath("//nav[@class='crud-links']//button[normalize-space()='Log out']");
            page = logout.click();
            assertTrue(page.asNormalizedText().contains("Logged out"), page.asNormalizedText());
            page = client.getPage(ROOT + "/newsroom/admin/articles");
            assertEquals("/newsroom/login", page.getUrl().getPath());
        }
    }

    @Test
    void theHelpdeskFormIsFilledInTheWayABrowserFillsItIn()
    throws Exception {
        try (var client = browser(); var colleague = browser()) {
            HtmlPage page = client.getPage(ROOT + "/helpdesk/tickets");
            page = page.getAnchorByText("Add Ticket").click();
            var form = page.<HtmlForm>getFirstByXPath("//form[@class='crud-form']");
            // the fields that have to be filled in say so to the browser
            assertTrue(form.getInputByName("reference").isRequired());
            assertTrue(form.getTextAreaByName("description").isRequired());
            assertFalse(form.getInputByName("due").isRequired());
            assertEquals("7", form.getInputByName("reference").getAttribute("maxlength"));

            form.getInputByName("reference").setValue("HD-0200");
            form.getInputByName("subject").setValue("Monitor shows <nothing> & hums");
            form.getInputByName("requester").setValue("kim@example.com");
            form.getSelectByName("category").setSelectedAttribute("hardware", true);
            form.getTextAreaByName("description").setText("It hums.\nSince Monday.");
            form.getSelectByName("priority").setSelectedAttribute("URGENT", true);
            form.getInputByName("due").setValue("2031-03-04");
            form.getSelectByName("assigneeId").setSelectedAttribute("1", true);
            form.getSelectByName("confirmed").setSelectedAttribute("false", true);
            form.getInputByName("hours").setValue("0.25");
            ((HtmlCheckBoxInput) form.getInputByName("billable")).setChecked(true);
            page = save(page);
            assertEquals("Ticket \"HD-0200\" has been added.", flash(page));

            // the addition lands on the page that holds it
            assertEquals("crud-row-7", page.getUrl().getRef());
            assertNull(page.getFirstByXPath("//nav[@class='crud-pages']//a[.='2']"));
            // what was typed is shown as text, whatever it looks like
            var row = row(page, "HD-0200");
            assertEquals("Monitor shows <nothing> & hums", row.<HtmlElement>getFirstByXPath("td[2]").getTextContent());

            // two people open the same ticket
            page = press(row, "Edit");
            HtmlPage theirs = colleague.getPage(page.getUrl());
            var mine = page.<HtmlForm>getFirstByXPath("//form[@class='crud-form']");
            assertEquals("It hums.\nSince Monday.", mine.getTextAreaByName("description").getText());
            assertEquals("2031-03-04", mine.getInputByName("due").getValue());
            assertTrue(((HtmlCheckBoxInput) mine.getInputByName("billable")).isChecked());
            assertEquals("false", mine.getSelectByName("confirmed").getSelectedOptions().get(0).getValueAttribute());

            theirs.<HtmlForm>getFirstByXPath("//form[@class='crud-form']").getSelectByName("assigneeId").setSelectedAttribute("2", true);
            assertEquals("Ticket \"HD-0200\" has been updated.", flash(save(theirs)));

            mine.getInputByName("subject").setValue("Monitor hums");
            page = save(page);
            assertNull(flash(page));
            assertTrue(page.<HtmlElement>getFirstByXPath("//div[@class='crud-errors']").getTextContent()
                .contains("This Ticket was changed while you were editing it."));
            assertEquals("Now stored: Ben Visser", page.getElementById("crud-assigneeId-conflict").getTextContent());
            assertEquals("Now stored: Monitor shows <nothing> & hums", page.getElementById("crud-subject-conflict").getTextContent());
            assertEquals(2, site_.helpdesk.tickets.restore(7).getAssigneeId());

            // saving what is in the form now is a decision
            page.<HtmlForm>getFirstByXPath("//form[@class='crud-form']").getSelectByName("assigneeId").setSelectedAttribute("2", true);
            page = save(page);
            assertEquals("Ticket \"HD-0200\" has been updated.", flash(page));
            assertEquals("Monitor hums", site_.helpdesk.tickets.restore(7).getSubject());
            // back on the page that the ticket is on
            assertTrue(page.getUrl().getQuery().contains("crudOffset=5"));
            assertEquals("crud-row-7", page.getUrl().getRef());
        }
    }

    @Test
    void theTalksOfAMeetupAreMovedWithTheirButtons()
    throws Exception {
        try (var client = browser()) {
            HtmlPage page = client.getPage(ROOT + "/meetups/talks");
            assertEquals(List.of("Hypermedia in 2027", "Lightning talks", "Continuations, slowly"), column(page, "title").subList(0, 3));

            page = press(row(page, "Winter Meetup"), "Move Hypermedia in 2027 down");
            assertEquals(List.of("Lightning talks", "Hypermedia in 2027", "Continuations, slowly"), column(page, "title").subList(0, 3));
            assertEquals("crud-row-1", page.getUrl().getRef());
            page = press((HtmlElement) page.getElementById("crud-row-1"), "Move Hypermedia in 2027 down");
            assertEquals(List.of("Lightning talks", "Continuations, slowly", "Hypermedia in 2027", "Templates without logic", "Migrations that survive"), column(page, "title"));
            // it's the last of its meetup now, with nowhere further down to go
            assertNull(page.getElementById("crud-row-1").getFirstByXPath(".//button[@title='Move Hypermedia in 2027 down']"));

            // a meetup that people registered for stays
            page = client.getPage(ROOT + "/meetups/meetups");
            page = save(press(row(page, "Spring Meetup"), "Delete"));
            assertEquals("Meetup \"Spring Meetup\" can't be deleted, since a constraint in the database doesn't allow it.", flash(page));
            assertEquals(2, site_.meetups.meetups.count());
        }
    }
}
