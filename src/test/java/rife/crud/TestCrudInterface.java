/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.database.Datasource;
import rife.database.DbQueryManager;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudArticle;
import rifetestmodels.CrudChapter;
import rifetestmodels.CrudSubscriber;
import rifetestmodels.CrudNumbered;
import rifetestmodels.CrudUnlisted;

import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudInterface {
    private final Datasource datasource_ = TestDatasources.H2;
    private MockConversation conversation_;
    private GenericQueryManager<CrudArticle> articles_;
    private GenericQueryManager<CrudSubscriber> subscribers_;

    @BeforeEach
    void setup() {
        articles_ = GenericQueryManagerFactory.instance(datasource_, CrudArticle.class);
        subscribers_ = GenericQueryManagerFactory.instance(datasource_, CrudSubscriber.class);
        try {
            articles_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        try {
            subscribers_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        articles_.install();
        subscribers_.install();
        conversation_ = new MockConversation(new CrudAdminSite(datasource_));
    }

    @AfterEach
    void tearDown() {
        try {
            articles_.remove();
            subscribers_.remove();
        } catch (Exception e) {
            // already gone
        }
    }

    private int addArticle(String title, String status, boolean featured, int ordinal) {
        var article = new CrudArticle();
        article.setTitle(title);
        article.setAuthor("Geert");
        article.setStatus(status);
        article.setFeatured(featured);
        article.setOrdinal(ordinal);
        return articles_.save(article);
    }

    private String get(String url) {
        return conversation_.doRequest(url).getText();
    }

    @Test
    void testTheFlashSaysWhetherSomethingWentWell() {
        var id = addArticle("Draft", "draft", false, 0);
        conversation_.doRequest("/admin/crudArticle/action/publish/" + id, new MockRequest().method(RequestMethod.POST));
        var good = get("/admin/crudArticle");
        assertTrue(good.contains("<p class=\"crud-flash crud-flash-good\" role=\"status\">The article has been published.</p>"), good);

        // what didn't happen interrupts, since it has to be acted on
        conversation_.doRequest("/admin/crudArticle/action/publish/" + id, new MockRequest().method(RequestMethod.POST));
        var warned = get("/admin/crudArticle");
        assertTrue(warned.contains("<p class=\"crud-flash crud-flash-warn\" role=\"alert\">The 'Publish' action doesn't apply to Article &quot;Draft&quot;.</p>"), warned);

        conversation_.doRequest("/admin/crudArticle/edit/9999");
        var missing = get("/admin/crudArticle");
        assertTrue(missing.contains("crud-flash-warn\" role=\"alert\">Article 9999 no longer exists."), missing);

        // and the message is a part of the content that it's about
        var main = missing.substring(missing.indexOf("<main"));
        assertTrue(main.contains("crud-flash"), missing);
    }

    @Test
    void testADeletionThatTheDatabaseRefusesIsAnError() {
        var id = addArticle("Referenced", "draft", false, 0);
        var manager = new DbQueryManager(datasource_);
        manager.executeUpdate("CREATE TABLE CrudReference (article INT REFERENCES CrudArticle(id))");
        try {
            manager.executeUpdate("INSERT INTO CrudReference (article) VALUES (" + id + ")");

            conversation_.doRequest("/admin/crudArticle/delete/" + id, new MockRequest().method(RequestMethod.POST));
            assertEquals(1, articles_.count());
            var browse = get("/admin/crudArticle");
            assertTrue(browse.contains("<p class=\"crud-flash crud-flash-error\" role=\"alert\">Article &quot;Referenced&quot; can't be deleted, since a constraint in the database doesn't allow it.</p>"), browse);
        } finally {
            manager.executeUpdate("DROP TABLE CrudReference");
        }
    }

    @Test
    void testEveryPageIsNamedInItsTitle() {
        var id = addArticle("Named", "draft", false, 0);
        assertTrue(get("/admin/").contains("<title>Overview &middot; Test Administration</title>"));
        assertTrue(get("/admin/crudArticle").contains("<title>Articles &middot; Test Administration</title>"));
        assertTrue(get("/admin/crudArticle/add").contains("<title>Add Article &middot; Test Administration</title>"));
        // a page about one instance names it, the way the messages do
        var edit = get("/admin/crudArticle/edit/" + id);
        assertTrue(edit.contains("<title>Edit Article &quot;Named&quot; &middot; Test Administration</title>"), edit);
        assertTrue(edit.contains("<h1>Edit Article &quot;Named&quot;</h1>"), edit);
        var delete = get("/admin/crudArticle/delete/" + id);
        assertTrue(delete.contains("<title>Delete Article &quot;Named&quot; &middot; Test Administration</title>"), delete);
        assertTrue(delete.contains("<h1>Delete Article &quot;Named&quot;</h1>"), delete);
        var archive = get("/admin/crudArticle/action/archive/" + id);
        assertTrue(archive.contains("<title>Archive Article &quot;Named&quot; &middot; Test Administration</title>"), archive);
        assertTrue(archive.contains("<h1>Archive Article &quot;Named&quot;</h1>"), archive);
        // while the header keeps the name of the administration
        assertTrue(get("/admin/crudArticle").contains(">Test Administration</a>"));
    }

    @Test
    void testTheMenuMarksTheEntityThatIsShown() {
        var browse = get("/admin/crudArticle");
        assertTrue(browse.contains("<nav class=\"crud-menu\" aria-label=\"Menu\">"), browse);
        assertTrue(browse.contains("<a class=\"crud-current\" aria-current=\"page\" href=\"http://localhost/admin/crudArticle\">Articles</a>"), browse);
        assertTrue(browse.contains("<a href=\"http://localhost/admin/subscribers\">Subscribers</a>"), browse);
        assertTrue(browse.contains("<a href=\"/\">Website</a>"), browse);
        assertFalse(browse.contains("class=\"\""), browse);
        // and the content can be reached without going through it
        // through an id that no field can have, since those are named
        // after properties, which hold no hyphen
        assertTrue(browse.contains("<a class=\"crud-skip\" href=\"#crud-main-content\">"), browse);
        assertTrue(browse.contains("<main class=\"crud-main\" id=\"crud-main-content\">"), browse);
    }

    @Test
    void testTheCurrentPageOfTheListIsMarked() {
        for (var i = 0; i < 7; i++) {
            addArticle("Item " + i, "draft", false, i);
        }
        var browse = get("/admin/crudArticle?crudOffset=3");
        assertTrue(browse.contains("<nav class=\"crud-pages\" aria-label=\"Pages\">"), browse);
        assertTrue(browse.contains("<span class=\"crud-page crud-page-current\" aria-current=\"page\">2</span>"), browse);
        assertTrue(browse.contains("rel=\"next\">Next &rsaquo;</a>"), browse);
        assertTrue(browse.contains(">1</a>"), browse);
        assertTrue(browse.contains(">3</a>"), browse);

        // an offset that was typed starts on the page that it falls in, so
        // the rows and the marked page agree
        var typed = get("/admin/crudArticle?crudOffset=4");
        assertTrue(typed.contains(">Item 3</td>"), typed);
        assertFalse(typed.contains(">Item 6</td>"), typed);
        assertTrue(typed.contains("aria-current=\"page\">2</span>"), typed);

        // a list that fits on one page has no pages to mark
        articles_.delete(articles_.getDeleteQuery().where("title", "!=", "Item 0"));
        assertFalse(get("/admin/crudArticle").contains("crud-pages"));
    }

    @Test
    void testEveryCellSaysWhatItHolds() {
        var featured = addArticle("Loud", "draft", true, 0);
        addArticle("Quiet", "draft", false, 1);
        var browse = get("/admin/crudArticle");

        // the columns can be styled by property and by the kind of value
        assertTrue(browse.contains("<th scope=\"col\" class=\"crud-col-title crud-type-text\""), browse);
        assertTrue(browse.contains("<td class=\"crud-col-title crud-type-text\" data-label=\"Title\">Loud</td>"), browse);
        assertTrue(browse.contains("<th scope=\"col\" class=\"crud-col-featured crud-type-bool\""), browse);
        // a boolean reads as an answer
        assertTrue(browse.contains("<td class=\"crud-col-featured crud-type-bool\" data-label=\"Featured\"><span class=\"crud-bool crud-bool-yes\">Yes</span></td>"), browse);
        assertTrue(browse.contains("<span class=\"crud-bool crud-bool-no\">No</span>"), browse);
        assertFalse(browse.contains(">true<"), browse);
        // and a narrow screen can label each cell from the cell itself
        assertTrue(browse.contains("<td class=\"crud-actions\" data-label=\"Actions\">"), browse);
        assertTrue(browse.contains("<td class=\"crud-move\" data-label=\"Order\">"), browse);

        // every row can be pointed at
        assertTrue(browse.contains("<tr id=\"crud-row-" + featured + "\">"), browse);

        // the details before a deletion read the same
        var delete = get("/admin/crudArticle/delete/" + featured);
        assertTrue(delete.contains("<dt class=\"crud-col-featured crud-type-bool\">Featured</dt><dd class=\"crud-col-featured crud-type-bool\"><span class=\"crud-bool crud-bool-yes\">Yes</span></dd>"), delete);
        assertTrue(delete.contains("<button class=\"crud-button crud-danger crud-confirm\" type=\"submit\">Delete</button>"), delete);
    }

    @Test
    void testANumberIsAlignedAsOne() {
        var entity = new CrudEntity<>(CrudSubscriber.class, new CrudEntityOptions<>());
        assertEquals("number", entity.valueKind("visits"));
        assertEquals("bool", entity.valueKind("active"));
        assertEquals("text", entity.valueKind("email"));
        var scheduled = new CrudEntity<>(rifetestmodels.CrudScheduled.class, new CrudEntityOptions<>());
        assertEquals("date", scheduled.valueKind("publishAt"));
    }

    @Test
    void testTheButtonsOfARowNameIt() {
        var first = addArticle("First", "draft", false, 0);
        addArticle("Second", "draft", false, 1);
        var browse = get("/admin/crudArticle");
        assertTrue(browse.contains(">Edit<span class=\"crud-hidden\"> First</span></a>"), browse);
        assertTrue(browse.contains(">Delete<span class=\"crud-hidden\"> First</span></a>"), browse);
        assertTrue(browse.contains(">Publish<span class=\"crud-hidden\"> First</span></button>"), browse);
        assertTrue(browse.contains(">Archive<span class=\"crud-hidden\"> First</span></button>"), browse);
        assertTrue(browse.contains("aria-label=\"Move First down\""), browse);
        assertTrue(browse.contains("aria-label=\"Move Second up\""), browse);

        // a blank title leaves the naming to the next text that the row shows
        var unnamed = articles_.restore(first);
        unnamed.setTitle(" ");
        articles_.save(unnamed);
        assertTrue(get("/admin/crudArticle").contains(">Edit<span class=\"crud-hidden\"> Geert</span></a>"));
    }

    @Test
    void testARowIsNamedByTextRatherThanByANumberOrAnAnswer() {
        var manager = GenericQueryManagerFactory.instance(datasource_, CrudNumbered.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var named = new CrudNumbered();
            named.setCount(3);
            named.setMade(new java.util.Date(0));
            named.setActive(true);
            named.setName("Widget");
            manager.save(named);
            var nameless = new CrudNumbered();
            nameless.setCount(4);
            var nameless_id = manager.save(nameless);
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource_).entity(CrudNumbered.class, e -> e.label("Part")));
                }
            });
            var browse = conversation.doRequest("/admin/crudNumbered").getText();
            assertTrue(browse.contains(">Edit<span class=\"crud-hidden\"> Widget</span></a>"), browse);
            // without any text it's named by what it is
            assertTrue(browse.contains(">Edit<span class=\"crud-hidden\"> Part " + nameless_id + "</span></a>"), browse);
        } finally {
            manager.remove();
        }
    }

    @Test
    void testARowIsNamedTheWayItsCellShowsIt() {
        addArticle("secret-token-12345", "draft", false, 0);
        addArticle("A \"q\" <b>&", "draft", false, 1);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .column("title", (article, value) ->
                        value.startsWith("secret") ? CrudCell.text("****" + value.substring(value.length() - 4)) : null)
                    .column("author", (article, value) -> CrudCell.html("<em>" + value + "</em>"))));
            }
        });
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        // what a renderer hides from the page stays out of the name too
        assertTrue(browse.contains(">Edit<span class=\"crud-hidden\"> ****2345</span></a>"), browse);
        assertFalse(browse.contains("secret-token"), browse);
        // and the name is written as text, in the span and in the attribute
        assertTrue(browse.contains(">Edit<span class=\"crud-hidden\"> A &quot;q&quot; &lt;b&gt;&amp;</span></a>"), browse);
        assertTrue(browse.contains("aria-label=\"Move A &quot;q&quot; &lt;b&gt;&amp; up\""), browse);

        // markup isn't a name, so the next text names the row
        var titled = articles_.restore(articles_.restore(articles_.getRestoreQuery().where("ordinal", "=", 1)).get(0).getId());
        titled.setTitle(" ");
        articles_.save(titled);
        var marked = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(marked.contains(">Edit<span class=\"crud-hidden\"> draft</span></a>"), marked);
    }

    @Test
    void testARendererGetsTheValueAsTheCellWouldShowIt() {
        addArticle("Labelled", "published", true, 0);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .valueLabels("status", Map.of("published", "On the site"))
                    .column("status", (article, value) -> CrudCell.badge(value, article.getStatus()))
                    .column("featured", (article, value) -> CrudCell.text("[" + value + "]"))));
            }
        });
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("crud-badge-published\">On the site</span>"), browse);
        assertTrue(browse.contains(">[Yes]<"), browse);
    }

    @Test
    void testARowLinkLeadsWhereItSaysOnTheRowsItAppliesTo() {
        addArticle("Public", "published", false, 0);
        addArticle("Hidden", "draft", false, 1);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .rowLink("View", (c, article) -> "published".equals(article.getStatus()) ? "/articles?t=" + article.getTitle() + "&x=1" : null)));
            }
        });
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<a class=\"crud-button\" href=\"/articles?t=Public&amp;x=1\">View<span class=\"crud-hidden\"> Public</span></a>"), browse);
        assertEquals(1, browse.split(">View<", -1).length - 1, browse);
    }

    @Test
    void testTheOverviewShowsYourOwnContentAndSummaries() {
        addArticle("Draft", "draft", false, 0);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_)
                    .dashboard(c -> "<p class=\"waiting\">2 wait for a review.</p>")
                    .dashboard(c -> null)
                    .entity(CrudArticle.class, e -> e.summary(c -> "1 <draft>"))
                    .entity(CrudSubscriber.class));
            }
        });
        var overview = conversation.doRequest("/admin/").getText();
        assertTrue(overview.contains("<h1>Overview</h1>\n<p class=\"waiting\">2 wait for a review.</p>"), overview);
        assertTrue(overview.contains("<span class=\"crud-card-count\">1</span><span class=\"crud-card-summary\">1 &lt;draft&gt;</span></a>"), overview);
        assertEquals(1, overview.split("crud-card-summary", -1).length - 1, overview);
    }

    @Test
    void testMarkupWithTextNamesItsRow() {
        addArticle("Breath", "draft", false, 0);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .column("title", (article, value) -> CrudCell.html("<a href=\"/articles/1\">" + value + "</a>", value))));
            }
        });
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<a href=\"/articles/1\">Breath</a>"), browse);
        assertTrue(browse.contains(">Edit<span class=\"crud-hidden\"> Breath</span></a>"), browse);
    }

    @Test
    void testARowIsntNamedByItsIdentifierAlone() {
        var manager = GenericQueryManagerFactory.instance(datasource_, CrudUnlisted.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var row = new CrudUnlisted();
            row.setName("Named");
            var id = manager.save(row);
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource_).entity(CrudUnlisted.class));
                }
            });
            // the identifier is the first column of a bean without
            // constraints, and alone it doesn't say what the row is
            var browse = conversation.doRequest("/admin/crudUnlisted").getText();
            assertTrue(browse.contains(">Edit<span class=\"crud-hidden\"> Named</span></a>"), browse);
            assertFalse(browse.contains("crud-hidden\"> " + id + "<"), browse);
        } finally {
            manager.remove();
        }
    }

    @Test
    void testAnAdditionOpensTheListWhereItsRowIs() {
        // three rows to a page, so a fifth one is on the second page
        for (var i = 0; i < 4; i++) {
            addArticle("Article " + i, "draft", false, i);
            var subscriber = new rifetestmodels.CrudSubscriber();
            subscriber.setEmail("reader" + i + "@example.com");
            subscribers_.save(subscriber);
        }

        var article = conversation_.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Added")
            .parameter("status", "draft"));
        var article_id = articles_.restoreFirst(articles_.getRestoreQuery().where("title", "=", "Added")).getId();
        assertTrue(article.getHeader("Location").endsWith("/admin/crudArticle?crudOffset=3#crud-row-" + article_id), article.getHeader("Location"));

        var subscriber = conversation_.doRequest("/admin/subscribers/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "added@example.com"));
        var subscriber_id = subscribers_.restoreFirst(subscribers_.getRestoreQuery().where("email", "=", "added@example.com")).getId();
        assertTrue(subscriber.getHeader("Location").endsWith("/admin/subscribers?crudOffset=3#crud-row-" + subscriber_id), subscriber.getHeader("Location"));

        // and the page it names is the one that shows it
        var browse = get("/admin/crudArticle?crudOffset=3");
        assertTrue(browse.contains("id=\"crud-row-" + article_id + "\""), browse);
    }

    @Test
    void testAnAdditionToAListOpensThePageOfThatList() {
        var manager = GenericQueryManagerFactory.instance(datasource_, CrudChapter.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource_).entity(CrudChapter.class, e -> e.pageSize(3)));
                }
            });
            // book 1 holds two chapters and book 2 four, shown book by book
            for (var book = 1; book <= 2; book++) {
                for (var i = 0; i < book * 2; i++) {
                    var chapter = new CrudChapter();
                    chapter.setBookId(book);
                    chapter.setTitle("Book " + book + " chapter " + i);
                    chapter.setPosition(i);
                    manager.save(chapter);
                }
            }

            // the third chapter of book 1 is the third row of all of them
            var first = conversation.doRequest("/admin/crudChapter/add", new MockRequest()
                .method(RequestMethod.POST)
                .parameter("bookId", "1")
                .parameter("title", "Book 1 added"));
            var first_id = manager.restoreFirst(manager.getRestoreQuery().where("title", "=", "Book 1 added")).getId();
            assertTrue(first.getHeader("Location").endsWith("/admin/crudChapter#crud-row-" + first_id), first.getHeader("Location"));

            // while the fifth chapter of book 2 comes after all of book 1
            var second = conversation.doRequest("/admin/crudChapter/add", new MockRequest()
                .method(RequestMethod.POST)
                .parameter("bookId", "2")
                .parameter("title", "Book 2 added"));
            var second_id = manager.restoreFirst(manager.getRestoreQuery().where("title", "=", "Book 2 added")).getId();
            assertTrue(second.getHeader("Location").endsWith("/admin/crudChapter?crudOffset=6#crud-row-" + second_id), second.getHeader("Location"));
            assertTrue(conversation.doRequest("/admin/crudChapter?crudOffset=6").getText().contains("id=\"crud-row-" + second_id + "\""));
        } finally {
            manager.remove();
        }
    }

    @Test
    void testARefusalNamesWhatIsRefused() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.role("editors")));
            }
        });
        var refused = conversation.doRequest("/admin/crudArticle");
        assertEquals(403, refused.getStatus());
        assertTrue(refused.getText().contains("You don't have access to the CrudArticles."), refused.getText());
    }

    @Test
    void testAnOperationLeadsBackToItsRow() {
        var id = addArticle("Kept", "draft", false, 0);
        var other = addArticle("Gone", "draft", false, 1);

        var edit = get("/admin/crudArticle/edit/" + id);
        var baseline = Pattern.compile("name=\"crudBaseline\" value=\"([0-9a-f]+)\"").matcher(edit);
        assertTrue(baseline.find(), edit);
        var saved = conversation_.doRequest("/admin/crudArticle/edit/" + id + "?crudSort=title", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("crudBaseline", baseline.group(1))
            .parameter("title", "Kept still")
            .parameter("status", "draft"));
        assertTrue(saved.getHeader("Location").endsWith("/admin/crudArticle?crudSort=title#crud-row-" + id), saved.getHeader("Location"));

        var moved = conversation_.doRequest("/admin/crudArticle/move/" + id + "/down", new MockRequest().method(RequestMethod.POST));
        assertTrue(moved.getHeader("Location").endsWith("#crud-row-" + id), moved.getHeader("Location"));

        var acted = conversation_.doRequest("/admin/crudArticle/action/publish/" + id, new MockRequest().method(RequestMethod.POST));
        assertTrue(acted.getHeader("Location").endsWith("#crud-row-" + id), acted.getHeader("Location"));

        // the row is pointed at the way it's written, whatever the URL wrote
        var padded = conversation_.doRequest("/admin/crudArticle/action/publish/000" + id, new MockRequest().method(RequestMethod.POST));
        assertTrue(padded.getHeader("Location").endsWith("#crud-row-" + id), padded.getHeader("Location"));

        // a deletion that is refused leaves the row there to point at
        var published = addArticle("Published", "published", false, 2);
        var refused = conversation_.doRequest("/admin/crudArticle/delete/" + published, new MockRequest().method(RequestMethod.POST));
        assertTrue(refused.getHeader("Location").endsWith("/admin/crudArticle#crud-row-" + published), refused.getHeader("Location"));

        // a row that is gone has nothing to point at
        var deleted = conversation_.doRequest("/admin/crudArticle/delete/" + other, new MockRequest().method(RequestMethod.POST));
        assertTrue(deleted.getHeader("Location").endsWith("/admin/crudArticle"), deleted.getHeader("Location"));
        var missing = conversation_.doRequest("/admin/crudArticle/edit/9999");
        assertTrue(missing.getHeader("Location").endsWith("/admin/crudArticle"), missing.getHeader("Location"));
    }

    @Test
    void testTheListSaysHowMuchItHoldsAndHowToGetBack() {
        addArticle("Alpha", "draft", false, 0);
        addArticle("Beta", "draft", false, 1);

        var all = get("/admin/crudArticle");
        assertTrue(all.contains("<span class=\"crud-count\">Articles: 2</span>"), all);
        assertFalse(all.contains("Show all"), all);
        assertFalse(all.contains("manual order"), all);

        var searched = get("/admin/crudArticle?crudSearch=alp");
        assertTrue(searched.contains("<span class=\"crud-count\">Articles matching 'alp': 1</span> <a href=\"http://localhost/admin/crudArticle\">Show all</a>"), searched);
        // showing everything again keeps the order that was chosen
        var sortedSearch = get("/admin/crudArticle?crudSearch=alp&crudSort=title&crudDir=desc");
        assertTrue(sortedSearch.contains("<a href=\"http://localhost/admin/crudArticle?crudSort=title&amp;crudDir=desc\">Show all</a>"), sortedSearch);
        var nothing = get("/admin/crudArticle?crudSearch=zzz&crudSort=title");
        assertTrue(nothing.contains("<a class=\"crud-button\" href=\"http://localhost/admin/crudArticle?crudSort=title\">Show all</a>"), nothing);

        // a sort hides the order that the articles are moved in
        var sorted = get("/admin/crudArticle?crudSort=title&crudSearch=a");
        assertTrue(sorted.contains("Articles matching 'a': 2"), sorted);
        assertTrue(sorted.contains("<a href=\"http://localhost/admin/crudArticle?crudSearch=a\">Back to the manual order</a>"), sorted);
        // which an entity without one doesn't have
        subscribers_.save(subscriber("a@example.com"));
        assertFalse(get("/admin/subscribers?crudSort=email").contains("manual order"));
    }

    private static CrudSubscriber subscriber(String email) {
        var subscriber = new CrudSubscriber();
        subscriber.setEmail(email);
        return subscriber;
    }

    @Test
    void testAFormLeadsFromEachErrorToItsField() {
        var page = conversation_.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "")
            .parameter("status", "draft")).getText();

        // the alert wraps the list, so that the list stays a list
        assertTrue(page.contains("<div class=\"crud-errors\" role=\"alert\"><ul>"), page);
        assertTrue(page.contains("<li><a href=\"#crud-title\">Title is required.</a></li>"), page);
        assertTrue(page.contains("<div class=\"crud-field crud-field-title crud-invalid\">"), page);
        assertTrue(page.contains("<p class=\"crud-fielderror\" id=\"crud-title-error\">"), page);
        var control = page.substring(page.indexOf("<input class=\"crud-input\" id=\"crud-title\""));
        control = control.substring(0, control.indexOf('>') + 1);
        assertTrue(control.contains(" aria-describedby=\"crud-title-error\" aria-invalid=\"true\""), control);

        // a field without anything wrong says nothing of the sort
        var author = page.substring(page.indexOf("<input class=\"crud-input\" id=\"crud-author\""));
        author = author.substring(0, author.indexOf('>') + 1);
        assertFalse(author.contains("aria-"), author);

        // a checkbox sits before its label
        assertTrue(page.contains("<div class=\"crud-field crud-field-featured crud-checkfield\">"), page);
        // and an empty choice says what it is
        assertTrue(page.contains("<option value=\"\">None</option>"), page);
    }

    @Test
    void testTheHelpOfAFieldIsReadWithIt() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .help("title", "What the readers see first.")));
            }
        });
        var form = conversation.doRequest("/admin/crudArticle/add").getText();
        assertTrue(form.contains("<p class=\"crud-help\" id=\"crud-title-help\">What the readers see first.</p>"), form);
        assertTrue(form.contains("id=\"crud-title\" name=\"title\" type=\"text\" value=\"\" maxlength=\"60\" required aria-describedby=\"crud-title-help\">"), form);
    }

    @Test
    void testTheStylesGiveWayToTheApplication() {
        var page = get("/admin/");
        var link = Pattern.compile("<link rel=\"stylesheet\" href=\"http://localhost([^\"]+)\">").matcher(page);
        assertTrue(link.find(), page);
        var styles = get(link.group(1));
        // a layer loses to any style of the application, however specific
        assertTrue(styles.startsWith("@layer crud {"), styles);
        assertTrue(styles.contains("color-scheme: light dark;"), styles);
        // the page itself too, which is what its scrollbars follow
        assertTrue(page.contains("<meta name=\"color-scheme\" content=\"light dark\">"), page);
        // a value that can't be broken up stays inside its card
        assertTrue(styles.contains("grid-template-columns: 7rem minmax(0, 1fr)"), styles);
        assertTrue(styles.contains("overflow-wrap: anywhere;"), styles);
        assertTrue(styles.contains("accent-color: var(--crud-accent);"), styles);
        assertFalse(styles.contains("prefers-color-scheme"), styles);
        // the last row of a narrow list lays its cells out like the others,
        // so the rule that drops its border changes nothing else
        var last = Pattern.compile("tr:last-child td \\{([^}]*)}").matcher(styles);
        while (last.find()) {
            assertFalse(last.group(1).contains("display"), last.group(1));
        }
    }
}
