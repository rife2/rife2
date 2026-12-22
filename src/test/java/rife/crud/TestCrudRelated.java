/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.crud.exceptions.InvalidPropertyTypeException;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudAuthor;
import rifetestmodels.CrudBook;
import rifetestmodels.CrudEmail;
import rifetestmodels.CrudFriend;

import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises going from an instance to the ones that refer to it.
 */
public class TestCrudRelated {
    private static MockConversation conversation(CrudAdmin admin) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    private static MockRequest post() {
        return new MockRequest().method(RequestMethod.POST);
    }

    private static List<Integer> rows(String page) {
        return Pattern.compile("id=\"crud-row-(\\d+)\"").matcher(page).results().map(row -> Integer.valueOf(row.group(1))).toList();
    }

    private static void remove(Datasource datasource) {
        for (var bean : new Class<?>[]{CrudBook.class, CrudAuthor.class}) {
            try {
                GenericQueryManagerFactory.instance(datasource, bean).remove();
            } catch (Exception e) {
                // nothing to remove
            }
        }
    }

    private static void install(Datasource datasource) {
        remove(datasource);
        GenericQueryManagerFactory.instance(datasource, CrudAuthor.class).install();
        GenericQueryManagerFactory.instance(datasource, CrudBook.class).install();
    }

    private static int author(Datasource datasource, String name) {
        var author = new CrudAuthor();
        author.setName(name);
        return GenericQueryManagerFactory.instance(datasource, CrudAuthor.class).save(author);
    }

    private static int book(Datasource datasource, String title, int author) {
        var book = new CrudBook();
        book.setTitle(title);
        book.setAuthorId(author);
        return GenericQueryManagerFactory.instance(datasource, CrudBook.class).save(book);
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAnEditPageLeadsToTheInstancesThatReferToIt(Datasource datasource) {
        install(datasource);
        try {
            var ada = author(datasource, "Ada");
            var grace = author(datasource, "Grace");
            var compilers = book(datasource, "Compilers", grace);
            var notes = book(datasource, "Notes", ada);
            var sketch = book(datasource, "Sketch", ada);
            var conversation = conversation(new CrudAdmin(datasource).entity(CrudAuthor.class).entity(CrudBook.class, e -> e.pageSize(2)));

            var edit = conversation.doRequest("/admin/crudAuthor/edit/" + ada).getText();
            var all = "/admin/crudBook?crudFilter.authorId=" + ada;
            assertTrue(edit.contains("<a class=\"crud-related-link\" href=\"http://localhost" + all + "\" aria-label=\"Show all of CrudBooks with this Author\">Show all</a>" +
                "<a class=\"crud-related-link\" href=\"http://localhost/admin/crudBook/add?crudFilter.authorId=" + ada + "\">Add CrudBook</a>"), edit);
            // nothing refers to it as the reviewer yet
            assertTrue(edit.contains("<h2>CrudBooks with this Reviewer</h2><p class=\"crud-related-more\">Nothing here yet.</p>" +
                "<a class=\"crud-related-link\" href=\"http://localhost/admin/crudBook/add?crudFilter.reviewerId=" + ada + "\">"), edit);
            // a confirmation doesn't lead anywhere else
            assertFalse(conversation.doRequest("/admin/crudAuthor/delete/" + ada).getText().contains("crud-related-link"));

            var list = conversation.doRequest(all).getText();
            assertEquals(List.of(notes, sketch), rows(list));
            assertTrue(list.contains("CrudBooks (Author: Ada): 2"), list);
            assertTrue(list.contains("aria-current=\"true\">Ada</a>"), list);
            assertTrue(list.contains("href=\"http://localhost/admin/crudBook\">All</a>"), list);
            assertTrue(list.contains("/admin/crudBook/add?crudFilter.authorId=" + ada + "\""), list);
            assertTrue(list.contains("/admin/crudBook/edit/" + notes + "?crudFilter.authorId=" + ada + "\""), list);

            var add = conversation.doRequest("/admin/crudBook/add?crudFilter.authorId=" + ada).getText();
            assertTrue(add.contains("<option value=\"" + ada + "\" selected>Ada</option>"), add);
            assertTrue(add.contains("<option value=\"" + grace + "\">Grace</option>"), add);
            assertTrue(add.contains("action=\"http://localhost/admin/crudBook/add?crudFilter.authorId=" + ada + "\""), add);
            assertTrue(add.contains("href=\"http://localhost" + all + "\">Cancel</a>"), add);

            var edited = conversation.doRequest("/admin/crudBook/edit/" + notes + "?crudFilter.authorId=" + ada, post().parameter("title", "Notes").parameter("authorId", String.valueOf(ada))).getHeader("Location");
            assertEquals("http://localhost" + all + "#crud-row-" + notes, edited);

            // it's on the second page of the filtered list
            var added = conversation.doRequest("/admin/crudBook/add?crudFilter.authorId=" + ada, post().parameter("title", "Third").parameter("authorId", String.valueOf(ada))).getHeader("Location");
            assertTrue(added.contains(all + "&crudOffset=2#crud-row-"), added);
            // the list follows what was chosen in the form
            var moved = conversation.doRequest("/admin/crudBook/add?crudFilter.authorId=" + ada, post().parameter("title", "Other").parameter("authorId", String.valueOf(grace))).getHeader("Location");
            assertTrue(moved.contains("/admin/crudBook?crudFilter.authorId=" + grace + "#crud-row-"), moved);

            assertEquals(List.of(compilers, notes), rows(conversation.doRequest("/admin/crudBook?crudFilter.authorId=ada").getText()));
            var none = conversation.doRequest("/admin/crudBook?crudFilter.reviewerId=" + ada).getText();
            assertTrue(none.contains("/admin/crudBook/add?crudFilter.reviewerId=" + ada + "\""), none);
            var gone = conversation.doRequest("/admin/crudBook/add?crudFilter.authorId=9999").getText();
            assertFalse(gone.contains("<option value=\"9999\""), gone);
        } finally {
            remove(datasource);
        }
    }

    @Test
    void testTheLinksFollowWhatTheUserCanDo() {
        var datasource = TestDatasources.H2;
        install(datasource);
        try {
            var ada = author(datasource, "Ada");
            book(datasource, "Notes", ada);
            book(datasource, "Compilers", author(datasource, "Grace"));
            var fixed = conversation(new CrudAdmin(datasource).entity(CrudAuthor.class).entity(CrudBook.class, e -> e.addable(false)))
                .doRequest("/admin/crudAuthor/edit/" + ada).getText();
            assertTrue(fixed.contains(">Show all</a>"), fixed);
            assertFalse(fixed.contains("/admin/crudBook/add"), fixed);
            assertFalse(fixed.contains("with this Reviewer"), fixed);

            // the name of an instance that the user can't see isn't given
            // away, unless the filter is offered
            var hidden = conversation(new CrudAdmin(datasource).entity(CrudAuthor.class, e -> e.role("editor")).entity(CrudBook.class))
                .doRequest("/admin/crudBook?crudFilter.authorId=" + ada).getText();
            assertFalse(hidden.contains("(Author: Ada)"), hidden);
            assertEquals(2, rows(hidden).size());
            var offered = conversation(new CrudAdmin(datasource).entity(CrudAuthor.class, e -> e.role("editor")).entity(CrudBook.class, e -> e.filterBy("authorId")))
                .doRequest("/admin/crudBook?crudFilter.authorId=" + ada).getText();
            assertTrue(offered.contains("(Author: Ada)"), offered);
            assertEquals(1, rows(offered).size());
        } finally {
            remove(datasource);
        }
    }

    @Test
    void testAFilterOnAReferenceIsASelect() {
        var datasource = TestDatasources.H2;
        install(datasource);
        try {
            var ada = author(datasource, "Ada");
            var grace = author(datasource, "Grace");
            book(datasource, "Notes", ada);
            var compilers = book(datasource, "Compilers", grace);
            var conversation = conversation(new CrudAdmin(datasource).entity(CrudAuthor.class).entity(CrudBook.class, e -> e.filterBy("authorId")));
            var list = conversation.doRequest("/admin/crudBook?crudSort=title&crudFilter.authorId=" + grace).getText();
            assertEquals(List.of(compilers), rows(list));
            assertTrue(list.contains("<input type=\"hidden\" name=\"crudSort\" value=\"title\">"), list);
            assertTrue(list.contains("<select class=\"crud-filter-select\" name=\"crudFilter.authorId\" aria-label=\"Filter by Author\">" +
                "<option value=\"\">All</option><option value=\"" + ada + "\">Ada</option><option value=\"" + grace + "\" selected>Grace</option></select>"), list);
            // what choosing all of them submits
            assertEquals(2, rows(conversation.doRequest("/admin/crudBook?crudFilter.authorId=").getText()).size());

            assertThrows(InvalidPropertyTypeException.class, new CrudAdmin(datasource).entity(CrudBook.class, e -> e.filterBy("authorId"))::setup);
        } finally {
            remove(datasource);
        }
    }

    @Test
    void testTheLabelsOfChoicesWinOverTheNamesOfTheInstances() {
        var datasource = TestDatasources.H2;
        install(datasource);
        try {
            var ada = author(datasource, "Ada");
            var notes = book(datasource, "Notes", ada);
            var conversation = conversation(new CrudAdmin(datasource).entity(CrudAuthor.class)
                .entity(CrudBook.class, e -> e.choices("authorId", c -> java.util.Map.of(String.valueOf(ada), "Countess"))));
            var list = conversation.doRequest("/admin/crudBook").getText();
            assertTrue(list.contains("/admin/crudAuthor/edit/" + ada + "\">Countess</a>"), list);
            var conflict = conversation.doRequest("/admin/crudBook/edit/" + notes, post().parameter("title", "Notes")
                .parameter("authorId", "").parameter("crudBaseline", "old")).getText();
            assertTrue(conflict.contains("Now stored: Countess"), conflict);
        } finally {
            remove(datasource);
        }
    }

    @Test
    void testAReferenceThatHoldsTheInstanceIsFilteredAndChosenToo() {
        var datasource = TestDatasources.H2;
        var friends = GenericQueryManagerFactory.instance(datasource, CrudFriend.class);
        var emails = GenericQueryManagerFactory.instance(datasource, CrudEmail.class);
        for (var manager : List.of(emails, friends)) {
            try {
                manager.remove();
            } catch (Exception e) {
                // nothing to remove
            }
        }
        friends.install();
        emails.install();
        try {
            var ids = new int[2];
            for (var i = 0; i < 2; ++i) {
                var friend = new CrudFriend();
                friend.setName("Friend " + i);
                ids[i] = friends.save(friend);
                var email = new CrudEmail();
                email.setEmail(i + "@example.com");
                email.setFriend(friends.restore(ids[i]));
                emails.save(email);
            }
            var conversation = conversation(new CrudAdmin(datasource).entity(CrudFriend.class).entity(CrudEmail.class, e -> e.filterBy("friend")));
            var list = conversation.doRequest("/admin/crudEmail?crudFilter.friend=" + ids[1]).getText();
            assertEquals(1, rows(list).size(), list);
            assertTrue(list.contains("1@example.com"), list);
            var add = conversation.doRequest("/admin/crudEmail/add?crudFilter.friend=" + ids[1]).getText();
            assertTrue(add.contains("<option value=\"" + ids[1] + "\" selected>Friend 1</option>"), add);
        } finally {
            emails.remove();
            friends.remove();
        }
    }
}
