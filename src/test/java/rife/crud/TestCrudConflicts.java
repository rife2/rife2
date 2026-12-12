/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.exceptions.DatabaseException;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudConflicting;
import rifetestmodels.CrudConflictingUnordered;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises what every operation does when the database refuses its
 * transaction to break a deadlock with another one, for an ordered entity,
 * which holds its list, and for an unordered one, which doesn't.
 */
public class TestCrudConflicts {
    private final Datasource datasource_ = TestDatasources.H2;

    @BeforeEach
    void setup() {
        CrudConflicting.reset();
        for (var type : new Class[]{CrudConflicting.class, CrudConflictingUnordered.class}) {
            var admin = new CrudAdmin(datasource_).entity(type);
            try {
                admin.remove();
            } catch (Exception e) {
                // nothing to remove
            }
            admin.install();
        }
    }

    @AfterEach
    void tearDown() {
        CrudConflicting.reset();
        for (var type : new Class[]{CrudConflicting.class, CrudConflictingUnordered.class}) {
            try {
                new CrudAdmin(datasource_).entity(type).remove();
            } catch (Exception e) {
                // already gone
            }
        }
    }

    private static DatabaseException deadlock() {
        return new DatabaseException(new SQLException("Deadlock detected.", "40001"));
    }

    @SuppressWarnings("unchecked")
    private <T extends CrudConflicting> MockConversation conversation(Class<T> type, CrudEntityBuilder<T> options) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(type, options));
            }
        });
    }

    private <T extends CrudConflicting> int add(Class<T> type, String title) throws Exception {
        var instance = type.getConstructor().newInstance();
        instance.setTitle(title);
        instance.setOrdinal(0);
        return GenericQueryManagerFactory.instance(datasource_, type).insert(instance);
    }

    private GenericQueryManager<? extends CrudConflicting> manager(Class<? extends CrudConflicting> type) {
        return GenericQueryManagerFactory.instance(datasource_, type);
    }

    private static String slug(Class<?> type) {
        return Character.toLowerCase(type.getSimpleName().charAt(0)) + type.getSimpleName().substring(1);
    }

    private static boolean says(String page, String text) {
        return page.contains(text) || page.contains(text.replace("'", "&#039;"));
    }

    @ParameterizedTest
    @ValueSource(classes = {CrudConflicting.class, CrudConflictingUnordered.class})
    <T extends CrudConflicting> void testAnAdditionRefusedForADeadlockCanBeSubmittedAgain(Class<T> type) {
        CrudConflicting.conflictOnInsert = true;
        var conversation = conversation(type, e -> {
        });

        var response = conversation.doRequest("/admin/" + slug(type) + "/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Added"));

        // the form comes back with what was submitted, to send it again
        assertNull(response.getHeader("Location"), response.getText());
        assertTrue(response.getText().contains("submit it again"), response.getText());
        assertTrue(response.getText().contains("Added"), response.getText());
        assertEquals(0, manager(type).count());
    }

    @ParameterizedTest
    @ValueSource(classes = {CrudConflicting.class, CrudConflictingUnordered.class})
    <T extends CrudConflicting> void testAnUpdateRefusedForADeadlockCanBeSubmittedAgain(Class<T> type) throws Exception {
        var id = add(type, "First");
        CrudConflicting.conflictOnUpdate = true;
        var conversation = conversation(type, e -> {
        });

        var response = conversation.doRequest("/admin/" + slug(type) + "/edit/" + id, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Changed"));

        assertNull(response.getHeader("Location"), response.getText());
        assertTrue(response.getText().contains("submit it again"), response.getText());
        assertTrue(response.getText().contains("Changed"), response.getText());
        assertEquals("First", manager(type).restore(id).getTitle());
    }

    @ParameterizedTest
    @ValueSource(classes = {CrudConflicting.class, CrudConflictingUnordered.class})
    <T extends CrudConflicting> void testADeletionRefusedForADeadlockCanBeTriedAgain(Class<T> type) throws Exception {
        var id = add(type, "First");
        CrudConflicting.conflictOnDelete = true;
        var conversation = conversation(type, e -> {
        });

        var response = conversation.doRequest("/admin/" + slug(type) + "/delete/" + id,
            new MockRequest().method(RequestMethod.POST));

        assertTrue(response.getHeader("Location").replaceFirst("#crud-row-[0-9]+$", "").endsWith("/admin/" + slug(type)), response.getText());
        var page = conversation.doRequest("/admin/" + slug(type)).getText();
        assertTrue(says(page, "hasn't been deleted, try again"), page);
        assertNotNull(manager(type).restore(id));
    }

    @ParameterizedTest
    @ValueSource(classes = {CrudConflicting.class, CrudConflictingUnordered.class})
    <T extends CrudConflicting> void testADeadlockInABeforeHookCanBeSubmittedAgain(Class<T> type) {
        var conversation = conversation(type, e -> e.beforeAdd((c, instance) -> {
            throw deadlock();
        }));

        var response = conversation.doRequest("/admin/" + slug(type) + "/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Added"));

        assertNull(response.getHeader("Location"), response.getText());
        assertTrue(response.getText().contains("submit it again"), response.getText());
        assertEquals(0, manager(type).count());
    }

    @ParameterizedTest
    @ValueSource(classes = {CrudConflicting.class, CrudConflictingUnordered.class})
    <T extends CrudConflicting> void testADeadlockInAnAfterHookCanBeTriedAgain(Class<T> type) throws Exception {
        var id = add(type, "First");
        var conversation = conversation(type, e -> e.afterDelete((c, instance) -> {
            throw deadlock();
        }));

        var response = conversation.doRequest("/admin/" + slug(type) + "/delete/" + id,
            new MockRequest().method(RequestMethod.POST));

        assertTrue(response.getHeader("Location").replaceFirst("#crud-row-[0-9]+$", "").endsWith("/admin/" + slug(type)), response.getText());
        var page = conversation.doRequest("/admin/" + slug(type)).getText();
        assertTrue(says(page, "hasn't been deleted, try again"), page);
        assertNotNull(manager(type).restore(id));
    }

    @Test
    void testAnActionRefusedForADeadlockCanBeTriedAgain() throws Exception {
        // only an ordered entity runs an action inside a transaction of its
        // own, the handler of an unordered one manages its own
        var id = add(CrudConflicting.class, "First");
        var conversation = conversation(CrudConflicting.class, e -> e
            .action("refuse", "Refuse", (c, instance) -> {
                throw deadlock();
            }));

        var response = conversation.doRequest("/admin/crudConflicting/action/refuse/" + id,
            new MockRequest().method(RequestMethod.POST));

        assertTrue(response.getHeader("Location").replaceFirst("#crud-row-[0-9]+$", "").endsWith("/admin/crudConflicting"), response.getText());
        var page = conversation.doRequest("/admin/crudConflicting").getText();
        assertTrue(says(page, "action wasn't performed, try again"), page);
    }
}
