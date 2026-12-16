/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.crud.exceptions.DuplicatePageNameException;
import rife.crud.exceptions.InvalidPageNameException;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.engine.elements.CsrfProtected;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudArticle;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudPages {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudArticle> articles_;

    @BeforeEach
    void setup() {
        articles_ = GenericQueryManagerFactory.instance(datasource_, CrudArticle.class);
        try {
            articles_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        articles_.install();
    }

    @AfterEach
    void tearDown() {
        articles_.remove();
    }

    private MockConversation admin(Consumer<CrudAdmin> configuration) {
        return new MockConversation(new Site() {
            public void setup() {
                before(new CsrfProtected());
                var admin = new CrudAdmin(datasource_);
                configuration.accept(admin);
                group("/admin", admin);
            }
        });
    }

    private int addArticle(String title, String status) {
        var article = new CrudArticle();
        article.setTitle(title);
        article.setStatus(status);
        return articles_.save(article);
    }

    @Test
    void testAPageOfTheAdministrationIsShownInsideIt() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class)
            .page("reports", "Reports", (c, page) -> page.content("<p id=\"report\">All good</p>")));

        var overview = conversation.doRequest("/admin/").getText();
        assertTrue(overview.contains("href=\"http://localhost/admin/reports\">Reports</a>"), overview);

        var reports = conversation.doRequest("/admin/reports").getText();
        assertTrue(reports.contains("<h1>Reports</h1>"), reports);
        assertTrue(reports.contains("<p id=\"report\">All good</p>"), reports);
        assertTrue(reports.contains("<title>Reports &middot; "), reports);
        // the menu says where the page is, and the styles are the
        // administration's own
        assertTrue(reports.contains("class=\"crud-current\" aria-current=\"page\" href=\"http://localhost/admin/reports\""), reports);
        assertTrue(reports.contains("/admin/style-"), reports);
    }

    @Test
    void testAPageCanShowAndHandleItsOwnForm() {
        var conversation = admin(admin -> admin
            .page("note", "Note", (c, page) -> {
                if (c.method() == RequestMethod.POST) {
                    page.flash("Noted: " + c.parameter("text"));
                    page.redirectToOverview();
                }
                page.title("Leave a note")
                    .content("<form method=\"post\" action=\"" + page.url() + "\">" + page.formInputs() +
                             "<input name=\"text\"><button>Save</button></form>");
            }));

        // an administration of pages alone has nothing to explain on its
        // overview
        var overview = conversation.doRequest("/admin/").getText();
        assertFalse(overview.contains("nothing here for you to manage"), overview);

        var form = conversation.doRequest("/admin/note").getText();
        assertTrue(form.contains("<h1>Leave a note</h1>"), form);
        assertTrue(form.contains("action=\"http://localhost/admin/note\""), form);
        var token = Pattern.compile("name=\"csrfToken\" value=\"([^\"]+)\"").matcher(form);
        assertTrue(token.find(), form);

        // without the token the protection in front refuses it
        assertEquals(403, conversation.doRequest("/admin/note", new MockRequest()
            .method(RequestMethod.POST).parameter("text", "forged")).getStatus());

        var saved = conversation.doRequest("/admin/note", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("csrfToken", token.group(1))
            .parameter("text", "hello"));
        assertEquals(302, saved.getStatus());
        assertTrue(conversation.doRequest("/admin/").getText().contains("Noted: hello"));
    }

    @Test
    void testAPageOfAnEntityHasAButtonNextToTheAddOne() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .page("stats", "Statistics", (c, page) -> page.content("<p>" + articles_.count() + " articles</p>"))));

        // also while the list is empty
        var empty = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(empty.contains("<a class=\"crud-button\" href=\"http://localhost/admin/crudArticle/page/stats\">Statistics</a>"), empty);

        addArticle("One", "draft");
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<a class=\"crud-button\" href=\"http://localhost/admin/crudArticle/page/stats\">Statistics</a>"), browse);
        var noresults = conversation.doRequest("/admin/crudArticle?crudSearch=nothing").getText();
        assertTrue(noresults.contains("href=\"http://localhost/admin/crudArticle/page/stats\""), noresults);

        var stats = conversation.doRequest("/admin/crudArticle/page/stats").getText();
        assertTrue(stats.contains("<h1>Statistics</h1>"), stats);
        assertTrue(stats.contains("<p>1 articles</p>"), stats);
        // the entity stays the one that the menu points out
        assertTrue(stats.contains("class=\"crud-current\" aria-current=\"page\" href=\"http://localhost/admin/crudArticle\""), stats);
    }

    @Test
    void testAPageOfAnEntityKeepsItsRole() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .role("editor")
                .page("stats", "Statistics", (c, page) -> fail("the page was rendered"))
                .rowPage("history", "History", (c, page) -> fail("the page was rendered"))));
        var id = addArticle("One", "draft");
        assertEquals(403, conversation.doRequest("/admin/crudArticle/page/stats").getStatus());
        assertEquals(403, conversation.doRequest("/admin/crudArticle/page/history/" + id).getStatus());
    }

    @Test
    void testAPageOfARowGetsItsInstance() {
        var url = new AtomicReference<String>();
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .rowPage("history", "History", (c, page) -> {
                    url.set(page.url());
                    page.title("History of " + page.instance().getTitle())
                        .content("<p>" + page.instance().getStatus() + "</p>");
                })));
        var id = addArticle("Kept", "published");

        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("href=\"http://localhost/admin/crudArticle/page/history/" + id + "\">History<span class=\"crud-hidden\"> Kept</span></a>"), browse);

        var history = conversation.doRequest("/admin/crudArticle/page/history/" + id).getText();
        assertTrue(history.contains("<h1>History of Kept</h1>"), history);
        assertTrue(history.contains("<p>published</p>"), history);
        assertEquals("http://localhost/admin/crudArticle/page/history/" + id, url.get());

        // the list that it was opened from goes along
        conversation.doRequest("/admin/crudArticle/page/history/" + id + "?crudSearch=Kept");
        assertEquals("http://localhost/admin/crudArticle/page/history/" + id + "?crudSearch=Kept", url.get());

        var missing = conversation.doRequest("/admin/crudArticle/page/history/9999");
        assertEquals(302, missing.getStatus());
        assertTrue(conversation.doRequest("/admin/crudArticle").getText().contains("CrudArticle 9999 no longer exists."));
    }

    @Test
    void testAPageOfARowOnlyAppliesWhereItsConditionAccepts() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .rowPage("review", "Review", (c, article) -> "draft".equals(article.getStatus()),
                    (c, page) -> page.content("<p>Reviewing</p>"))));
        var draft = addArticle("Draft", "draft");
        var published = addArticle("Published", "published");

        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("/admin/crudArticle/page/review/" + draft), browse);
        assertFalse(browse.contains("/admin/crudArticle/page/review/" + published), browse);
        // and so does its edit page
        var edit = conversation.doRequest("/admin/crudArticle/edit/" + draft).getText();
        assertTrue(edit.contains("<div class=\"crud-formpages\"><a class=\"crud-button\" href=\"http://localhost/admin/crudArticle/page/review/" + draft + "\">Review<span class=\"crud-hidden\"> Draft</span></a></div>"), edit);
        assertFalse(conversation.doRequest("/admin/crudArticle/edit/" + published).getText().contains("crud-formpages"));

        assertTrue(conversation.doRequest("/admin/crudArticle/page/review/" + draft).getText().contains("<p>Reviewing</p>"));
        var refused = conversation.doRequest("/admin/crudArticle/page/review/" + published);
        assertEquals(302, refused.getStatus());
        assertTrue(conversation.doRequest("/admin/crudArticle").getText()
            .contains("The 'Review' page doesn't apply to CrudArticle &quot;Published&quot;."));
    }

    @Test
    void testAPageOfTheAdministrationHasNoListToGoBackTo() {
        var thrown = new AtomicReference<Exception>();
        var conversation = admin(admin -> admin
            .page("reports", "Reports", (c, page) -> {
                try {
                    page.redirectToBrowse();
                } catch (IllegalStateException e) {
                    thrown.set(e);
                }
            }));
        conversation.doRequest("/admin/reports");
        assertNotNull(thrown.get());
    }

    @Test
    void testAPageNameHasToBeUsableAndUnique() {
        assertThrows(InvalidPageNameException.class, () -> new CrudAdmin(datasource_).page("no spaces", "No", (c, p) -> {}));
        assertThrows(InvalidPageNameException.class, () -> new CrudEntityOptions<CrudArticle>().rowPage("a/b", "No", (c, p) -> {}));

        assertThrows(DuplicatePageNameException.class, () -> new CrudAdmin(datasource_)
            .page("reports", "Reports", (c, p) -> {})
            .page("reports", "Again", (c, p) -> {}));
        // the page of an entity and the page of a row share their URL
        assertThrows(DuplicatePageNameException.class, () -> new CrudEntityOptions<CrudArticle>()
            .page("stats", "Statistics", (c, p) -> {})
            .rowPage("stats", "Statistics", (c, p) -> {}));
        // and the pages of the administration share theirs with the entities
        assertThrows(DuplicatePageNameException.class, () -> new CrudAdmin(datasource_)
            .entity(CrudArticle.class)
            .page("crudArticle", "Articles", (c, p) -> {}));
        assertThrows(DuplicatePageNameException.class, () -> new CrudAdmin(datasource_)
            .page("crudArticle", "Articles", (c, p) -> {})
            .entity(CrudArticle.class));
    }
}
