/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.crud.exceptions.ConfigurationRegisteredException;
import rife.crud.exceptions.HookDivertedRequestException;
import rife.crud.exceptions.HookFailedException;
import rife.crud.exceptions.PlacementChangedException;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudArticle;
import rifetestmodels.CrudSubscriber;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the hooks that an administration runs around its own
 * operations.
 */
public class TestCrudHooks {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudArticle> articles_;
    private GenericQueryManager<CrudSubscriber> subscribers_;

    @BeforeEach
    void setup() {
        articles_ = GenericQueryManagerFactory.instance(datasource_, CrudArticle.class);
        subscribers_ = GenericQueryManagerFactory.instance(datasource_, CrudSubscriber.class);
        var admin = new CrudAdmin(datasource_)
            .entity(CrudArticle.class)
            .entity(CrudSubscriber.class);
        try {
            admin.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        admin.install();
    }

    @AfterEach
    void tearDown() {
        try {
            new CrudAdmin(datasource_)
                .entity(CrudArticle.class)
                .entity(CrudSubscriber.class)
                .remove();
        } catch (Exception e) {
            // already gone
        }
    }

    private MockConversation articles(CrudEntityBuilder<CrudArticle> options) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class, options));
            }
        });
    }

    private MockConversation subscribers(CrudEntityBuilder<CrudSubscriber> options) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudSubscriber.class, options));
            }
        });
    }

    private int article(String title, int ordinal) {
        var instance = new CrudArticle();
        instance.setTitle(title);
        instance.setOrdinal(ordinal);
        return articles_.insert(instance);
    }

    @Test
    void testABeforeAddHookRefusesWithItsMessage() {
        var context_received = new boolean[]{false};
        var conversation = articles(e -> e.beforeAdd((c, article) -> {
            context_received[0] = c != null;
            return "No articles today.";
        }));

        var response = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Refused"));

        assertTrue(response.getText().contains("No articles today."));
        assertTrue(context_received[0]);
        assertEquals(0, articles_.count());
    }

    @Test
    void testPrepareWorksOutValuesThatAreValidatedAndStoredWithTheRest() {
        var seen_by_before = new ArrayList<String>();
        var conversation = articles(e -> e
            .prepare((c, article) -> article.setBody("About " + article.getTitle().trim()))
            .beforeAdd((c, article) -> {
                seen_by_before.add(article.getBody());
                return null;
            }));

        conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", " Tides "));
        var added = articles_.restore().get(0);
        assertEquals("About Tides", added.getBody());
        assertEquals(List.of("About Tides"), seen_by_before);

        conversation.doRequest("/admin/crudArticle/edit/" + added.getId(), new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Currents")
            .parameter("status", "draft"));
        assertEquals("About Currents", articles_.restore(added.getId()).getBody());
    }

    @Test
    void testARefusedFormShowsWhatWasEnteredRatherThanWhatPrepareSet() {
        var conversation = articles(e -> e.prepare((c, article) -> article.setFeatured(true)));
        var id = article("Stored", 0);

        // an unticked checkbox sends nothing, so the form falls back to the
        // instance, which mustn't hold what was never stored
        var add = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "New")
            .parameter("status", "unknown")).getText();
        assertTrue(add.contains("crud-errors"), add);
        assertFalse(add.contains("name=\"featured\" value=\"true\" checked"), add);

        var edit = conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Changed")
            .parameter("status", "unknown")).getText();
        assertTrue(edit.contains("crud-errors"), edit);
        assertFalse(edit.contains("name=\"featured\" value=\"true\" checked"), edit);
        assertFalse(articles_.restore(id).isFeatured());
    }

    @Test
    void testWhatPrepareSetsIsValidated() {
        var conversation = articles(e -> e.prepare((c, article) -> article.setTitle(article.getTitle().repeat(20))));
        var id = article("Short", 0);

        var refused = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Long")).getText();
        assertTrue(refused.contains("crud-errors"), refused);
        assertEquals(1, articles_.count());

        conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Longer")
            .parameter("status", "draft"));
        assertEquals("Short", articles_.restore(id).getTitle());
    }

    @Test
    void testCommitHooksRunOnceTheOperationIsCommitted() {
        var ran = new ArrayList<String>();
        var conversation = articles(e -> e
            .afterAddCommit((c, article) -> ran.add("added " + article.getTitle() + " " + committedCount(articles_)))
            .afterUpdateCommit((c, article) -> ran.add("updated " + committed(() -> articles_.restore(article.getId()).getTitle())))
            .afterDeleteCommit((c, article) -> ran.add("deleted " + article.getTitle() + " " + committedCount(articles_)))
            .beforeDelete((c, article) -> "Locked".equals(article.getTitle()) ? "It's locked." : null));

        conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Fresh"));
        var id = articles_.restore().get(0).getId();
        conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Locked")
            .parameter("status", "draft"));
        conversation.doRequest("/admin/crudArticle/delete/" + id, new MockRequest().method(RequestMethod.POST));
        conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Gone")
            .parameter("status", "draft"));
        conversation.doRequest("/admin/crudArticle/delete/" + id, new MockRequest().method(RequestMethod.POST));

        // a refused deletion has nothing to follow up on
        assertEquals(List.of("added Fresh 1", "updated Locked", "updated Gone", "deleted Gone 0"), ran);
    }

    // read on another thread, through its own connection, which only sees
    // what was committed
    private <V> V committed(java.util.function.Supplier<V> read) {
        var value = new java.util.concurrent.CompletableFuture<V>();
        var reader = new Thread(() -> value.complete(read.get()));
        reader.start();
        try {
            return value.get(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private int committedCount(GenericQueryManager<?> manager) {
        return committed(manager::count);
    }

    @Test
    void testCommitHooksOfAnUnorderedEntitySeeTheCommittedOperation() {
        var ran = new ArrayList<String>();
        var conversation = subscribers(e -> e
            .afterAddCommit((c, subscriber) -> ran.add("added " + committedCount(subscribers_)))
            .afterUpdateCommit((c, subscriber) -> ran.add("updated " + committed(() -> subscribers_.restore(subscriber.getId()).getName())))
            .afterDeleteCommit((c, subscriber) -> ran.add("deleted " + committedCount(subscribers_))));

        conversation.doRequest("/admin/crudSubscriber/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "ada@example.com"));
        var id = subscribers_.restore().get(0).getId();
        conversation.doRequest("/admin/crudSubscriber/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "ada@example.com")
            .parameter("name", "Ada"));
        conversation.doRequest("/admin/crudSubscriber/delete/" + id, new MockRequest().method(RequestMethod.POST));

        assertEquals(List.of("added 1", "updated Ada", "deleted 0"), ran);
    }

    @Test
    void testADeletionHandsItsCommitHooksTheRowThatWasDeleted() {
        var id = article("Read early", 0);
        var titles = new ArrayList<String>();
        // what the held row says can differ from what the request read
        // before it was held, like after an update that finished meanwhile
        var conversation = articles(e -> e
            .beforeDelete((c, article) -> {
                article.setTitle("Held");
                return null;
            })
            .afterDeleteCommit((c, article) -> titles.add(article.getTitle())));

        var response = conversation.doRequest("/admin/crudArticle/delete/" + id, new MockRequest().method(RequestMethod.POST));
        assertEquals(List.of("Held"), titles);
        var browse = conversation.doRequest(response.getHeader("Location")).getText();
        assertTrue(browse.contains("CrudArticle &quot;Held&quot; has been deleted."), browse);
    }

    @Test
    void testAFailingCommitHookDoesntStopTheOnesAfterIt() {
        var id = article("Doomed", 0);
        var ran = new ArrayList<String>();
        var conversation = articles(e -> e
            .afterDeleteCommit((c, article) -> {
                throw new RuntimeException("the file is locked");
            })
            .afterDeleteCommit((c, article) -> ran.add("second")));

        conversation.doRequest("/admin/crudArticle/delete/" + id, new MockRequest().method(RequestMethod.POST));
        assertEquals(List.of("second"), ran);
    }

    @Test
    void testACommitHookThatFailsLeavesTheOperationInPlace() {
        var id = article("Doomed", 0);
        var conversation = articles(e -> e.afterDeleteCommit((c, article) -> {
            throw new RuntimeException("the file is locked");
        }));

        var response = conversation.doRequest("/admin/crudArticle/delete/" + id, new MockRequest().method(RequestMethod.POST));
        assertEquals(0, articles_.count());
        var browse = conversation.doRequest(response.getHeader("Location")).getText();
        assertTrue(browse.contains("crud-flash-warn\" role=\"alert\">CrudArticle &quot;Doomed&quot; has been deleted, but the work that follows it failed.</p>"), browse);
    }

    @Test
    void testTheFirstRefusalWins() {
        List<String> ran = new ArrayList<>();
        var conversation = articles(e -> e
            .beforeAdd((c, article) -> {
                ran.add("first");
                return null;
            })
            .beforeAdd((c, article) -> {
                ran.add("second");
                return "The second hook says no.";
            })
            .beforeAdd((c, article) -> {
                ran.add("third");
                return "The third hook says no.";
            }));

        var response = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Refused"));

        assertTrue(response.getText().contains("The second hook says no."));
        assertEquals(List.of("first", "second"), ran);
        assertEquals(0, articles_.count());
    }

    @Test
    void testAnAfterAddHookThrowingTakesTheAdditionBack() {
        var conversation = articles(e -> e.afterAdd((c, article) -> {
            throw new RuntimeException("the audit trail is down");
        }));

        try {
            conversation.doRequest("/admin/crudArticle/add", new MockRequest()
                .method(RequestMethod.POST)
                .parameter("title", "Kept out"));
        } catch (Throwable e) {
            // the operation is reported as failed
        }

        assertEquals(0, articles_.count());
    }

    @Test
    void testAnAfterAddHookThrowingTakesAnUnorderedAdditionBack() {
        var conversation = subscribers(e -> e.afterAdd((c, subscriber) -> {
            throw new RuntimeException("the audit trail is down");
        }));

        try {
            conversation.doRequest("/admin/crudSubscriber/add", new MockRequest()
                .method(RequestMethod.POST)
                .parameter("email", "kept.out@example.com"));
        } catch (Throwable e) {
            // the operation is reported as failed
        }

        assertEquals(0, subscribers_.count());
    }

    @Test
    void testABeforeUpdateHookRefusesAndNothingChanges() {
        var id = article("First", 0);
        var conversation = articles(e -> e.beforeUpdate((c, article) -> "Not while it's published."));

        var response = conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Changed"));

        assertTrue(response.getText().contains("Not while it's published."));
        assertEquals("First", articles_.restore(id).getTitle());
    }

    @Test
    void testAnAfterUpdateHookThrowingTakesTheUpdateBack() {
        var id = article("First", 0);
        var conversation = articles(e -> e.afterUpdate((c, article) -> {
            throw new RuntimeException("the audit trail is down");
        }));

        try {
            conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
                .method(RequestMethod.POST)
                .parameter("title", "Changed"));
        } catch (Throwable e) {
            // the operation is reported as failed
        }

        assertEquals("First", articles_.restore(id).getTitle());
    }

    @Test
    void testABeforeDeleteHookRefusalIsShownOnTheBrowsePage() {
        var id = article("Kept", 0);
        var conversation = articles(e -> e.beforeDelete((c, article) -> "This one stays."));

        conversation.doRequest("/admin/crudArticle/delete/" + id,
            new MockRequest().method(RequestMethod.POST));
        var browse = conversation.doRequest("/admin/crudArticle");

        assertTrue(browse.getText().contains("This one stays."));
        assertNotNull(articles_.restore(id));
    }

    @Test
    void testAnAfterDeleteHookThrowingTakesTheDeletionBack() {
        var id = article("Kept", 0);
        var conversation = articles(e -> e.afterDelete((c, article) -> {
            throw new RuntimeException("the audit trail is down");
        }));

        try {
            conversation.doRequest("/admin/crudArticle/delete/" + id,
                new MockRequest().method(RequestMethod.POST));
        } catch (Throwable e) {
            // the operation is reported as failed
        }

        assertNotNull(articles_.restore(id));
    }

    @Test
    void testAnAfterDeleteHookReceivesTheInstanceThatWasDeleted() {
        var id = article("Doomed", 0);
        var deleted_title = new String[1];
        var context_received = new boolean[]{false};
        var conversation = articles(e -> e.afterDelete((c, article) -> {
            deleted_title[0] = article.getTitle();
            context_received[0] = c != null;
        }));

        conversation.doRequest("/admin/crudArticle/delete/" + id,
            new MockRequest().method(RequestMethod.POST));

        assertNull(articles_.restore(id));
        assertEquals("Doomed", deleted_title[0]);
        assertTrue(context_received[0]);
    }

    @Test
    void testAHookThatFailsIsntBlamedOnTheSubmittedValues() {
        // the hook breaks a constraint of its own, which is the same class
        // of failure that the database reports for a submission it refuses
        var conversation = articles(e -> e.afterAdd((c, article) -> {
            var duplicate = new CrudArticle();
            duplicate.setTitle(null);
            articles_.insert(duplicate);
        }));

        var response = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Kept out")).getText();

        // the failure is reported as the hook's, not as the addition having
        // been refused, which would have shown the form again
        assertTrue(response.contains(HookFailedException.class.getSimpleName()), response);
        assertTrue(response.contains("'afterAdd' hook"), response);
        assertEquals(0, articles_.count());
    }

    @Test
    void testABeforeHookThatFailsIsntBlamedOnTheSubmittedValues() {
        var conversation = articles(e -> e.beforeAdd((c, article) -> {
            var duplicate = new CrudArticle();
            duplicate.setTitle(null);
            articles_.insert(duplicate);
            return null;
        }));

        var response = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Kept out")).getText();

        assertTrue(response.contains(HookFailedException.class.getSimpleName()), response);
        assertTrue(response.contains("'beforeAdd' hook"), response);
        assertEquals(0, articles_.count());
    }

    @Test
    void testAnAfterHookThatMovesTheInstanceOutOfItsListIsNoticed() {
        article("First", 0);
        // the hook stores the instance again with an ordinal that the list
        // being held never locked
        var conversation = articles(e -> e.afterAdd((c, article) -> {
            article.setOrdinal(500);
            articles_.update(article);
        }));

        var response = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Moved by the hook")).getText();

        assertTrue(response.contains(PlacementChangedException.class.getSimpleName()), response);
        // only the row that was already there is left
        assertEquals(1, articles_.count());
    }

    @Test
    void testAnAfterUpdateHookThatMovesTheInstanceOutOfItsListIsNoticed() {
        var id = article("First", 0);
        var conversation = articles(e -> e.afterUpdate((c, article) -> {
            article.setOrdinal(500);
            articles_.update(article);
        }));

        var response = conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Changed")).getText();

        assertTrue(response.contains(PlacementChangedException.class.getSimpleName()), response);
        var stored = articles_.restore(id);
        assertEquals("First", stored.getTitle());
        assertEquals(0, stored.getOrdinal());
    }

    @Test
    void testABeforeMoveHookRefusalIsShownAndNothingMoves() {
        var first = article("First", 0);
        var second = article("Second", 1);
        var conversation = articles(e -> e.beforeMove((c, id, upwards) -> "This one is pinned."));

        conversation.doRequest("/admin/crudArticle/move/" + second + "/up",
            new MockRequest().method(RequestMethod.POST));
        var browse = conversation.doRequest("/admin/crudArticle");

        assertTrue(browse.getText().contains("This one is pinned."));
        assertEquals(0, articles_.restore(first).getOrdinal());
        assertEquals(1, articles_.restore(second).getOrdinal());
    }

    @Test
    void testAnAfterMoveHookReceivesTheMoveThatWasPerformed() {
        var first = article("First", 0);
        var second = article("Second", 1);
        var moved = new int[]{-1};
        var direction = new boolean[]{false};
        var context_received = new boolean[]{false};
        var conversation = articles(e -> e.afterMove((c, id, upwards) -> {
            moved[0] = id;
            direction[0] = upwards;
            context_received[0] = c != null;
        }));

        conversation.doRequest("/admin/crudArticle/move/" + second + "/up",
            new MockRequest().method(RequestMethod.POST));

        assertEquals(second, moved[0]);
        assertTrue(direction[0]);
        assertTrue(context_received[0]);
        assertEquals(1, articles_.restore(first).getOrdinal());
        assertEquals(0, articles_.restore(second).getOrdinal());
    }

    @Test
    void testAnAfterMoveHookThrowingTakesTheMoveBack() {
        var first = article("First", 0);
        var second = article("Second", 1);
        var conversation = articles(e -> e.afterMove((c, id, upwards) -> {
            throw new RuntimeException("the audit trail is down");
        }));

        try {
            conversation.doRequest("/admin/crudArticle/move/" + second + "/up",
                new MockRequest().method(RequestMethod.POST));
        } catch (Throwable e) {
            // the operation is reported as failed
        }

        assertEquals(0, articles_.restore(first).getOrdinal());
        assertEquals(1, articles_.restore(second).getOrdinal());
    }

    @Test
    void testAnAfterMoveHookThatMovesTheInstanceElsewhereIsNoticed() {
        var first = article("First", 0);
        var second = article("Second", 1);
        var conversation = articles(e -> e.afterMove((c, id, upwards) -> {
            var instance = articles_.restore(id);
            instance.setOrdinal(500);
            articles_.update(instance);
        }));

        var response = conversation.doRequest("/admin/crudArticle/move/" + second + "/up",
            new MockRequest().method(RequestMethod.POST)).getText();

        assertTrue(response.contains(PlacementChangedException.class.getSimpleName()), response);
        // the move was taken back along with what the hook did
        assertEquals(0, articles_.restore(first).getOrdinal());
        assertEquals(1, articles_.restore(second).getOrdinal());
    }

    @Test
    void testAHookCanRedirectTheRequest() {
        var id = article("First", 0);
        var conversation = articles(e -> e.beforeUpdate((c, article) -> {
            // a control flow exception isn't a hook that failed, it's the
            // hook deciding where the request goes
            c.redirect("/elsewhere");
            return null;
        }));

        var response = conversation.doRequest("/admin/crudArticle/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Changed"));

        assertTrue(response.getHeader("Location").endsWith("/elsewhere"),
            String.valueOf(response.getHeader("Location")));
        assertEquals("First", articles_.restore(id).getTitle());
    }

    @Test
    void testAnAfterHookCantDivertTheRequest() {
        // the operation is inside its transaction when an after hook runs,
        // so a redirect from one would report an addition that the rollback
        // of that redirect took back
        var conversation = articles(e -> e.afterAdd((c, article) -> c.redirect("/elsewhere")));

        var response = conversation.doRequest("/admin/crudArticle/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Kept out"));

        assertNull(response.getHeader("Location"));
        assertTrue(response.getText().contains(HookDivertedRequestException.class.getSimpleName()),
            response.getText());
        assertEquals(0, articles_.count());
    }

    @Test
    void testAnAfterMoveHookCantDivertTheRequest() {
        var first = article("First", 0);
        var second = article("Second", 1);
        var conversation = articles(e -> e.afterMove((c, id, upwards) -> c.redirect("/elsewhere")));

        var response = conversation.doRequest("/admin/crudArticle/move/" + second + "/up",
            new MockRequest().method(RequestMethod.POST));

        assertTrue(response.getText().contains(HookDivertedRequestException.class.getSimpleName()),
            response.getText());
        assertEquals(0, articles_.restore(first).getOrdinal());
        assertEquals(1, articles_.restore(second).getOrdinal());
    }

    @Test
    void testABeforeMoveHookDoesntRunForAnInstanceThatIsGone() {
        var id = article("Gone", 0);
        articles_.delete(id);
        var ran = new int[]{0};
        var conversation = articles(e -> e.beforeMove((c, moved, upwards) -> {
            ran[0]++;
            return "This one is pinned.";
        }));

        // the request is stale, so there's nothing to refuse and nothing to
        // hand a hook that expects to find the row
        conversation.doRequest("/admin/crudArticle/move/" + id + "/up",
            new MockRequest().method(RequestMethod.POST));
        var browse = conversation.doRequest("/admin/crudArticle");

        assertEquals(0, ran[0]);
        assertTrue(browse.getText().contains("no longer exists"), browse.getText());
    }

    @Test
    void testAnAfterMoveHookDoesntRunForAnInstanceThatCantMove() {
        var first = article("First", 0);
        article("Second", 1);
        var fired = new int[]{0};
        var conversation = articles(e -> e.afterMove((c, id, upwards) -> fired[0]++));

        // the first row is already at the start of its list
        conversation.doRequest("/admin/crudArticle/move/" + first + "/up",
            new MockRequest().method(RequestMethod.POST));

        assertEquals(0, fired[0]);
    }

    @Test
    void testHooksCantBeRegisteredAnymoreAfterwards() {
        var captured = new ArrayList<CrudEntityOptions<CrudArticle>>();
        articles(e -> {
            captured.add(e);
            e.beforeAdd((c, article) -> null);
        });

        assertThrows(ConfigurationRegisteredException.class,
            () -> captured.get(0).beforeAdd((c, article) -> null));
        assertThrows(ConfigurationRegisteredException.class,
            () -> captured.get(0).afterDelete((c, article) -> {
            }));
    }
}
