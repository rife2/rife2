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
import rifetestmodels.CrudDish;
import rifetestmodels.CrudSubscriber;
import rifetestmodels.CrudNumbered;
import rifetestmodels.CrudUnlisted;
import rife.crud.exceptions.InvalidPropertyTypeException;
import rife.crud.exceptions.SortByOrderedEntityException;
import rife.crud.exceptions.UnknownPropertyException;
import rife.crud.exceptions.UnlistedColumnException;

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
        assertTrue(archive.contains("<title>Archive: Article &quot;Named&quot; &middot; Test Administration</title>"), archive);
        assertTrue(archive.contains("<h1>Archive: Article &quot;Named&quot;</h1>"), archive);
        // while the header keeps the name of the administration
        assertTrue(get("/admin/crudArticle").contains(">Test Administration</a>"));
    }

    @Test
    void testTheMenuMarksTheEntityThatIsShown() {
        var browse = get("/admin/crudArticle");
        // a narrow page opens the menu as a popover, which needs no script
        assertTrue(browse.contains("<header class=\"crud-header\">\n  <button class=\"crud-menu-toggle\" type=\"button\" popovertarget=\"crud-main-menu\">Menu</button>"), browse);
        assertTrue(browse.contains("<nav class=\"crud-menu\" id=\"crud-main-menu\" popover aria-label=\"Menu\"><ul><li><a href=\"http://localhost/admin/\">Overview</a></li>"), browse);
        assertTrue(browse.contains("<li><a class=\"crud-current\" aria-current=\"page\" href=\"http://localhost/admin/crudArticle\">Articles</a></li>"), browse);
        assertTrue(browse.contains("<li><a href=\"http://localhost/admin/subscribers\">Subscribers</a></li>"), browse);
        // the links that lead out of the administration stay in the header
        assertTrue(browse.contains("<nav class=\"crud-links\" aria-label=\"Links\"><a href=\"/\">Website</a></nav>"), browse);
        assertEquals(1, browse.split(">Website</a>", -1).length - 1, browse);
        assertTrue(get("/admin/").contains("<li><a class=\"crud-current\" aria-current=\"page\" href=\"http://localhost/admin/\">Overview</a></li>"));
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
        assertTrue(browse.contains("<td class=\"crud-col-title crud-type-text crud-rowname\" data-label=\"Title\">Loud</td>"), browse);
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
        assertTrue(browse.contains(" aria-label=\"Edit First\">Edit</a>"), browse);
        assertTrue(browse.contains(" aria-label=\"Delete First\">Delete</a>"), browse);
        assertTrue(browse.contains(" aria-label=\"Publish First\">Publish</button>"), browse);
        assertTrue(browse.contains(" aria-label=\"Archive First\">Archive</button>"), browse);
        assertTrue(browse.contains("aria-label=\"Move First down\""), browse);
        assertTrue(browse.contains("aria-label=\"Move Second up\""), browse);

        // a blank title leaves the naming to the next text that the row shows
        var unnamed = articles_.restore(first);
        unnamed.setTitle(" ");
        articles_.save(unnamed);
        assertTrue(get("/admin/crudArticle").contains(" aria-label=\"Edit Geert\">Edit</a>"));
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
                    group("/admin", new CrudAdmin(datasource_).entity(CrudNumbered.class, e -> e.label("Part")
                        .rowLink("Open", (c, part) -> "/parts/" + part.getId())));
                }
            });
            var browse = conversation.doRequest("/admin/crudNumbered").getText();
            assertTrue(browse.contains(" aria-label=\"Edit Widget\">Edit</a>"), browse);
            // without any text it's named by what it is
            assertTrue(browse.contains(" aria-label=\"Edit Part " + nameless_id + "\">Edit</a>"), browse);
            var edit = conversation.doRequest("/admin/crudNumbered/edit/" + nameless_id).getText();
            assertTrue(edit.contains(" aria-label=\"Open Part " + nameless_id + "\">Open</a>"), edit);

            var lowered = new MockConversation(new Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource_).texts("rife.crud.texts.Lowered").entity(CrudNumbered.class, e -> e.label("Part")));
                }
            });
            assertTrue(lowered.doRequest("/admin/crudNumbered").getText().contains(" aria-label=\"Edit part #" + nameless_id + "\">Edit</a>"));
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
                    .column("title", (c, article, value) ->
                        value.startsWith("secret") ? CrudCell.text("****" + value.substring(value.length() - 4)) : null)
                    .column("author", (c, article, value) -> CrudCell.html("<em>" + value + "</em>"))));
            }
        });
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        // what a renderer hides from the page stays out of the name too
        assertTrue(browse.contains(" aria-label=\"Edit ****2345\">Edit</a>"), browse);
        assertFalse(browse.contains("secret-token"), browse);
        // and the name is written as text, in the span and in the attribute
        assertTrue(browse.contains(" aria-label=\"Edit A &quot;q&quot; &lt;b&gt;&amp;\">Edit</a>"), browse);
        assertTrue(browse.contains("aria-label=\"Move A &quot;q&quot; &lt;b&gt;&amp; up\""), browse);

        // markup isn't a name, so the next text names the row
        var titled = articles_.restore(articles_.restore(articles_.getRestoreQuery().where("ordinal", "=", 1)).get(0).getId());
        titled.setTitle(" ");
        articles_.save(titled);
        var marked = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(marked.contains(" aria-label=\"Edit draft\">Edit</a>"), marked);
    }

    @Test
    void testARendererGetsTheValueAsTheCellWouldShowIt() {
        addArticle("Labelled", "published", true, 0);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .valueLabels("status", Map.of("published", "On the site"))
                    .column("status", (c, article, value) -> CrudCell.badge(value, article.getStatus()))
                    .column("featured", (c, article, value) -> CrudCell.text("[" + value + "]"))));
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
        assertTrue(browse.contains("<a class=\"crud-button\" href=\"/articles?t=Public&amp;x=1\" aria-label=\"View Public\">View</a>"), browse);
        assertEquals(1, browse.split(">View<", -1).length - 1, browse);

        // the edit page leads there too, next to its title
        var ids = articles_.restore(articles_.getRestoreQuery().orderBy("ordinal")).stream().map(CrudArticle::getId).toList();
        var edit = conversation.doRequest("/admin/crudArticle/edit/" + ids.get(0)).getText();
        assertTrue(edit.contains("</h1>\n<div class=\"crud-formpages\"><a class=\"crud-button\" href=\"/articles?t=Public&amp;x=1\" aria-label=\"View Public\">View</a></div>"), edit);
        assertFalse(conversation.doRequest("/admin/crudArticle/edit/" + ids.get(1)).getText().contains("crud-formpages"));
    }

    private MockConversation admin(java.util.function.Consumer<CrudEntityOptions<CrudArticle>> articles) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, articles::accept));
            }
        });
    }

    private void addSubscriber(String email, int visits) {
        var subscriber = new CrudSubscriber();
        subscriber.setEmail(email);
        subscriber.setVisits(visits);
        subscribers_.save(subscriber);
    }

    @Test
    void testTheListOpensInTheOrderItIsGiven() {
        addSubscriber("a@example.com", 1);
        addSubscriber("b@example.com", 5);
        addSubscriber("c@example.com", 3);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudSubscriber.class, e -> e.sortByDescending("visits")));
            }
        });

        var browse = conversation.doRequest("/admin/crudSubscriber").getText();
        assertTrue(browse.indexOf("b@example.com") < browse.indexOf("c@example.com"), browse);
        // the links leave the order out, so that it isn't kept as a sort
        // somebody chose
        assertFalse(browse.contains("crudDir=desc"), browse);
        assertTrue(browse.indexOf("c@example.com") < browse.indexOf("a@example.com"), browse);

        // a header still sorts by its own column
        var by_email = conversation.doRequest("/admin/crudSubscriber?crudSort=email").getText();
        assertTrue(by_email.indexOf("a@example.com") < by_email.indexOf("b@example.com"), by_email);
    }

    @Test
    void testAnAdditionOpensThePageThatShowsItInTheOrderItIsGiven() {
        addSubscriber("a@example.com", 1);
        addSubscriber("b@example.com", 5);
        var descending = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudSubscriber.class, e -> e.pageSize(1).sortByDescending("visits")));
            }
        });
        var first = descending.doRequest("/admin/crudSubscriber/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "c@example.com")
            .parameter("visits", "9"));
        var first_id = subscribers_.restoreFirst(subscribers_.getRestoreQuery().where("email", "=", "c@example.com")).getId();
        assertTrue(first.getHeader("Location").endsWith("/admin/crudSubscriber#crud-row-" + first_id), first.getHeader("Location"));

        var ascending = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudSubscriber.class, e -> e.pageSize(1).sortBy("visits")));
            }
        });
        // ties come after the ones that were there first
        var second = ascending.doRequest("/admin/crudSubscriber/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "d@example.com")
            .parameter("visits", "5"));
        var second_id = subscribers_.restoreFirst(subscribers_.getRestoreQuery().where("email", "=", "d@example.com")).getId();
        assertTrue(second.getHeader("Location").endsWith("/admin/crudSubscriber?crudOffset=2#crud-row-" + second_id), second.getHeader("Location"));
        var page = ascending.doRequest("/admin/crudSubscriber?crudOffset=2").getText();
        assertTrue(page.contains("id=\"crud-row-" + second_id + "\""), page);

        // without a value, where it goes depends on the database
        var named = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudSubscriber.class, e -> e.pageSize(1).sortBy("name")));
            }
        });
        var unnamed = named.doRequest("/admin/crudSubscriber/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "e@example.com"));
        assertTrue(unnamed.getHeader("Location").endsWith("/admin/crudSubscriber"), unnamed.getHeader("Location"));
    }

    @Test
    void testAnOrderThatCantApplyIsRefused() {
        assertThrows(SortByOrderedEntityException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.sortBy("title")));
        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudSubscriber.class, e -> e.sortBy("nosuch")));
    }

    @Test
    void testASearchFindsAValueByItsLabel() {
        addArticle("First", "published", false, 0);
        addArticle("Second", "draft", false, 1);
        var conversation = admin(e -> e.valueLabels("status", Map.of("published", "On the site")));

        var label = conversation.doRequest("/admin/crudArticle?crudSearch=on+the+site").getText();
        assertTrue(label.contains(">First<"), label);
        assertFalse(label.contains(">Second<"), label);

        // the stored value isn't what the row shows, so it doesn't match
        var value = conversation.doRequest("/admin/crudArticle?crudSearch=publish").getText();
        assertTrue(value.contains("Nothing matches 'publish'."), value);

        // a value without a label still matches as it's shown
        var unlabelled = conversation.doRequest("/admin/crudArticle?crudSearch=draft").getText();
        assertTrue(unlabelled.contains(">Second<"), unlabelled);
        assertFalse(unlabelled.contains(">First<"), unlabelled);
    }

    @Test
    void testASearchCanLookThroughPropertiesThatArentListed() {
        addArticle("Breath", "draft", false, 0);
        var article = articles_.restore().get(0);
        article.setBody("A soft flute");
        articles_.save(article);
        var conversation = admin(e -> e.searchAlso("body"));

        var found = conversation.doRequest("/admin/crudArticle?crudSearch=flute").getText();
        assertTrue(found.contains(">Breath<"), found);

        assertThrows(InvalidPropertyTypeException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.searchAlso("featured")));
        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.searchAlso("nosuch")));
    }

    @Test
    void testAFilterShowsOnlyTheInstancesWithItsValue() {
        var alpha = addArticle("Alpha", "draft", true, 0);
        var beta = addArticle("Beta", "published", true, 1);
        addArticle("Gamma", "published", false, 2);
        var conversation = admin(e -> e
            .valueLabels("status", Map.of("published", "On the site"))
            .filterBy("status", "featured"));

        var all = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(all.contains("<nav class=\"crud-filter\" aria-label=\"Filter by Status\"><span class=\"crud-filter-label\">Status</span><span class=\"crud-filter-options\"><a class=\"crud-filter-option crud-filter-current\" href=\"http://localhost/admin/crudArticle\" aria-current=\"true\">All</a>"), all);
        assertTrue(all.contains("href=\"http://localhost/admin/crudArticle?crudFilter.status=published\">On the site</a>"), all);
        assertTrue(all.contains("href=\"http://localhost/admin/crudArticle?crudFilter.featured=false\">No</a>"), all);

        var published = conversation.doRequest("/admin/crudArticle?crudFilter.status=published").getText();
        assertFalse(published.contains(">Alpha<"), published);
        assertTrue(published.contains(">Beta<") && published.contains(">Gamma<"), published);
        assertTrue(published.contains("(Status: On the site): 2"), published);
        assertTrue(published.contains("href=\"http://localhost/admin/crudArticle?crudFilter.status=published\" aria-current=\"true\">On the site</a>"), published);
        // the sort headers and the search keep the filter
        assertTrue(published.contains("crudFilter.status=published&amp;crudSort=title"), published);
        assertTrue(published.contains("<input type=\"hidden\" name=\"crudFilter.status\" value=\"published\">"), published);
        // the operations come back to the filtered list
        assertTrue(published.contains("/admin/crudArticle/edit/" + beta + "?crudFilter.status=published"), published);

        // and land back on it when they're done
        var deleted = conversation.doRequest("/admin/crudArticle/delete/" + alpha + "?crudFilter.status=published", new MockRequest().method(RequestMethod.POST));
        assertTrue(deleted.getHeader("Location").contains("/admin/crudArticle?crudFilter.status=published"), deleted.getHeader("Location"));
        alpha = addArticle("Alpha", "draft", true, 0);

        var both = conversation.doRequest("/admin/crudArticle?crudFilter.status=published&crudFilter.featured=true").getText();
        assertTrue(both.contains(">Beta<"), both);
        assertFalse(both.contains(">Gamma<"), both);
        assertTrue(both.contains("(Status: On the site, Featured: Yes): 1"), both);

        // a search matches any of its columns and the filter still applies
        // to every one of those matches
        var row = articles_.restore(beta);
        row.setAuthor("Alpha");
        articles_.save(row);
        var searched = conversation.doRequest("/admin/crudArticle?crudSearch=alpha&crudFilter.status=published").getText();
        assertTrue(searched.contains(">Beta<"), searched);
        assertFalse(searched.contains(">Gamma<"), searched);
        assertFalse(searched.contains("crud-row-" + alpha + "\""), searched);

        var none = conversation.doRequest("/admin/crudArticle?crudFilter.status=archived").getText();
        assertTrue(none.contains("Nothing matches these filters."), none);
        assertFalse(none.contains("Nothing here yet."), none);

        // a value that the property can't hold is left out
        var forged = conversation.doRequest("/admin/crudArticle?crudFilter.status=nosuch").getText();
        assertTrue(forged.contains(">Alpha<"), forged);

        // the pages of the list keep the filter
        var paged = admin(e -> e.pageSize(1).filterBy("status")).doRequest("/admin/crudArticle?crudFilter.status=published").getText();
        assertTrue(paged.contains("crudFilter.status=published&crudOffset=1"), paged);

        assertThrows(InvalidPropertyTypeException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.filterBy("title")));
    }

    @Test
    void testAFilterWorksOnAnEnumAndOnANumber() {
        var scheduled = GenericQueryManagerFactory.instance(datasource_, Moody.class);
        var priced = GenericQueryManagerFactory.instance(datasource_, rifetestmodels.CrudPriced.class);
        for (var manager : new GenericQueryManager[]{scheduled, priced}) {
            try {
                manager.remove();
            } catch (Exception e) {
                // nothing to remove
            }
            manager.install();
        }
        try {
            var calm = new Moody();
            calm.setMood(TestCrudEntity.Mood.CALM);
            var calm_id = scheduled.insert(calm);
            var eager = new Moody();
            eager.setMood(TestCrudEntity.Mood.EAGER);
            var eager_id = scheduled.insert(eager);
            for (var tier : new int[]{1000, 2000}) {
                var instance = new rifetestmodels.CrudPriced();
                instance.setName("Tier " + tier);
                instance.setTier(tier);
                priced.insert(instance);
            }
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource_)
                        .entity(Moody.class, e -> e.slug("moody").filterBy("mood"))
                        .entity(rifetestmodels.CrudPriced.class, e -> e.filterBy("tier")));
                }
            });

            var moods = conversation.doRequest("/admin/moody?crudFilter.mood=EAGER").getText();
            assertTrue(moods.contains("crud-row-" + eager_id + "\""), moods);
            assertFalse(moods.contains("crud-row-" + calm_id + "\""), moods);

            var tiers = conversation.doRequest("/admin/crudPriced?crudFilter.tier=2000").getText();
            assertTrue(tiers.contains(">Tier 2000<"), tiers);
            assertFalse(tiers.contains(">Tier 1000<"), tiers);
        } finally {
            scheduled.remove();
            priced.remove();
        }
    }

    // its identifier starts at 0, like a field that isn't given a value
    public static class Moody extends rife.validation.MetaData {
        private int id_;
        private TestCrudEntity.Mood mood_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setMood(TestCrudEntity.Mood mood) { mood_ = mood; }
        public TestCrudEntity.Mood getMood() { return mood_; }
    }

    @Test
    void testPrepareCanTellAnAdditionByItsIdentifier() {
        var manager = GenericQueryManagerFactory.instance(datasource_, Moody.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var existing = new Moody();
            existing.setId(-1);
            existing.setMood(TestCrudEntity.Mood.CALM);
            var existing_id = manager.save(existing);
            var seen = new java.util.ArrayList<Integer>();
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource_)
                        .entity(Moody.class, e -> e.slug("moody").prepare((c, moody) -> {
                            seen.add(moody.getId());
                            moody.setId(existing_id);
                        })));
                }
            });
            conversation.doRequest("/admin/moody/add", new MockRequest()
                .method(RequestMethod.POST)
                .parameter("mood", "EAGER"));
            assertEquals(java.util.List.of(-1), seen);
            // an addition is always a new row, whatever the hook set
            assertEquals(2, manager.count());
            assertEquals(TestCrudEntity.Mood.CALM, manager.restore(existing_id).getMood());
        } finally {
            manager.remove();
        }
    }

    @Test
    void testSecondaryColumnsAreMarkedInTheTableOnly() {
        var id = addArticle("Breath", "draft", false, 0);
        var conversation = admin(e -> e.secondaryColumns("author"));

        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<th scope=\"col\" class=\"crud-col-author crud-type-text crud-secondary\""), browse);
        assertTrue(browse.contains("<td class=\"crud-col-author crud-type-text crud-secondary\""), browse);
        var delete = conversation.doRequest("/admin/crudArticle/delete/" + id).getText();
        assertFalse(delete.contains("crud-secondary"), delete);

        assertThrows(UnlistedColumnException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.secondaryColumns("body")));
    }

    @Test
    void testAnActionCanTitleItsPage() {
        var id = addArticle("Breath <b>", "draft", false, 0);
        var conversation = admin(e -> e
            .action("hide", "Hide it", (c, article) -> null, a -> a.confirm().title((c, article) -> "Hide " + article.getTitle()))
            .action("keep", "Keep", (c, article) -> null, a -> a.confirm().title((c, article) -> null))
            .action("blank", "Blank", (c, article) -> null, a -> a.confirm().title((c, article) -> " ")));

        var hide = conversation.doRequest("/admin/crudArticle/action/hide/" + id).getText();
        assertTrue(hide.contains("<title>Hide Breath &lt;b&gt; &middot; Administration</title>"), hide);
        assertTrue(hide.contains("<h1>Hide Breath &lt;b&gt;</h1>"), hide);
        // without a title of its own, the page keeps the administration's heading
        var keep = conversation.doRequest("/admin/crudArticle/action/keep/" + id).getText();
        assertTrue(keep.contains("<h1>Keep: CrudArticle &quot;Breath &lt;b&gt;&quot;</h1>"), keep);
        var blank = conversation.doRequest("/admin/crudArticle/action/blank/" + id).getText();
        assertTrue(blank.contains("<h1>Blank: CrudArticle &quot;Breath &lt;b&gt;&quot;</h1>"), blank);
    }

    @Test
    void testTheDetailsCanShowMore() {
        var id = addArticle("Breath", "draft", false, 7);
        var conversation = admin(e -> e
            .details("body", "ordinal")
            .action("check", "Check", (c, article) -> null, a -> a.confirm()));

        var action = conversation.doRequest("/admin/crudArticle/action/check/" + id).getText();
        assertTrue(action.contains(">Body</dt>") && action.contains(">Ordinal</dt>"), action);
        var delete = conversation.doRequest("/admin/crudArticle/delete/" + id).getText();
        assertTrue(delete.contains(">Body</dt>") && delete.contains(">Ordinal</dt>"), delete);
        // the form already enters the body
        var edit = conversation.doRequest("/admin/crudArticle/edit/" + id).getText();
        assertTrue(edit.contains(">Ordinal</dt><dd class=\"crud-col-ordinal crud-type-number\">7</dd>"), edit);
        assertFalse(edit.contains(">Body</dt>"), edit);

        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.details("nosuch")));

        // a property that only the details show can be rendered there
        var rendered = admin(e -> e
            .details("ordinal")
            .column("ordinal", (c, article, value) -> CrudCell.html("<b>place " + value + "</b>", value)));
        var details = rendered.doRequest("/admin/crudArticle/delete/" + id).getText();
        assertTrue(details.contains("<b>place 7</b>"), details);
        assertThrows(UnlistedColumnException.class, () -> new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e.column("ordinal", (c, article, value) -> null)));
    }

    @Test
    void testALongDetailOpensInFullOverThePage() {
        var id = addArticle("Breath", "draft", false, 0);
        var article = articles_.restore(id);
        article.setBody("Licence <b>. " + "x".repeat(300));
        articles_.save(article);
        var short_id = addArticle("Short", "draft", false, 1);
        var conversation = admin(e -> e.details("body"));

        var delete = conversation.doRequest("/admin/crudArticle/delete/" + id).getText();
        assertTrue(delete.contains("<dd class=\"crud-col-body crud-type-text crud-long\"><div class=\"crud-long-start\">Licence &lt;b&gt;. x"), delete);
        assertTrue(delete.contains("<button class=\"crud-button\" type=\"button\" popovertarget=\"crud-detail-body\" aria-label=\"Show all of Body\">Show all</button>"), delete);
        assertTrue(delete.contains("<div class=\"crud-long-full\" id=\"crud-detail-body\" popover role=\"dialog\" aria-labelledby=\"crud-detail-body-label\"><h2 id=\"crud-detail-body-label\">Body</h2><div class=\"crud-long-text\" role=\"group\" aria-labelledby=\"crud-detail-body-label\" tabindex=\"0\" autofocus>Licence &lt;b&gt;. x"), delete);
        assertTrue(delete.contains("popovertarget=\"crud-detail-body\" popovertargetaction=\"hide\">Close</button>"), delete);

        var short_delete = conversation.doRequest("/admin/crudArticle/delete/" + short_id).getText();
        assertFalse(short_delete.contains("crud-long-full"), short_delete);

        // a renderer's markup is long by the text it reads as, and markup
        // without text never is
        var with_text = admin(e -> e.details("body").column("body", (c, a, value) -> CrudCell.html("<em>rendered for " + c.pathInfo() + "</em>", value)))
            .doRequest("/admin/crudArticle/delete/" + id).getText();
        assertTrue(with_text.contains("<div class=\"crud-long-text\" role=\"group\" aria-labelledby=\"crud-detail-body-label\" tabindex=\"0\" autofocus><div class=\"crud-cell-html\"><em>rendered for " + id + "</em></div>"), with_text);
        var without_text = admin(e -> e.details("body").column("body", (c, a, value) -> CrudCell.html("<em>rendered</em>")))
            .doRequest("/admin/crudArticle/delete/" + id).getText();
        assertTrue(without_text.contains("<em>rendered</em>"), without_text);
        assertFalse(without_text.contains("crud-long-full"), without_text);

        assertFalse(CrudElement.isLong(null));
        assertFalse(CrudElement.isLong("x".repeat(300)));
        assertTrue(CrudElement.isLong("x".repeat(301)));
        assertFalse(CrudElement.isLong("a\nb\nc\nd\ne"));
        assertTrue(CrudElement.isLong("a\nb\nc\nd\ne\nf"));
    }

    @Test
    void testARowLinkThatCouldRunScriptIsntShown() {
        addArticle("Breath", "draft", false, 0);
        var conversation = admin(e -> e
            .rowLink("Site", (c, article) -> "https://example.com/a?b=1")
            .rowLink("Script", (c, article) -> " JaVa\tscript:alert(1)"));
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("href=\"https://example.com/a?b=1\""), browse);
        assertFalse(browse.contains("alert"), browse);

        assertTrue(CrudBrowse.isSafeLink("/articles/1"));
        assertTrue(CrudBrowse.isSafeLink("articles/1?x=a:b"));
        assertTrue(CrudBrowse.isSafeLink("//example.com/a"));
        assertTrue(CrudBrowse.isSafeLink("HTTP://example.com"));
        assertTrue(CrudBrowse.isSafeLink("mailto:a@example.com"));
        assertTrue(CrudBrowse.isSafeLink("tel:+3212345"));
        assertFalse(CrudBrowse.isSafeLink("javascript:alert(1)"));
        assertFalse(CrudBrowse.isSafeLink("\u0000java\nscript:alert(1)"));
        assertFalse(CrudBrowse.isSafeLink("data:text/html,<script>"));
        assertFalse(CrudBrowse.isSafeLink("vbscript:x"));
    }

    @Test
    void testARowLinkCanOpenInANewTab() {
        addArticle("Breath", "draft", false, 0);
        var conversation = admin(e -> e.rowLinkInNewTab("View", (c, article) -> "/articles/1"));
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<a class=\"crud-button\" href=\"/articles/1\" target=\"_blank\" rel=\"noopener\" aria-label=\"View Breath, opens in a new tab\">View</a>"), browse);
    }

    @Test
    void testTextIsStoredWithTheLineEndingsItHasEverywhereElse() {
        var id = addArticle("Breath", "draft", false, 0);
        conversation_.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Breath")
            .parameter("status", "draft")
            .parameter("body", "one\r\ntwo\rthree"));
        assertEquals("one\ntwo\nthree", articles_.restore(id).getBody());

        conversation_.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Added")
            .parameter("status", "draft")
            .parameter("body", "four\r\nfive"));
        assertEquals("four\nfive", articles_.restore().stream().filter(a -> "Added".equals(a.getTitle())).findFirst().orElseThrow().getBody());
    }

    @Test
    void testAMenuLinkToARouteThatOnlyTakesPostsIsAButton() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var logout = post("/logout", c -> c.print("out"));
                var help = get("/help", c -> c.print("help"));
                group("/admin", new CrudAdmin(datasource_)
                    .link("Help", help)
                    .link("Log out", logout)
                    .entity(CrudArticle.class));
            }
        });
        var overview = conversation.doRequest("/admin/").getText();
        assertTrue(overview.contains("<a href=\"http://localhost/help\">Help</a>"), overview);
        assertTrue(overview.contains("<form method=\"post\" action=\"http://localhost/logout\">"), overview);
        assertTrue(overview.contains("<button type=\"submit\">Log out</button></form>"), overview);

        // and it carries the token of a site that's protected against forged forms
        var protectedOverview = new MockConversation(new Site() {
            public void setup() {
                before(new rife.engine.elements.CsrfProtected());
                var logout = post("/logout", c -> c.print("out"));
                group("/admin", new CrudAdmin(datasource_)
                    .link("Log out", logout)
                    .entity(CrudArticle.class));
            }
        }).doRequest("/admin/").getText();
        assertTrue(java.util.regex.Pattern.compile("<form method=\"post\" action=\"http://localhost/logout\"><input type=\"hidden\" name=\"csrfToken\" value=\"[^\"]+\"").matcher(protectedOverview).find(), protectedOverview);

        // a label that's given another link is that link
        var relinked = new MockConversation(new Site() {
            public void setup() {
                var logout = post("/logout", c -> c.print("out"));
                group("/admin", new CrudAdmin(datasource_)
                    .link("Log out", logout)
                    .link("Log out", "/bye")
                    .entity(CrudArticle.class));
            }
        }).doRequest("/admin/").getText();
        assertTrue(relinked.contains("<a href=\"/bye\">Log out</a>"), relinked);
        assertFalse(relinked.contains("action=\"/bye\""), relinked);
    }

    @Test
    void testTheAddressWithoutItsSlashLeadsToTheOverview() {
        var response = conversation_.doRequest("/admin");
        assertEquals(302, response.getStatus());
        assertTrue(response.getHeader("Location").endsWith("/admin/"), response.getHeader("Location"));
    }

    @Test
    void testTheListOfAnEntityCanBeLinkedTo() {
        var admin = new CrudAdmin(datasource_);
        admin.dashboard(c -> "<a href=\"" + c.urlFor(admin.getBrowseRoute(CrudArticle.class)).param("crudFilter.status", "draft") + "\">Drafts</a>")
            .entity(CrudArticle.class, e -> e.filterBy("status"))
            .entity(CrudSubscriber.class, e -> e.slug("subscribers"));
        assertNull(admin.getBrowseRoute(CrudArticle.class));

        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
        var overview = conversation.doRequest("/admin/").getText();
        assertTrue(overview.contains("<a href=\"http://localhost/admin/crudArticle?crudFilter.status=draft\">Drafts</a>"), overview);
        assertNotNull(admin.getBrowseRoute(CrudSubscriber.class));
        assertSame(admin.getBrowseRoute("subscribers"), admin.getBrowseRoute(CrudSubscriber.class));
        assertThrows(IllegalArgumentException.class, () -> admin.getBrowseRoute(CrudChapter.class));
        assertThrows(IllegalArgumentException.class, () -> admin.getBrowseRoute("nosuch"));

        // a class in two tables is told apart by its slug
        var twice = new CrudAdmin(datasource_)
            .entity(CrudArticle.class)
            .entity(CrudArticle.class, e -> e.slug("archived").table("archived_articles"));
        assertThrows(IllegalArgumentException.class, () -> twice.getBrowseRoute(CrudArticle.class));
        assertNull(twice.getBrowseRoute("archived"));
        assertThrows(IllegalArgumentException.class, () -> twice.getEditRoute(CrudArticle.class));
        assertNull(twice.getEditRoute("archived"));
    }

    @Test
    void testARefusedEditStillLeadsWhereTheStoredInstanceDoes() {
        var id = addArticle("Public", "published", false, 0);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .rowLink("View", (c, article) -> "published".equals(article.getStatus()) ? "/articles/" + article.getTitle().toLowerCase() : null)
                    .rowPage("review", "Review", (c, article) -> "draft".equals(article.getStatus()), (c, page) -> page.content("<p>Reviewing</p>"))));
            }
        });
        var refused = conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest().method(RequestMethod.POST)
            .parameter("title", "")
            .parameter("status", "draft"));
        assertEquals(200, refused.getStatus());
        var page = refused.getText();
        assertTrue(page.contains("<form class=\"crud-form\""), page);
        assertTrue(page.contains("<div class=\"crud-formpages\"><a class=\"crud-button\" href=\"/articles/public\" aria-label=\"View Public\">View</a></div>"), page);
        assertFalse(page.contains("Review<span"), page);
    }

    @Test
    void testTheEditPageOfAnInstanceCanBeLinkedTo() {
        var id = addArticle("Linked", "draft", false, 0);
        var admin = new CrudAdmin(datasource_)
            .entity(CrudArticle.class)
            .entity(CrudSubscriber.class, e -> e.slug("subscribers"));
        assertNull(admin.getEditRoute(CrudArticle.class));
        admin.dashboard(c -> "<a href=\"" + c.urlFor(admin.getEditRoute(CrudArticle.class)).pathInfo(String.valueOf(id)) + "\">Linked</a>");
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
        var overview = conversation.doRequest("/admin/").getText();
        assertTrue(overview.contains("<a href=\"http://localhost/admin/crudArticle/edit/" + id + "\">Linked</a>"), overview);
        assertTrue(conversation.doRequest("/admin/crudArticle/edit/" + id).getText().contains("<form class=\"crud-form\""));
        assertSame(admin.getEditRoute("subscribers"), admin.getEditRoute(CrudSubscriber.class));
        assertNotSame(admin.getBrowseRoute("subscribers"), admin.getEditRoute("subscribers"));
        assertThrows(IllegalArgumentException.class, () -> admin.getEditRoute(CrudChapter.class));
        assertThrows(IllegalArgumentException.class, () -> admin.getEditRoute("nosuch"));
    }

    @Test
    void testTheOverviewShowsYourOwnContentAndSummaries() {
        addArticle("Draft", "draft", false, 0);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_)
                    .dashboard(c -> "<p class=\"waiting\">2 wait for a review.</p>")
                    .dashboard(c -> null)
                    .dashboardAfter(c -> "<p class=\"newest\">Newest first</p>")
                    .dashboardAfter(c -> null)
                    .entity(CrudArticle.class, e -> e.summary(c -> "1 <draft>"))
                    .entity(CrudSubscriber.class));
            }
        });
        var overview = conversation.doRequest("/admin/").getText();
        assertTrue(overview.contains("<h1>Overview</h1>\n<p class=\"waiting\">2 wait for a review.</p>"), overview);
        assertTrue(overview.contains("<span class=\"crud-card-count\">1</span><span class=\"crud-card-summary\">1 &lt;draft&gt;</span></a>"), overview);
        assertEquals(1, overview.split("crud-card-summary", -1).length - 1, overview);
        assertTrue(overview.indexOf("<p class=\"newest\">Newest first</p>") > overview.indexOf("</ul>", overview.indexOf("crud-cards")), overview);
        assertEquals(1, overview.split("Newest first", -1).length - 1, overview);
    }

    @Test
    void testMarkupWithTextNamesItsRow() {
        addArticle("Breath", "draft", false, 0);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, e -> e
                    .column("title", (c, article, value) -> CrudCell.html("<a href=\"/articles/1\">" + value + "</a>", value))));
            }
        });
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<a href=\"/articles/1\">Breath</a>"), browse);
        assertTrue(browse.contains(" aria-label=\"Edit Breath\">Edit</a>"), browse);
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
            assertTrue(browse.contains(" aria-label=\"Edit Named\">Edit</a>"), browse);
            assertFalse(browse.contains("aria-label=\"Edit " + id + "\""), browse);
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

    @Test
    void testTheMenuGroupsEntitiesAndPages() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_)
                    .entity(CrudArticle.class, e -> e.slug("articles"))
                    .entity(CrudSubscriber.class, e -> e.slug("subscribers"))
                    .entity(CrudChapter.class, e -> e.slug("chapters").role("editor"))
                    .page("stats", "Statistics", (c, page) -> page.content("<p>Stats</p>"))
                    .menuGroup("People", "chapters")
                    .menuGroup("Writing", "stats", "articles"));
            }
        });
        var browse = conversation.doRequest("/admin/articles").getText();
        // the entries outside a group come first, then each group in its own
        // order, and a group with nothing the user can see is left out
        assertTrue(browse.contains("<ul><li><a href=\"http://localhost/admin/\">Overview</a></li>" +
            "<li><a href=\"http://localhost/admin/subscribers\">CrudSubscribers</a></li>" +
            "<li class=\"crud-menu-group\"><span class=\"crud-menu-group-label\" id=\"crud-menu-group-2\">Writing</span><ul aria-labelledby=\"crud-menu-group-2\">" +
            "<li><a href=\"http://localhost/admin/stats\">Statistics</a></li>" +
            "<li><a class=\"crud-current\" aria-current=\"page\" href=\"http://localhost/admin/articles\">CrudArticles</a></li></ul></li></ul></nav>"), browse);
        assertFalse(browse.contains("People"), browse);
        assertFalse(browse.contains("crud-links"), browse);
    }

    @Test
    void testTheMenuKeepsItsIdApartFromAFieldNamedMenu() {
        var page = new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudDish.class, e -> e.slug("dishes")));
            }
        }).doRequest("/admin/dishes/add").getText();
        assertTrue(page.contains("<label for=\"crud-menu\">"), page);
        var ids = java.util.regex.Pattern.compile(" id=\"([^\"]+)\"").matcher(page).results().map(m -> m.group(1)).toList();
        assertEquals(ids.size(), new java.util.HashSet<>(ids).size(), ids.toString());
    }

    @Test
    void testAMenuGroupNamesWhatTheAdministrationHas() {
        assertThrows(rife.crud.exceptions.DuplicateMenuEntryException.class, () -> new CrudAdmin(datasource_)
            .menuGroup("Writing", "articles").menuGroup("Writing", "stats"));
        assertThrows(rife.crud.exceptions.DuplicateMenuEntryException.class, () -> new CrudAdmin(datasource_)
            .menuGroup("Writing", "articles").menuGroup("Reading", "articles"));
        assertThrows(rife.crud.exceptions.DuplicateMenuEntryException.class, () -> new CrudAdmin(datasource_)
            .menuGroup("Writing", "articles", "articles"));

        var unknown = new CrudAdmin(datasource_)
            .entity(CrudArticle.class, e -> e.slug("articles"))
            .menuGroup("Writing", "articles", "drafts");
        var thrown = assertThrows(rife.crud.exceptions.UnknownMenuEntryException.class, unknown::setup);
        assertEquals("drafts", thrown.getEntry());
    }
}
