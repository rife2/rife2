/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.database.Datasource;
import rife.engine.RequestMethod;
import rife.test.MockRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static rife.examples.crud.Administrator.*;

class CrudNewsroomTest {
    private static final String ADMIN = "/newsroom/admin/";

    private CrudNewsroom newsroom_;

    @BeforeEach
    void setup() {
        newsroom_ = new CrudNewsroom(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_newsroom_test;DB_CLOSE_DELAY=-1", "sa", "", 5));
        // the site is set up by the first conversation with it
        new Administrator(newsroom_);
        newsroom_.admin.install();
        newsroom_.seed();
    }

    @AfterEach
    void tearDown() {
        newsroom_.admin.remove();
    }

    private Administrator loggedIn(String login) {
        var somebody = new Administrator(newsroom_);
        var page = somebody.open(ADMIN);
        assertTrue(somebody.landedOn.endsWith("/newsroom/login"), somebody.landedOn);
        page = somebody.submit(page, "form[name=credentials]", "login", login, "password", "headline");
        assertEquals("Overview · The Harbour Gazette", page.title());
        return somebody;
    }

    private static List<String> menu(Document page) {
        var entries = new java.util.ArrayList<>(page.select("nav.crud-menu a").eachText());
        entries.addAll(page.select("nav.crud-links a, nav.crud-links button").eachText());
        return entries;
    }

    @Test
    void nothingIsReachedWithoutLoggingIn() {
        var stranger = new Administrator(newsroom_);
        for (var path : new String[]{"", "articles", "articles/add", "articles/edit/1", "articles/delete/2", "menu"}) {
            stranger.open(ADMIN + path);
            assertTrue(stranger.landedOn.endsWith("/newsroom/login"), path + " led to " + stranger.landedOn);
        }
        var posted = stranger.conversation.doRequest(ADMIN + "articles/delete/2", new MockRequest().method(RequestMethod.POST));
        assertTrue(posted.getHeader("Location").endsWith("/newsroom/login"));
        assertEquals(5, newsroom_.stories.count());

        var page = stranger.submit(stranger.open(ADMIN), "form[name=credentials]", "login", "erin.e", "password", "wrong");
        assertNotEquals("Overview · The Harbour Gazette", page.title());
    }

    @Test
    void anEditorDoesntSeeTheMenuItems() {
        var erin = loggedIn("erin.e");
        var page = erin.open(ADMIN);
        assertEquals(List.of("Articles", "Topics"), page.select(".crud-card-label").eachText());
        assertEquals(List.of("Overview", "Articles", "Topics", "Log out"), menu(page));
        // the overview says what waits, counts the drafts, and lists the
        // newest articles under the counts
        assertEquals("2 articles wait for a review.", page.selectFirst(".newsroom-welcome").text());
        assertEquals("2 drafts", page.selectFirst(".crud-card-summary").text());
        var draft = newsroom_.stories.restore(newsroom_.stories.getRestoreQuery().where("status", "=", "draft")).get(0);
        draft.setStatus("review");
        newsroom_.stories.save(draft);
        page = erin.open(ADMIN);
        assertEquals("3 articles wait for a review.", page.selectFirst(".newsroom-welcome").text());
        assertEquals("1 draft", page.selectFirst(".crud-card-summary").text());
        assertEquals(List.of("Lighthouse opens for visitors", "Rowing club takes the regional cup", "A winter of chamber music"),
            page.select(".newsroom-newest li").eachText());
        assertTrue(page.selectFirst(".newsroom-welcome").elementSiblingIndex() < page.selectFirst(".crud-cards").elementSiblingIndex());
        assertTrue(page.selectFirst(".newsroom-newest").elementSiblingIndex() > page.selectFirst(".crud-cards").elementSiblingIndex());

        // and typing the address of the menu doesn't get around it
        page = erin.open(ADMIN + "menu");
        assertEquals(403, erin.status);
        assertEquals("Not allowed · The Harbour Gazette", page.title());
        assertEquals("You don't have access to the Menu items.", page.selectFirst(".crud-empty p").text());
        // nor posting to it with a valid token, taken from a form of her own
        var form = erin.press(row(erin.open(ADMIN + "articles"), "A winter of chamber music"), "Edit");
        erin.submitTo(form, "form.crud-form", ADMIN + "menu/move/2/up");
        assertEquals(403, erin.status);
        erin.submitTo(form, "form.crud-form", ADMIN + "menu/delete/2");
        assertEquals(403, erin.status);
        assertEquals(4, newsroom_.menu.count());
        assertEquals(1, newsroom_.menu.restore(2).getOrdinal());
    }

    @Test
    void somebodyWithoutARoleSeesAnEmptyOverview() {
        var ivo = loggedIn("ivo.intern");
        var page = ivo.open(ADMIN);
        assertTrue(page.select(".crud-cards li").isEmpty());
        assertEquals(List.of("Overview", "Log out"), menu(page));
        // what the editors are told isn't for everybody
        assertNull(page.selectFirst(".newsroom-welcome"));
        assertNull(page.selectFirst(".newsroom-newest"));
        ivo.open(ADMIN + "articles");
        assertEquals(403, ivo.status);
    }

    @Test
    void theEditorInChiefSeesEverythingAndLogsOut() {
        var chiara = loggedIn("chiara.c");
        var page = chiara.open(ADMIN);
        assertEquals(List.of("Overview", "Articles", "Topics", "Menu items", "Log out"), menu(page));
        assertEquals("2 articles wait for a review.", page.selectFirst(".newsroom-welcome").text());
        // logging out is a form that follows the route, so another page
        // can't log anybody out with a link
        var logout = page.selectFirst("nav.crud-links form:has(button:contains(Log out))");
        assertEquals("http://localhost/newsroom/logout", logout.attr("action"));
        assertEquals("post", logout.attr("method"));
        assertEquals("http://localhost/newsroom-style", page.select("head link[rel=stylesheet]").last().attr("href"));

        chiara.submit(page, "nav.crud-links form:has(button:contains(Log out))");
        assertEquals(200, chiara.status);
        chiara.open(ADMIN + "articles");
        assertTrue(chiara.landedOn.endsWith("/newsroom/login"), chiara.landedOn);
    }

    @Test
    void anArticleIsWrittenReviewedAndPublished() {
        var erin = loggedIn("erin.e");
        var page = erin.click(erin.open(ADMIN + "articles"), "Add Article");
        assertEquals(List.of("Headline", "Text"), page.select("fieldset.crud-section > legend").eachText());
        // the fields of a section come in the order that the section lists
        assertEquals(List.of("crud-title", "crud-slug", "crud-section", "crud-author"),
            page.select("fieldset.crud-section").first().select("input, select").eachAttr("id"));
        assertEquals("On the front page", page.selectFirst("label[for=crud-featured]").text());
        assertEquals("textarea", page.getElementById("crud-body").tagName());
        // neither the status nor the date of publication are typed
        assertNull(page.getElementById("crud-status"));
        assertNull(page.getElementById("crud-publishedOn"));
        assertFormIsLabelled(page);

        page = erin.submit(page, "form.crud-form",
            "title", "Harbour swim draws a record crowd", "slug", "Harbour Swim", "section", "sport", "author", "Erin");
        var errors = errors(page);
        assertEquals(2, errors.size(), errors.toString());
        assertTrue(errors.containsAll(List.of("Slug isn't written the way it has to be.", "Body is required.")), errors.toString());
        assertEquals("sport", page.selectFirst("#crud-section option[selected]").val());
        assertFormIsLabelled(page);

        page = erin.submit(page, "form.crud-form", "slug", "ferry-timetable", "body", "They swam.",
            "summary", "Four hundred swimmers crossed the harbour.");
        assertEquals(List.of("Slug is already taken."), errors(page));

        page = erin.submit(page, "form.crud-form", "slug", "harbour-swim");
        assertEquals("Article \"Harbour swim draws a record crowd\" has been added.", flash(page));

        // the new article is the sixth, on the second page of four, where
        // the addition lands
        assertEquals("2", page.selectFirst(".crud-page-current").text());
        var row = row(page, "Harbour swim draws a record crowd");
        assertEquals("draft", row.selectFirst(".crud-badge-draft").text());
        assertEquals("not yet", row.selectFirst(".crud-col-publishedOn").text());
        // only the editor in chief deletes
        assertEquals(List.of("Edit", "Submit for review"), offered(row));

        page = erin.press(row, "Submit for review");
        assertEquals("'Harbour swim draws a record crowd' is waiting for review.", flash(page));
        // still on the second page, at the row
        assertEquals("2", page.selectFirst(".crud-page-current").text());
        assertEquals("crud-row-6", erin.targetRow(page).id());

        // publishing asks first, and remembers the page that it came from
        page = erin.press(row(page, "Harbour swim draws a record crowd"), "Publish");
        // the confirmation is headed by the action's own title
        assertEquals("Publish \"Harbour swim draws a record crowd\" · The Harbour Gazette", page.title());
        assertEquals("Publish \"Harbour swim draws a record crowd\"", page.selectFirst("h1").text());
        assertEquals("review", newsroom_.stories.restore(6).getStatus());
        assertEquals("review", page.selectFirst("dd.crud-col-status").text());
        page = erin.submit(page, "form.crud-form");
        assertEquals("'Harbour swim draws a record crowd' is on the site.", flash(page));
        assertEquals("2", page.selectFirst(".crud-page-current").text());
        row = row(page, "Harbour swim draws a record crowd");
        assertEquals("published", row.selectFirst(".crud-badge-published").text());
        assertNotEquals("not yet", row.selectFirst(".crud-col-publishedOn").text());
        // once it's published, only the editor in chief changes it, which
        // includes taking it back
        assertEquals(List.of(), offered(row));
        page = erin.open(ADMIN + "articles/action/withdraw/6");
        assertEquals("The 'Withdraw' action doesn't apply to Article \"Harbour swim draws a record crowd\".", flash(page));
        page = erin.submitTo(erin.press(row(erin.open(ADMIN + "articles"), "A winter of chamber music"), "Edit"),
            "form.crud-form", ADMIN + "articles/action/withdraw/6");
        assertEquals("The 'Withdraw' action doesn't apply to Article \"Harbour swim draws a record crowd\".", flash(page));
        assertEquals("published", newsroom_.stories.restore(6).getStatus());
        assertEquals(List.of("erin.e published harbour-swim"), newsroom_.history);
    }

    @Test
    void aPublishedArticleIsOnlyChangedByTheEditorInChief() {
        var erin = loggedIn("erin.e");
        // an editor isn't offered the form of a published article
        var page = erin.open(ADMIN + "articles");
        assertEquals(List.of(), offered(row(page, "Ferry timetable changes in January")));
        // and typing its address doesn't open it either
        page = erin.open(ADMIN + "articles/edit/1");
        assertEquals("Article \"Ferry timetable changes in January\" can't be edited.", flash(page));
        assertEquals("Ferry timetable changes in January", newsroom_.stories.restore(1).getTitle());

        var chiara = loggedIn("chiara.c");
        page = chiara.press(row(chiara.open(ADMIN + "articles"), "Ferry timetable changes in January"), "Edit");
        page = chiara.submit(page, "form.crud-form", "title", "Ferry timetable changes in February");
        assertEquals("Article \"Ferry timetable changes in February\" has been updated.", flash(page));
        // an edit doesn't touch what its form doesn't show
        assertEquals("published", newsroom_.stories.restore(1).getStatus());
        assertNotNull(newsroom_.stories.restore(1).getPublishedOn());
        assertEquals(List.of("chiara.c changed ferry-timetable"), newsroom_.history);
    }

    @Test
    void onlyTheEditorInChiefDeletes() {
        var erin = loggedIn("erin.e");
        var page = erin.open(ADMIN + "articles");
        // an editor has no delete button at all
        assertEquals(List.of("Edit", "Submit for review"), offered(row(page, "A winter of chamber music")));
        page = erin.open(ADMIN + "articles/delete/3");
        assertEquals("Article \"A winter of chamber music\" can't be deleted.", flash(page));
        assertEquals("warn", flashKind(page));
        assertEquals(5, newsroom_.stories.count());

        var chiara = loggedIn("chiara.c");
        page = chiara.open(ADMIN + "articles");
        // and what is published has none for anybody
        assertEquals(List.of("Edit", "Withdraw"), offered(row(page, "Ferry timetable changes in January")));
        page = chiara.press(row(page, "A winter of chamber music"), "Delete");
        assertEquals("Delete Article \"A winter of chamber music\" · The Harbour Gazette", page.title());
        page = chiara.submit(page, "form.crud-form");
        assertEquals("Article \"A winter of chamber music\" has been deleted.", flash(page));
        assertEquals(4, newsroom_.stories.count());
        assertEquals(List.of("chiara.c deleted winter-chamber-music"), newsroom_.history);
    }

    @Test
    void aSearchSurvivesAnEdit() {
        var erin = loggedIn("erin.e");
        var page = erin.submit(erin.open(ADMIN + "articles"), "form.crud-search", "crudSearch", "MALIK");
        assertEquals("Articles matching 'MALIK': 2", page.selectFirst(".crud-count").text());
        page = erin.click(page, "Title");
        assertEquals(List.of("A winter of chamber music", "Lighthouse opens for visitors"), column(page, "title"));

        page = erin.press(row(page, "Lighthouse opens for visitors"), "Edit");
        // cancelling leads back to the search
        assertTrue(page.selectFirst("a:contains(Cancel)").attr("href").contains("crudSearch=MALIK"));
        page = erin.submit(page, "form.crud-form", "summary", "From April, on Sundays.");
        assertEquals("Article \"Lighthouse opens for visitors\" has been updated.", flash(page));
        assertEquals("Articles matching 'MALIK': 2", page.selectFirst(".crud-count").text());
        assertEquals("ascending", page.selectFirst("th.crud-col-title").attr("aria-sort"));
        assertEquals("Lighthouse opens for visitors", erin.targetRow(page).child(0).text());
    }

    @Test
    void theArticlesAreFilteredByTheirStatus() {
        var erin = loggedIn("erin.e");
        var page = erin.open(ADMIN + "articles");
        assertEquals(List.of("Status", "Section"), page.select(".crud-filter-label").eachText());
        page = erin.open(page.selectFirst("nav.crud-filter[aria-label=Filter by Status] a:contains(review)").attr("href"));
        assertEquals(List.of("Council votes on the new quay", "Lighthouse opens for visitors"), column(page, "title"));
        assertEquals("review", page.selectFirst("nav.crud-filter[aria-label=Filter by Status] .crud-filter-current").text());
    }

    @Test
    void anArticleIsFiledUnderTopics() {
        var erin = loggedIn("erin.e");
        var page = erin.open(ADMIN + "articles/edit/5");
        assertEquals("Edit Article \"Lighthouse opens for visitors\" · The Harbour Gazette", page.title());
        Administrator.assertFormIsLabelled(page);
        assertEquals(List.of("Council", "Harbour", "Visitors"), page.select("fieldset.crud-field-topics label.crud-pick").eachText());
        assertEquals(List.of("Harbour", "Visitors"), page.select("fieldset.crud-field-topics label.crud-pick:has(input[checked])").eachText());

        page.selectFirst("fieldset.crud-field-topics label.crud-pick:contains(Council) input").attr("checked", true);
        page.selectFirst("fieldset.crud-field-topics label.crud-pick:contains(Visitors) input").removeAttr("checked");
        page = erin.submit(page, "form.crud-form");
        assertEquals("Article \"Lighthouse opens for visitors\" has been updated.", flash(page));
        page = erin.submit(erin.open(ADMIN + "articles"), "form.crud-search", "crudSearch", "Lighthouse");
        assertEquals("Council, Harbour", row(page, "Lighthouse opens for visitors").selectFirst("td.crud-col-topics").text());

        // the topic shows the same from its side
        page = erin.open(ADMIN + "topics/edit/2");
        assertEquals(List.of("Council votes on the new quay", "Lighthouse opens for visitors"),
            page.select("fieldset.crud-field-stories label.crud-pick:has(input[checked])").eachText());
    }

    @Test
    void aTopicDoesntChangeAPublishedArticleForAnEditor() {
        var erin = loggedIn("erin.e");
        var page = erin.press(row(erin.open(ADMIN + "topics"), "Harbour"), "Edit");
        // only the editor in chief changes a published article, its topics
        // included
        var ferry = page.selectFirst("fieldset.crud-field-stories label.crud-pick:contains(Ferry timetable) input");
        assertTrue(ferry.hasAttr("disabled"));
        assertTrue(ferry.hasAttr("checked"));
        assertFalse(page.selectFirst("fieldset.crud-field-stories label.crud-pick:contains(Lighthouse) input").hasAttr("disabled"));
        page.select("fieldset.crud-field-stories input").removeAttr("checked");
        erin.submit(page, "form.crud-form");
        assertEquals(List.of("Ferry timetable changes in January"),
            erin.press(row(erin.open(ADMIN + "topics"), "Harbour"), "Edit").select("fieldset.crud-field-stories label.crud-pick:has(input[checked])").eachText());

        var chiara = loggedIn("chiara.c");
        page = chiara.press(row(chiara.open(ADMIN + "topics"), "Harbour"), "Edit");
        assertFalse(page.selectFirst("fieldset.crud-field-stories label.crud-pick:contains(Ferry timetable) input").hasAttr("disabled"));
    }

    @Test
    void aTopicOfAPublishedArticleIsOnlyDeletedByTheChief() {
        var erin = loggedIn("erin.e");
        var page = erin.open(ADMIN + "topics");
        assertEquals(List.of("Edit"), offered(row(page, "Harbour")));
        assertEquals(List.of("Edit", "Delete"), offered(row(page, "Council")));
        page = erin.open(ADMIN + "topics/delete/1");
        assertEquals("Topic \"Harbour\" can't be deleted, since it's linked to \"Ferry timetable changes in January\", which you can't change.", flash(page));

        // the articles that go with a topic are named before it's deleted
        var chiara = loggedIn("chiara.c");
        page = chiara.press(row(chiara.open(ADMIN + "topics"), "Harbour"), "Delete");
        assertEquals("Council votes on the new quay, Ferry timetable changes in January, Lighthouse opens for visitors",
            page.selectFirst("dd.crud-col-stories").text());
        page = chiara.submit(page, "form.crud-form");
        assertEquals("Topic \"Harbour\" has been deleted.", flash(page));
    }

    @Test
    void publishingAnArticleKeepsItsTopics() {
        var erin = loggedIn("erin.e");
        var page = erin.submit(erin.open(ADMIN + "articles"), "form.crud-search", "crudSearch", "Lighthouse");
        page = erin.submit(erin.press(row(page, "Lighthouse opens for visitors"), "Publish"), "form.crud-form");
        assertEquals("published", row(page, "Lighthouse opens for visitors").selectFirst(".crud-badge-published").text());
        assertEquals("Harbour, Visitors", row(page, "Lighthouse opens for visitors").selectFirst("td.crud-col-topics").text());
    }

    @Test
    void theEditorAndTheChiefEditTheSameArticle() {
        var erin = loggedIn("erin.e");
        var chiara = loggedIn("chiara.c");
        var hers = erin.open(ADMIN + "articles/edit/3");
        var chiefs = chiara.open(ADMIN + "articles/edit/3");

        chiara.submit(chiefs, "form.crud-form", "section", "news", "featured", "true");

        var page = erin.submit(hers, "form.crud-form", "title", "A winter of chamber music, at last");
        assertEquals(1, errors(page).size());
        assertTrue(errors(page).get(0).startsWith("This Article was changed while you were editing it."));
        assertEquals("Now stored: news", page.getElementById("crud-section-conflict").text());
        assertEquals("Now stored: Yes", page.getElementById("crud-featured-conflict").text());
        assertEquals("Now stored: A winter of chamber music", page.getElementById("crud-title-conflict").text());
        assertFormIsLabelled(page);

        // taking over what the chief chose and saving again
        page = erin.submit(page, "form.crud-form", "section", "news", "featured", "true");
        assertEquals("Article \"A winter of chamber music, at last\" has been updated.", flash(page));
        var stored = newsroom_.stories.restore(3);
        assertEquals("A winter of chamber music, at last", stored.getTitle());
        assertEquals("news", stored.getSection());
        assertTrue(stored.isFeatured());
    }

    @Test
    void theMenuIsArrangedByMovingItsItems() {
        var chiara = loggedIn("chiara.c");
        var page = chiara.open(ADMIN + "menu");
        assertEquals("Menu items · The Harbour Gazette", page.title());
        assertEquals(List.of("Home", "News", "Culture", "Sport"), column(page, "label"));
        assertEquals("Order", page.selectFirst("th.crud-move").text());
        // the first can't go up and the last can't go down
        assertTrue(row(page, "Home").select("button[title$=up]").isEmpty());
        assertTrue(row(page, "Sport").select("button[title$=down]").isEmpty());
        assertEquals("Move Sport up", row(page, "Sport").selectFirst("button[title='Move Sport up']").attr("aria-label"));

        page = chiara.press(row(page, "Sport"), "Move Sport up");
        assertEquals(List.of("Home", "News", "Sport", "Culture"), column(page, "label"));
        assertEquals("Sport", chiara.targetRow(page).child(0).text());
        assertNull(flash(page));

        // home stays first, so it has no move buttons and nothing moves past it
        assertTrue(row(page, "Home").select(".crud-move button").isEmpty());
        assertTrue(row(page, "News").select("button[title$=up]").isEmpty());
        var form = chiara.press(row(page, "Sport"), "Edit");
        page = chiara.submitTo(form, "form.crud-form", ADMIN + "menu/move/2/up");
        assertEquals("Menu item \"Home\" stays where it is, so Menu item \"News\" can't be moved past it.", flash(page));
        assertEquals("warn", flashKind(page));
        page = chiara.submitTo(form, "form.crud-form", ADMIN + "menu/move/1/down");
        assertEquals("Menu item \"Home\" stays where it is.", flash(page));
        assertEquals(List.of("Home", "News", "Sport", "Culture"), column(page, "label"));
        assertEquals(List.of("chiara.c moved Sport up"), newsroom_.history);

        // a sorted list can't be arranged, and says how to get back
        page = chiara.click(page, "Label");
        assertEquals(List.of("Culture", "Home", "News", "Sport"), column(page, "label"));
        assertTrue(page.select("th.crud-move, td.crud-move").isEmpty());
        page = chiara.click(page, "Back to the manual order");
        assertEquals(List.of("Home", "News", "Sport", "Culture"), column(page, "label"));
    }

    @Test
    void aNewMenuItemGoesLast() {
        var chiara = loggedIn("chiara.c");
        var page = chiara.click(chiara.open(ADMIN + "menu"), "Add Menu item");
        assertEquals("url", page.getElementById("crud-url").attr("type"));
        assertEquals("Address *", page.selectFirst("label[for=crud-url]").text());
        // where an item sits isn't typed
        assertNull(page.getElementById("crud-ordinal"));

        page = chiara.submit(page, "form.crud-form", "label", "Tides", "url", "tides");
        assertEquals(List.of("Address has to be a web address."), errors(page));

        page = chiara.submit(page, "form.crud-form", "url", "https://gazette.example.com/tides");
        assertEquals("Menu item \"Tides\" has been added.", flash(page));
        assertEquals(List.of("Home", "News", "Culture", "Sport", "Tides"), column(page, "label"));

        // deleting one from the middle leaves the others in their order
        page = chiara.submit(chiara.press(row(page, "Culture"), "Delete"), "form.crud-form");
        assertEquals("Menu item \"Culture\" has been deleted.", flash(page));
        assertEquals(List.of("Home", "News", "Sport", "Tides"), column(page, "label"));
        page = chiara.press(row(page, "Tides"), "Move Tides up");
        assertEquals(List.of("Home", "News", "Tides", "Sport"), column(page, "label"));
    }
}
