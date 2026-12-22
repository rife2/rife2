/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudAuthor;
import rifetestmodels.CrudBook;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudReferences {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudAuthor> authors_;
    private GenericQueryManager<CrudBook> books_;
    private int grace_;
    private int ada_;

    @BeforeEach
    void setup() {
        authors_ = GenericQueryManagerFactory.instance(datasource_, CrudAuthor.class);
        books_ = GenericQueryManagerFactory.instance(datasource_, CrudBook.class);
        tearDown();
        authors_.install();
        books_.install();
        grace_ = addAuthor("Grace");
        ada_ = addAuthor("Ada");
    }

    @AfterEach
    void tearDown() {
        try {
            books_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        try {
            authors_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
    }

    private int addAuthor(String name) {
        var author = new CrudAuthor();
        author.setName(name);
        return authors_.save(author);
    }

    private int addBook(String title, int author, Integer reviewer) {
        var book = new CrudBook();
        book.setTitle(title);
        book.setAuthorId(author);
        book.setReviewerId(reviewer);
        return books_.save(book);
    }

    private MockConversation conversation(CrudAdmin admin) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    @Test
    void testAReferenceShowsTheNameOfWhatItRefersTo() {
        addBook("Notes", ada_, null);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class));
        var browse = conversation.doRequest("/admin/crudBook").getText();
        assertTrue(browse.contains("<a class=\"crud-reference\" href=\"http://localhost/admin/crudAuthor/edit/" + ada_ + "\">Ada</a>"), browse);
        assertTrue(browse.contains("crud-col-authorId crud-type-reference"), browse);
        // it shows names while it stores identifiers, so it isn't sorted on
        assertTrue(browse.contains("crudSort=title"), browse);
        assertFalse(browse.contains("crudSort=authorId"), browse);
    }

    @Test
    void testAConfirmationShowsTheNameOfAReference() {
        var book = addBook("Notes", ada_, null);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class));
        var delete = conversation.doRequest("/admin/crudBook/delete/" + book).getText();
        assertTrue(delete.contains("<a class=\"crud-reference\" href=\"http://localhost/admin/crudAuthor/edit/" + ada_ + "\">Ada</a>"), delete);
    }

    public static class Categorized extends rife.validation.MetaData {
        private int id_ = -1;
        private int categoryId_ = 0;
        private Integer parentId_ = null;
        private int ownerId_ = 0;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("categoryId").manyToOne(CrudAuthor.class, "id"));
            addConstraint(new rife.validation.ConstrainedProperty("parentId").manyToOne(CrudAuthor.class, "id"));
            addConstraint(new rife.validation.ConstrainedProperty("ownerId").manyToOne(CrudAuthor.class, "id"));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setCategoryId(int categoryId) { categoryId_ = categoryId; }
        public int getCategoryId() { return categoryId_; }
        public void setParentId(Integer parentId) { parentId_ = parentId; }
        public Integer getParentId() { return parentId_; }
        public void setOwnerId(int ownerId) { ownerId_ = ownerId; }
        public int getOwnerId() { return ownerId_; }
    }

    @Test
    void testOnlyAReferenceThatCanHoldNullOffersNone() {
        var instance = new Categorized();
        instance.setOwnerId(7);
        var builder = new CrudFormBuilder(new CrudEntity<>(Categorized.class, new CrudEntityOptions<>()), rife.template.TemplateFactory.HTML.get("crud.fields"), true);
        builder.choices(property -> java.util.List.of(new CrudElement.Choice("7", "Ada", false)));
        var fields = builder.generateFields(instance);
        // a number that can't be null always refers to something, and isn't chosen for you
        assertTrue(fields.contains("name=\"categoryId\"><option value=\"\" selected>Choose&hellip;</option><option value=\"7\">Ada</option>"), fields);
        assertTrue(fields.contains("name=\"parentId\"><option value=\"\">None</option><option value=\"7\">Ada</option>"), fields);
        assertTrue(fields.contains("name=\"ownerId\"><option value=\"7\" selected>Ada</option></select>"), fields);

        // a reference to a row that's gone stays what it is
        instance.setOwnerId(9);
        instance.setParentId(9);
        fields = builder.generateFields(instance);
        assertTrue(fields.contains("name=\"ownerId\"><option value=\"7\">Ada</option><option value=\"9\" selected>9</option></select>"), fields);
        assertTrue(fields.contains("name=\"parentId\"><option value=\"\">None</option><option value=\"7\">Ada</option><option value=\"9\" selected>9</option></select>"), fields);
    }

    @Test
    void testARenderedReferenceGetsTheName() {
        addBook("Notes", ada_, null);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class, e -> e.column("authorId", (c, book, value) -> CrudCell.badge(value)))
            .entity(CrudAuthor.class));
        var browse = conversation.doRequest("/admin/crudBook").getText();
        assertTrue(browse.contains("<span class=\"crud-badge\">Ada</span>"), browse);
    }

    @Test
    void testAReferenceIsPickedByName() {
        var book = addBook("Notes", grace_, null);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class));
        var edit = conversation.doRequest("/admin/crudBook/edit/" + book).getText();
        // ordered by name, and only a reference that may hold nothing offers it
        assertTrue(edit.contains("name=\"authorId\"><option value=\"" + ada_ + "\">Ada</option><option value=\"" + grace_ + "\" selected>Grace</option></select>"), edit);
        assertTrue(edit.contains("name=\"reviewerId\"><option value=\"\">None</option><option value=\"" + ada_ + "\">Ada</option><option value=\"" + grace_ + "\">Grace</option></select>"), edit);

        conversation.doRequest("/admin/crudBook/edit/" + book, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Notes")
            .parameter("authorId", String.valueOf(ada_))
            .parameter("reviewerId", String.valueOf(grace_)));
        var stored = books_.restore(book);
        assertEquals(ada_, stored.getAuthorId());
        assertEquals(grace_, stored.getReviewerId());
    }

    @Test
    void testAnInstanceWithoutANameOrALinkIsStillShown() {
        var unnamed = authors_.save(new CrudAuthor());
        addBook("Notes", unnamed, null);
        addBook("Letters", ada_, null);

        var uneditable = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class, e -> e.label("Author").editable((c, author) -> author.getName() == null)));
        var browse = uneditable.doRequest("/admin/crudBook").getText();
        assertTrue(browse.contains(">Author " + unnamed + "</a>"), browse);
        assertTrue(browse.contains("crud-type-reference\" data-label=\"Author\">Ada</td>"), browse);

        var restricted = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class, e -> e.role("editor")));
        browse = restricted.doRequest("/admin/crudBook").getText();
        assertTrue(browse.contains("crud-type-reference\" data-label=\"Author\">Ada</td>"), browse);
        assertFalse(browse.contains("crud-reference\""), browse);
    }

    @Test
    void testAReferenceOutsideTheAdministrationStaysANumber() {
        var book = addBook("Notes", ada_, null);
        var conversation = conversation(new CrudAdmin(datasource_).entity(CrudBook.class));
        var browse = conversation.doRequest("/admin/crudBook").getText();
        assertTrue(browse.contains("crud-type-number\" data-label=\"Author\">" + ada_ + "</td>"), browse);
        assertTrue(browse.contains("crudSort=authorId"), browse);
        var edit = conversation.doRequest("/admin/crudBook/edit/" + book).getText();
        assertFalse(edit.contains("<select"), edit);
    }

    @Test
    void testAChangeMadeMeanwhileNamesWhatItRefersTo() {
        var book = addBook("Notes", grace_, null);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class));
        var edit = conversation.doRequest("/admin/crudBook/edit/" + book).getText();
        var baseline = Pattern.compile("name=\"crudBaseline\" value=\"([0-9a-f]+)\"").matcher(edit);
        assertTrue(baseline.find(), edit);

        var stored = books_.restore(book);
        stored.setAuthorId(ada_);
        books_.save(stored);

        var conflicted = conversation.doRequest("/admin/crudBook/edit/" + book, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("crudBaseline", baseline.group(1))
            .parameter("title", "Notes")
            .parameter("authorId", String.valueOf(grace_))).getText();
        assertTrue(conflicted.contains("Now stored: Ada"), conflicted);
    }

    @Test
    void testAnAdditionPicksAReferenceByName() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class));
        var add = conversation.doRequest("/admin/crudBook/add").getText();
        assertTrue(add.contains("name=\"authorId\"><option value=\"\" selected>Choose&hellip;</option><option value=\"" + ada_ + "\">Ada</option><option value=\"" + grace_ + "\">Grace</option></select>"), add);

        // submitting without a choice asks for one
        var refused = conversation.doRequest("/admin/crudBook/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Notes")
            .parameter("authorId", "")).getText();
        assertTrue(refused.contains("Author has to be chosen."), refused);
        assertEquals(0, books_.count());
    }

    @Test
    void testASortOnAReferenceIsIgnored() {
        var first = addBook("First", ada_, null);
        addBook("Second", grace_, null);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class));
        // sorted on the identifiers it stores, the second book would come first
        var browse = conversation.doRequest("/admin/crudBook?crudSort=authorId").getText();
        assertTrue(browse.indexOf(">First<") < browse.indexOf(">Second<"), browse);

        // and an operation doesn't carry it back to the list
        var response = conversation.doRequest("/admin/crudBook/edit/" + first + "?crudSort=authorId", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "First")
            .parameter("authorId", String.valueOf(ada_)));
        var location = response.getHeader("Location");
        assertNotNull(location, response.getText());
        assertFalse(location.contains("crudSort"), location);
    }

    public static class Referring extends rife.validation.MetaData {
        private int id_ = -1;
        private int byTable_ = 0;
        private int byName_ = 0;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("byTable").manyToOne(rife.tools.ClassUtils.shortenClassName(CrudAuthor.class), "id"));
            addConstraint(new rife.validation.ConstrainedProperty("byName").manyToOne(CrudAuthor.class, "name"));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setByTable(int byTable) { byTable_ = byTable; }
        public int getByTable() { return byTable_; }
        public void setByName(int byName) { byName_ = byName; }
        public int getByName() { return byName_; }
    }

    @Test
    void testAReferenceIsToldApartByTheTableAndTheIdentifierItRefersTo() {
        var admin = new CrudAdmin(datasource_).entity(Referring.class).entity(CrudAuthor.class);
        var referring = admin.getEntities().get(0);
        assertSame(admin.getEntities().get(1), admin.referencedEntity(referring, "byTable"));
        // a reference to another column than the identifier isn't to an instance by its identifier
        assertNull(admin.referencedEntity(referring, "byName"));

        // a class refers to the table that it's stored in by default
        var twice = new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class, e -> e.slug("others").table("other_authors"))
            .entity(CrudAuthor.class);
        assertSame(twice.getEntities().get(2), twice.referencedEntity(twice.getEntities().get(0), "authorId"));
        var elsewhere = new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class, e -> e.slug("others").table("other_authors"));
        assertNull(elsewhere.referencedEntity(elsewhere.getEntities().get(0), "authorId"));
        // nor can one table under two slugs tell which of them is meant
        var same = new CrudAdmin(datasource_)
            .entity(CrudBook.class)
            .entity(CrudAuthor.class)
            .entity(CrudAuthor.class, e -> e.slug("again"));
        assertNull(same.referencedEntity(same.getEntities().get(0), "authorId"));
    }

    @Test
    void testAnInstanceListsTheInstancesThatPointAtIt() {
        var sketch = addBook("Sketch", ada_, grace_);
        var notes = addBook("Notes", ada_, null);
        addBook("Compilers", grace_, null);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudAuthor.class)
            .entity(CrudBook.class, e -> e.editable((c, book) -> !"Sketch".equals(book.getTitle()))));
        var edit = conversation.doRequest("/admin/crudAuthor/edit/" + ada_).getText();
        // below the form, by name, and only linked when that one can be edited
        assertTrue(edit.contains("</form>\n<section class=\"crud-related\"><h2>CrudBooks with this Author</h2><ul>" +
            "<li><a class=\"crud-reference\" href=\"http://localhost/admin/crudBook/edit/" + notes + "\">Notes</a></li>" +
            "<li>Sketch</li></ul><a class=\"crud-related-link\" href=\"http://localhost/admin/crudBook?crudFilter.authorId=" + ada_ + "\""), edit);

        var grace = conversation.doRequest("/admin/crudAuthor/delete/" + grace_).getText();
        assertTrue(grace.contains("<section class=\"crud-related\"><h2>CrudBooks with this Author</h2><ul><li><a class=\"crud-reference\" href=\"http://localhost/admin/crudBook/edit/"), grace);
        assertTrue(grace.contains("<section class=\"crud-related\"><h2>CrudBooks with this Reviewer</h2><ul><li>Sketch</li></ul></section>"), grace);

        // an addition has nothing that points at it yet
        assertFalse(conversation.doRequest("/admin/crudAuthor/add").getText().contains("crud-related"));
    }

    @Test
    void testALongListOfInstancesThatPointAtOneSaysHowManyMoreThereAre() {
        for (var i = 0; i < CrudElement.RELATED_SHOWN + 3; i++) {
            addBook(String.format("Book %02d", i), ada_, null);
        }
        var edit = conversation(new CrudAdmin(datasource_)
            .entity(CrudAuthor.class)
            .entity(CrudBook.class)).doRequest("/admin/crudAuthor/edit/" + ada_).getText();
        assertTrue(edit.contains(">Book 19</a></li></ul><p class=\"crud-related-more\">and 3 more</p><a class=\"crud-related-link\""), edit);
        assertFalse(edit.contains(">Book 20<"), edit);
    }

    @Test
    void testTheInstancesThatPointAtOneAreOnlyListedForTheirRole() {
        addBook("Notes", ada_, null);
        var edit = conversation(new CrudAdmin(datasource_)
            .entity(CrudAuthor.class)
            .entity(CrudBook.class, e -> e.role("editor"))).doRequest("/admin/crudAuthor/edit/" + ada_).getText();
        assertFalse(edit.contains("crud-related"), edit);
    }
}
