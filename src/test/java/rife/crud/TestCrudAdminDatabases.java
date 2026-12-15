/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.WatchedDataSource;
import rife.database.exceptions.ConnectionWaitTimeoutException;
import rife.database.exceptions.DatabaseException;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rifetestmodels.CrudArticle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the parts of the administration that depend on the behavior of
 * the database itself, against each of the embedded databases.
 */
public class TestCrudAdminDatabases {
    /**
     * Waits for the threads with a bound, so that a deadlock fails the test
     * instead of stalling the suite, while a loaded machine still gets the
     * room it needs to finish work that takes milliseconds.
     */
    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testTwoSavesAtTheSameMomentFollowEachOther(Datasource datasource)
    throws Exception {
        var manager = GenericQueryManagerFactory.instance(datasource, rifetestmodels.CrudSubscriber.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var subscriber = new rifetestmodels.CrudSubscriber();
            subscriber.setEmail("same@example.com");
            var id = manager.save(subscriber);

            // the first save waits inside its transaction until the second
            // one has caught up with it, or for long enough that a second
            // one which waits for the first is clearly waiting
            var first = new java.util.concurrent.atomic.AtomicBoolean();
            var caughtUp = new java.util.concurrent.CountDownLatch(1);
            var site = new rife.engine.Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource).entity(rifetestmodels.CrudSubscriber.class, e -> e
                        .slug("subscribers")
                        .beforeUpdate((c, s) -> {
                            if (first.compareAndSet(false, true)) {
                                try {
                                    caughtUp.await(300, java.util.concurrent.TimeUnit.MILLISECONDS);
                                } catch (InterruptedException ex) {
                                    Thread.currentThread().interrupt();
                                }
                            } else {
                                caughtUp.countDown();
                            }
                            return null;
                        })));
                }
            };
            var form = new rife.test.MockConversation(site).doRequest("/admin/subscribers/edit/" + id).getText();
            var baseline = java.util.regex.Pattern.compile("name=\"crudBaseline\" value=\"([0-9a-f]+)\"").matcher(form);
            assertTrue(baseline.find(), form);

            var statuses = Collections.synchronizedList(new ArrayList<Integer>());
            var errors = Collections.synchronizedList(new ArrayList<Throwable>());
            var running = new ArrayList<Thread>();
            for (var name : new String[]{"First", "Second"}) {
                var thread = new Thread(() -> {
                    try {
                        statuses.add(new rife.test.MockConversation(site).doRequest("/admin/subscribers/edit/" + id, new rife.test.MockRequest()
                            .method(rife.engine.RequestMethod.POST)
                            .parameter("crudBaseline", baseline.group(1))
                            .parameter("email", "same@example.com")
                            .parameter("name", name)).getStatus());
                    } catch (Throwable e) {
                        errors.add(e);
                    }
                });
                running.add(thread);
                thread.start();
                // the first one has to be inside its transaction before the
                // second one starts
                while (thread == running.get(0) && !first.get() && thread.isAlive()) {
                    Thread.onSpinWait();
                }
            }
            joinAll(running);

            assertTrue(errors.isEmpty(), () -> describe(errors));
            // one is saved, the other comes back to show what the first saved
            assertEquals(List.of(200, 302), statuses.stream().sorted().toList());
        } finally {
            manager.remove();
        }
    }

    // the operation is held inside its transaction while somebody else saves
    // the row, and reports what that save returned
    private int saveWhileHeld(Datasource datasource, rife.database.querymanagers.generic.GenericQueryManager<rifetestmodels.CrudSubscriber> manager, int id,
                              java.util.function.Function<java.util.function.Supplier<Object>, rife.engine.Site> site, String path)
    throws Exception {
        var inside = new java.util.concurrent.CountDownLatch(1);
        var saved = new java.util.concurrent.CountDownLatch(1);
        var hold = (java.util.function.Supplier<Object>) () -> {
            inside.countDown();
            try {
                // long enough that a save which waits for the lock is clearly
                // waiting, and short when it doesn't wait
                saved.await(300, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        };
        var conversation = new rife.test.MockConversation(site.apply(hold));
        var errors = Collections.synchronizedList(new ArrayList<Throwable>());
        var operation = new Thread(() -> {
            try {
                conversation.doRequest(path + id, new rife.test.MockRequest().method(rife.engine.RequestMethod.POST));
            } catch (Throwable e) {
                errors.add(e);
            }
        });
        operation.start();
        assertTrue(inside.await(10, java.util.concurrent.TimeUnit.SECONDS));
        var result = new int[1];
        var other = new Thread(() -> {
            try {
                var renamed = manager.restore(id);
                if (renamed == null) {
                    result[0] = -1;
                } else {
                    renamed.setName("Other");
                    result[0] = manager.update(renamed);
                }
                saved.countDown();
            } catch (Throwable e) {
                errors.add(e);
            }
        });
        other.start();
        joinAll(List.of(operation, other));
        assertTrue(errors.isEmpty(), () -> describe(errors));
        return result[0];
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testADeletionHoldsTheRowItDecidedOn(Datasource datasource)
    throws Exception {
        var manager = GenericQueryManagerFactory.instance(datasource, rifetestmodels.CrudSubscriber.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var subscriber = new rifetestmodels.CrudSubscriber();
            subscriber.setEmail("held@example.com");
            subscriber.setName("Held");
            var id = manager.save(subscriber);
            var updated = saveWhileHeld(datasource, manager, id, hold -> new rife.engine.Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource).entity(rifetestmodels.CrudSubscriber.class, e -> e
                        .slug("subscribers")
                        .beforeDelete((c, s) -> (String) hold.get())));
                }
            }, "/admin/subscribers/delete/");
            // the save waited for the deletion, and found nothing left to save
            assertEquals(-1, updated);
            assertNull(manager.restore(id));
        } finally {
            manager.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAnActionHoldsTheRowItDecidedOn(Datasource datasource)
    throws Exception {
        var manager = GenericQueryManagerFactory.instance(datasource, rifetestmodels.CrudSubscriber.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var subscriber = new rifetestmodels.CrudSubscriber();
            subscriber.setEmail("held@example.com");
            subscriber.setName("Held");
            var id = manager.save(subscriber);
            saveWhileHeld(datasource, manager, id, hold -> new rife.engine.Site() {
                public void setup() {
                    group("/admin", new CrudAdmin(datasource).entity(rifetestmodels.CrudSubscriber.class, e -> e
                        .slug("subscribers")
                        .action("act", "Act", (c, s) -> {
                            hold.get();
                            s.setName("Acted");
                            GenericQueryManagerFactory.instance(datasource, rifetestmodels.CrudSubscriber.class).save(s);
                            return null;
                        })));
                }
            }, "/admin/subscribers/action/act/");
            // the save waited for the action, so it isn't overwritten by what
            // the action read before it
            assertEquals("Other", manager.restore(id).getName());
        } finally {
            manager.remove();
        }
    }

    private void joinAll(List<Thread> running)
    throws InterruptedException {
        for (var thread : running) {
            thread.join(30_000);
        }
        for (var thread : running) {
            assertFalse(thread.isAlive(), "an operation was still waiting after 30 seconds, which means it was deadlocked");
        }
    }

    private CrudArticle article(String title) {
        var article = new CrudArticle();
        article.setTitle(title);
        article.setAuthor("Geert");
        article.setStatus("draft");
        return article;
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testTheTablesAreReadOnAConnectionThatIsntLentMeanwhile(Datasource datasource) {
        var watched = new WatchedDataSource(datasource, "getTables");
        var single = watched.datasource(datasource.getDriver());
        var admin = new CrudAdmin(single).entity(CrudArticle.class);
        watched.arm();
        admin.install();
        try {
            assertTrue(watched.isChecked());
            assertInstanceOf(ConnectionWaitTimeoutException.class, watched.getOtherQuery());
        } finally {
            admin.remove();
            single.cleanup();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testInstallGuardsTheOrdinalsWithAConstraint(Datasource datasource) {
        var admin = new CrudAdmin(datasource).entity(CrudArticle.class);
        admin.install();
        try {
            // installing again is skipped through the table metadata
            admin.install();

            var manager = GenericQueryManagerFactory.instance(datasource, CrudArticle.class);
            var first = article("First");
            first.setOrdinal(0);
            manager.save(first);

            // two rows with the same ordinal can't be stored, whichever way
            // they got it
            var duplicate = article("Second");
            duplicate.setOrdinal(0);
            var e = assertThrows(DatabaseException.class, () -> manager.save(duplicate));
            assertTrue(CrudElement.isConstraintViolation(e));
        } finally {
            admin.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAValueThatOnlyTheDatabaseRefusesComesBackAsSomethingToCorrect(Datasource datasource) {
        var admin = new CrudAdmin(datasource).entity(CrudArticle.class);
        admin.install();
        try {
            @SuppressWarnings("unchecked")
            var entity = (CrudEntity<CrudArticle>) admin.getEntities().get(0);
            var add = new CrudAdd<>(admin, entity);
            var manager = GenericQueryManagerFactory.instance(datasource, CrudArticle.class);

            // a uniqueness that the bean doesn't describe, so the validation
            // lets the addition through and only the database refuses it
            new rife.database.DbQueryManager(datasource).executeUpdate("CREATE UNIQUE INDEX crudarticle_title_unique ON " + manager.getTable() + " (title)");
            add.saveOrdered(article("Taken"));
            assertEquals(1, manager.count());

            assertEquals(CrudAdd.Outcome.INVALID, add.saveOrdered(article("Taken")));
            assertEquals(1, manager.count());
        } finally {
            admin.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testSimultaneousMovesKeepTheOrdinalsConsecutive(Datasource datasource)
    throws Exception {
        var admin = new CrudAdmin(datasource).entity(CrudArticle.class);
        admin.install();
        try {
            @SuppressWarnings("unchecked")
            var entity = (CrudEntity<CrudArticle>) admin.getEntities().get(0);
            var add = new CrudAdd<>(admin, entity);
            var move = new CrudMove<>(admin, entity);

            for (var i = 0; i < 5; i++) {
                add.saveOrdered(article("Row " + i));
            }
            var manager = GenericQueryManagerFactory.instance(datasource, CrudArticle.class);
            var ids = manager.restore(manager.getRestoreQuery().orderBy("ordinal"))
                .stream().map(CrudArticle::getId).toList();

            // the movers contend on the same rows, including two that fight
            // over the same one, and a move that the database refuses to
            // break a deadlock counts as a conflict instead of an error
            var errors = Collections.synchronizedList(new ArrayList<Throwable>());
            for (var round = 0; round < 3; round++) {
                var moves = new int[][]{
                    {ids.get(0), 0}, {ids.get(1), 1}, {ids.get(2), 0}, {ids.get(2), 1}
                };
                var barrier = new CyclicBarrier(moves.length);
                var running = new ArrayList<Thread>();
                for (var m : moves) {
                    var thread = new Thread(() -> {
                        try {
                            barrier.await();
                            move.moveCurrent(null, m[0], m[1] == 1);
                        } catch (DatabaseException e) {
                            if (!CrudElement.isTransactionConflict(e)) {
                                errors.add(e);
                            }
                        } catch (Throwable e) {
                            errors.add(e);
                        }
                    });
                    running.add(thread);
                    thread.start();
                }
                joinAll(running);
            }

            assertTrue(errors.isEmpty(), () -> describe(errors));
            var stored = manager.restore(manager.getRestoreQuery().orderBy("ordinal"));
            assertEquals(5, stored.size());
            for (var i = 0; i < stored.size(); i++) {
                assertEquals(i, stored.get(i).getOrdinal());
            }
        } finally {
            admin.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testSimultaneousAdditionsDeletionsAndMovesNeverShareAnOrdinal(Datasource datasource)
    throws Exception {
        var admin = new CrudAdmin(datasource).entity(CrudArticle.class);
        admin.install();
        try {
            @SuppressWarnings("unchecked")
            var entity = (CrudEntity<CrudArticle>) admin.getEntities().get(0);
            var add = new CrudAdd<>(admin, entity);
            var move = new CrudMove<>(admin, entity);
            var manager = GenericQueryManagerFactory.instance(datasource, CrudArticle.class);

            for (var i = 0; i < 6; i++) {
                add.saveOrdered(article("Row " + i));
            }

            // the operations that change the same list run at the same
            // time, so an addition that is appending can't be interleaved
            // with a move that is exchanging two ordinals
            var errors = Collections.synchronizedList(new ArrayList<Throwable>());
            var ids = manager.restore(manager.getRestoreQuery().orderBy("ordinal"))
                .stream().map(CrudArticle::getId).toList();
            var barrier = new CyclicBarrier(4);
            var running = new ArrayList<Thread>();
            Runnable[] work = {
                () -> add.saveOrdered(article("Added")),
                () -> new CrudDelete<>(admin, entity).delete(null, ids.get(1)),
                () -> move.moveCurrent(null, ids.get(3), true),
                () -> move.moveCurrent(null, ids.get(4), false)
            };
            for (var task : work) {
                var thread = new Thread(() -> {
                    try {
                        barrier.await();
                        task.run();
                    } catch (DatabaseException e) {
                        if (!CrudElement.isTransactionConflict(e)) {
                            errors.add(e);
                        }
                    } catch (Throwable e) {
                        errors.add(e);
                    }
                });
                running.add(thread);
                thread.start();
            }
            joinAll(running);

            assertTrue(errors.isEmpty(), () -> describe(errors));
            var stored = manager.restore(manager.getRestoreQuery().orderBy("ordinal"));
            assertEquals(6, stored.size());
            // the ordinals may hold gaps, since a deletion doesn't close
            // them, but no two instances ever share one
            for (var i = 1; i < stored.size(); i++) {
                assertTrue(stored.get(i - 1).getOrdinal() < stored.get(i).getOrdinal(),
                    "two instances ended up with the same ordinal");
            }
        } finally {
            admin.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testGappedOrdinalsGetTheirOwnBoundaries(Datasource datasource) {
        var admin = new CrudAdmin(datasource).entity(CrudArticle.class);
        admin.install();
        try {
            var manager = GenericQueryManagerFactory.instance(datasource, CrudArticle.class);
            for (var ordinal : new int[]{5, 10}) {
                var article = article("Ordinal " + ordinal);
                article.setOrdinal(ordinal);
                manager.save(article);
            }

            @SuppressWarnings("unchecked")
            var entity = (CrudEntity<CrudArticle>) admin.getEntities().get(0);
            var move = new CrudMove<>(admin, entity);
            var ids = manager.restore(manager.getRestoreQuery().orderBy("ordinal"))
                .stream().map(CrudArticle::getId).toList();

            // ordinals that don't start at zero and skip values still lock
            // and move the instances that they actually belong to
            assertEquals(CrudMove.Outcome.MOVED, move.moveCurrent(null, ids.get(1), true));
            var stored = manager.restore(manager.getRestoreQuery().orderBy("ordinal"));
            assertEquals("Ordinal 10", stored.get(0).getTitle());
            assertEquals("Ordinal 5", stored.get(1).getTitle());
        } finally {
            admin.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testMoveOutcomesAreReported(Datasource datasource)
    throws Exception {
        var admin = new CrudAdmin(datasource).entity(CrudArticle.class);
        admin.install();
        try {
            @SuppressWarnings("unchecked")
            var entity = (CrudEntity<CrudArticle>) admin.getEntities().get(0);
            var add = new CrudAdd<>(admin, entity);
            var move = new CrudMove<>(admin, entity);

            add.saveOrdered(article("Only"));
            var manager = GenericQueryManagerFactory.instance(datasource, CrudArticle.class);
            var id = manager.restore().get(0).getId();

            // an instance that is gone is reported as missing
            assertEquals(CrudMove.Outcome.MISSING, move.moveCurrent(null, 9999, true));
            // the only instance of a list has nothing to be moved past
            assertEquals(CrudMove.Outcome.UNCHANGED, move.moveCurrent(null, id, true));
            assertEquals(0, manager.restore().get(0).getOrdinal());
        } finally {
            admin.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testSimultaneousAdditionsGetDistinctOrdinals(Datasource datasource)
    throws Exception {
        var admin = new CrudAdmin(datasource).entity(CrudArticle.class);
        admin.install();
        try {
            @SuppressWarnings("unchecked")
            var entity = (CrudEntity<CrudArticle>) admin.getEntities().get(0);
            var add = new CrudAdd<>(admin, entity);

            // the additions all allocate at the same moment, so most of them
            // obtain an ordinal that another one stores first, and they stay
            // within the connection pool since a transaction that has to
            // wait for a connection does so while holding the datasource
            // monitor that nested transactions need
            var threads = 4;
            var rounds = 3;
            var errors = Collections.synchronizedList(new ArrayList<Throwable>());
            for (var round = 0; round < rounds; round++) {
                var barrier = new CyclicBarrier(threads);
                var running = new ArrayList<Thread>();
                for (var i = 0; i < threads; i++) {
                    var thread = new Thread(() -> {
                        try {
                            barrier.await();
                            add.saveOrdered(article("Concurrent"));
                        } catch (Throwable e) {
                            errors.add(e);
                        }
                    });
                    running.add(thread);
                    thread.start();
                }
                joinAll(running);
            }

            assertTrue(errors.isEmpty(), () -> describe(errors));
            var manager = GenericQueryManagerFactory.instance(datasource, CrudArticle.class);
            var stored = manager.restore(manager.getRestoreQuery().orderBy("ordinal"));
            assertEquals(threads * rounds, stored.size());
            for (var i = 0; i < stored.size(); i++) {
                assertEquals(i, stored.get(i).getOrdinal());
            }
        } finally {
            admin.remove();
        }
    }

    // a failure on a database that only runs in CI has to say all of what
    // went wrong, since the outer exception only names the statement
    private static String describe(List<Throwable> errors) {
        var description = new StringBuilder();
        for (var error : errors) {
            for (var cause = error; cause != null; cause = cause.getCause()) {
                description.append(cause);
                if (cause instanceof java.sql.SQLException sql) {
                    description.append(" [SQLState ").append(sql.getSQLState()).append(", code ").append(sql.getErrorCode()).append("]");
                }
                description.append(cause.getCause() != null ? " caused by " : "\n");
            }
        }
        return description.toString();
    }
}
