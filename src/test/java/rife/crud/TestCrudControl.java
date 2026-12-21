/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.crud.exceptions.ActionRefusedException;
import rife.crud.exceptions.InvalidValueLabelsException;
import rife.crud.exceptions.UnknownPropertyException;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.template.TemplateFactory;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudArticle;
import rifetestmodels.CrudChapter;
import rifetestmodels.CrudSubscriber;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudControl {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudArticle> articles_;
    private GenericQueryManager<CrudSubscriber> subscribers_;

    @BeforeEach
    void setup() {
        articles_ = GenericQueryManagerFactory.instance(datasource_, CrudArticle.class);
        subscribers_ = GenericQueryManagerFactory.instance(datasource_, CrudSubscriber.class);
        for (var manager : new GenericQueryManager<?>[]{articles_, subscribers_}) {
            try {
                manager.remove();
            } catch (Exception e) {
                // nothing to remove
            }
            manager.install();
        }
    }

    @AfterEach
    void tearDown() {
        articles_.remove();
        subscribers_.remove();
    }

    private MockConversation admin(Consumer<CrudAdmin> configuration) {
        return new MockConversation(new Site() {
            public void setup() {
                var admin = new CrudAdmin(datasource_);
                configuration.accept(admin);
                group("/admin", admin);
            }
        });
    }

    private int addArticle(String title, String status, int ordinal) {
        var article = new CrudArticle();
        article.setTitle(title);
        article.setStatus(status);
        article.setOrdinal(ordinal);
        return articles_.save(article);
    }

    private int addSubscriber(String email) {
        var subscriber = new CrudSubscriber();
        subscriber.setEmail(email);
        return subscribers_.save(subscriber);
    }

    private static MockRequest post() {
        return new MockRequest().method(RequestMethod.POST);
    }

    @Test
    void testAnActionCanRefuseAndTakeBackWhatItDid() {
        var article = addArticle("Kept", "draft", 0);
        var subscriber = addSubscriber("kept@example.com");
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .action("publish", "Publish", (c, a) -> {
                    a.setStatus("published");
                    articles_.save(a);
                    throw new ActionRefusedException("The editor hasn't read it yet.");
                }))
            .entity(CrudSubscriber.class, e -> e
                .slug("subscribers")
                .action("rename", "Rename", (c, s) -> {
                    s.setName("Renamed");
                    subscribers_.save(s);
                    throw new ActionRefusedException("Names are chosen by the subscribers.");
                })));

        // an ordered entity runs the action while its list is held
        var refused = conversation.doRequest("/admin/crudArticle/action/publish/" + article, post());
        assertTrue(refused.getHeader("Location").endsWith("/admin/crudArticle#crud-row-" + article), refused.getHeader("Location"));
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<p class=\"crud-flash crud-flash-warn\" role=\"alert\">The editor hasn't read it yet.</p>"), browse);
        assertEquals("draft", articles_.restore(article).getStatus());

        // and one that isn't ordered runs it in a transaction of its own
        conversation.doRequest("/admin/subscribers/action/rename/" + subscriber, post());
        browse = conversation.doRequest("/admin/subscribers").getText();
        assertTrue(browse.contains("<p class=\"crud-flash crud-flash-warn\" role=\"alert\">Names are chosen by the subscribers.</p>"), browse);
        assertNull(subscribers_.restore(subscriber).getName());

        assertThrows(IllegalArgumentException.class, () -> new ActionRefusedException(" "));
    }

    @Test
    void testAnActionThatIsntOrderedStillStoresWhatItDid() {
        var subscriber = addSubscriber("kept@example.com");
        var conversation = admin(admin -> admin
            .entity(CrudSubscriber.class, e -> e
                .slug("subscribers")
                .action("rename", "Rename", (c, s) -> {
                    s.setName("Renamed");
                    subscribers_.save(s);
                    return "Renamed.";
                })));
        conversation.doRequest("/admin/subscribers/action/rename/" + subscriber, post());
        assertEquals("Renamed", subscribers_.restore(subscriber).getName());
    }

    @Test
    void testTheConditionsKnowWhoIsAsking() {
        var draft = addArticle("Draft", "draft", 0);
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .deletable((c, a) -> "chief".equals(c.header("X-Role")))
                .editable((c, a) -> "chief".equals(c.header("X-Role")))
                .action("publish", "Publish", (c, a) -> "Published.",
                    a -> a.visibleWhen((c, article) -> "chief".equals(c.header("X-Role"))))));

        var editor = conversation.doRequest("/admin/crudArticle", new MockRequest().header("X-Role", "editor")).getText();
        assertFalse(editor.contains("/admin/crudArticle/edit/" + draft), editor);
        assertFalse(editor.contains("/admin/crudArticle/delete/" + draft), editor);
        assertFalse(editor.contains("/admin/crudArticle/action/publish/" + draft), editor);

        var chief = conversation.doRequest("/admin/crudArticle", new MockRequest().header("X-Role", "chief")).getText();
        assertTrue(chief.contains("/admin/crudArticle/edit/" + draft), chief);
        assertTrue(chief.contains("/admin/crudArticle/delete/" + draft), chief);
        assertTrue(chief.contains("/admin/crudArticle/action/publish/" + draft), chief);
    }

    @Test
    void testAnInstanceThatIsntEditableIsRefusedEverywhere() {
        var draft = addArticle("Draft", "draft", 0);
        var published = addArticle("Published", "published", 1);
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .editable((c, a) -> !"published".equals(a.getStatus()))));

        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("/admin/crudArticle/edit/" + draft), browse);
        assertFalse(browse.contains("/admin/crudArticle/edit/" + published), browse);

        // typing the address doesn't open the form
        var opened = conversation.doRequest("/admin/crudArticle/edit/" + published);
        assertEquals(302, opened.getStatus());
        assertTrue(conversation.doRequest("/admin/crudArticle").getText()
            .contains("<p class=\"crud-flash crud-flash-warn\" role=\"alert\">CrudArticle &quot;Published&quot; can't be edited.</p>"));

        // and a forged submission doesn't change anything
        conversation.doRequest("/admin/crudArticle/edit/" + published, post()
            .parameter("title", "Changed")
            .parameter("status", "draft"));
        assertEquals("Published", articles_.restore(published).getTitle());
    }

    @Test
    void testAnInstanceThatStopsBeingEditableWhileItsSaved() {
        var draft = addArticle("Draft", "draft", 0);
        // the condition accepts the form's own check and refuses the one that
        // runs once the list is held, the way a change that lands in between
        // would make it
        var asked = new AtomicInteger();
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .editable((c, a) -> c.method() != RequestMethod.POST || asked.incrementAndGet() < 2)));

        var saved = conversation.doRequest("/admin/crudArticle/edit/" + draft, post()
            .parameter("title", "Changed")
            .parameter("status", "draft"));
        assertEquals(302, saved.getStatus());
        assertEquals(2, asked.get());
        assertEquals("Draft", articles_.restore(draft).getTitle());
        // named the way the list shows it, not by what was typed
        assertTrue(conversation.doRequest("/admin/crudArticle").getText().contains("CrudArticle &quot;Draft&quot; can't be edited."));
    }

    @Test
    void testAReadOnlyEntityOffersNothingToChange() {
        var first = addArticle("First", "draft", 0);
        addArticle("Second", "draft", 1);
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .readOnly()
                .action("publish", "Publish", (c, a) -> "Published.")));

        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertFalse(browse.contains("/admin/crudArticle/add"), browse);
        assertFalse(browse.contains("/admin/crudArticle/edit/"), browse);
        assertFalse(browse.contains("/admin/crudArticle/delete/"), browse);
        assertFalse(browse.contains("/admin/crudArticle/move/"), browse);
        assertFalse(browse.contains("class=\"crud-move\""), browse);
        // while the actions that were declared one by one stay
        assertTrue(browse.contains("/admin/crudArticle/action/publish/" + first), browse);

        // and the routes refuse what the page doesn't offer
        conversation.doRequest("/admin/crudArticle/add", post().parameter("title", "Third").parameter("status", "draft"));
        assertEquals(2, articles_.count());
        assertTrue(conversation.doRequest("/admin/crudArticle").getText().contains("CrudArticles can't be added."));

        conversation.doRequest("/admin/crudArticle/move/" + first + "/down", post());
        assertEquals(0, articles_.restore(first).getOrdinal());
        assertTrue(conversation.doRequest("/admin/crudArticle").getText().contains("CrudArticles can't be moved."));

        conversation.doRequest("/admin/crudArticle/delete/" + first, post());
        assertEquals(2, articles_.count());

        conversation.doRequest("/admin/crudArticle/edit/" + first, post().parameter("title", "Changed").parameter("status", "draft"));
        assertEquals("First", articles_.restore(first).getTitle());
    }

    @Test
    void testAnEntityWithoutAdditionsStillStartsEmpty() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e.addable(false)));
        var empty = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(empty.contains("Nothing here yet."), empty);
        assertFalse(empty.contains("Add the first one"), empty);
        assertFalse(conversation.doRequest("/admin/crudArticle/add").getText().contains("<form class=\"crud-form\""));
    }

    @Test
    void testAnEmptyListSaysWhatWillBeThere() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e.empty("When a visitor <reports> an article, it shows here.")));
        var empty = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(empty.contains("<p>When a visitor &lt;reports&gt; an article, it shows here.</p>"), empty);
        assertFalse(empty.contains("Nothing here yet."), empty);
        assertThrows(IllegalArgumentException.class, () -> new CrudEntityOptions<CrudArticle>().empty(" "));
    }

    @Test
    void testAValueReadsTheSameOnEveryPage() {
        var article = addArticle("Rendered", "draft", 0);
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .column("status", (c, a, value) -> CrudCell.badge(value, a.getStatus()))
                .action("publish", "Publish", (c, a) -> null, a -> a.confirm())));
        var badge = "<span class=\"crud-badge crud-badge-draft\">draft</span>";

        assertTrue(conversation.doRequest("/admin/crudArticle").getText().contains(badge));
        var delete = conversation.doRequest("/admin/crudArticle/delete/" + article).getText();
        assertTrue(delete.contains("<dd class=\"crud-col-status crud-type-text\">" + badge + "</dd>"), delete);
        var confirm = conversation.doRequest("/admin/crudArticle/action/publish/" + article).getText();
        assertTrue(confirm.contains("<dd class=\"crud-col-status crud-type-text\">" + badge + "</dd>"), confirm);
    }

    @Test
    void testTheEditFormSaysWhatItDoesntEnter() {
        var chapters = GenericQueryManagerFactory.instance(datasource_, CrudChapter.class);
        try {
            chapters.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        chapters.install();
        try {
            var chapter = new CrudChapter();
            chapter.setBookId(7);
            chapter.setTitle("Opening");
            chapter.setPosition(0);
            var id = chapters.save(chapter);
            var conversation = admin(admin -> admin.entity(CrudChapter.class));

            // the list a chapter belongs to is only entered when it's added
            var edit = conversation.doRequest("/admin/crudChapter/edit/" + id).getText();
            assertTrue(edit.contains("<dl class=\"crud-details crud-unentered\"><dt class=\"crud-col-bookId crud-type-number\">Book Id</dt><dd class=\"crud-col-bookId crud-type-number\">7</dd></dl>"), edit);
            assertFalse(edit.contains("name=\"bookId\""), edit);

            // while the add form enters it and shows nothing of the sort
            var add = conversation.doRequest("/admin/crudChapter/add").getText();
            assertFalse(add.contains("crud-unentered"), add);
            assertFalse(add.contains("crud:formDetails"), add);
            assertTrue(add.contains("name=\"bookId\""), add);
        } finally {
            chapters.remove();
        }
    }

    @Test
    void testTheValuesOfAPropertyCanBeLabelled() {
        var article = addArticle("Labelled", "published", 0);
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .valueLabels("status", Map.of("draft", "In progress", "published", "On the site"))));

        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("data-label=\"Status\">On the site</td>"), browse);
        var delete = conversation.doRequest("/admin/crudArticle/delete/" + article).getText();
        assertTrue(delete.contains("<dd class=\"crud-col-status crud-type-text\">On the site</dd>"), delete);

        // the select offers the labels and still submits the values, while a
        // value without a label shows as it is
        var edit = conversation.doRequest("/admin/crudArticle/edit/" + article).getText();
        assertTrue(edit.contains("<option value=\"published\" selected>On the site</option>"), edit);
        assertTrue(edit.contains("<option value=\"draft\">In progress</option>"), edit);
        assertTrue(edit.contains("<option value=\"archived\">archived</option>"), edit);
    }

    @Test
    void testTheLabelsOfAnEnumGoByItsConstants() {
        var options = new CrudEntityOptions<TestCrudEntity.Scheduled>()
            .valueLabels("day", Map.of("MONDAY", "Start of the week"))
            .valueLabels("mood", Map.of("CALM", "Calm and steady"));
        var entity = new CrudEntity<>(TestCrudEntity.Scheduled.class, options);
        var instance = new TestCrudEntity.Scheduled();
        instance.setDay(java.time.DayOfWeek.MONDAY);
        instance.setMood(TestCrudEntity.Mood.CALM);
        assertEquals("Start of the week", entity.displayedValue(instance, "day", CrudTexts.english()));
        // a format writes the constant differently, the label still goes by
        // the constant itself
        assertEquals("Calm and steady", entity.displayedValue(instance, "mood", CrudTexts.english()));

        var fields = new CrudFormBuilder(entity, TemplateFactory.HTML.get("crud.fields"), false).generateFields(instance);
        assertTrue(fields.contains("<option value=\"MONDAY\" selected>Start of the week</option>"), fields);
    }

    @Test
    void testLabelsForValuesThatCantBeHeldAreRefused() {
        assertThrows(UnknownPropertyException.class, () -> new CrudEntity<>(CrudArticle.class,
            new CrudEntityOptions<CrudArticle>().valueLabels("nosuch", Map.of("a", "A"))));
        var free = assertThrows(InvalidValueLabelsException.class, () -> new CrudEntity<>(CrudArticle.class,
            new CrudEntityOptions<CrudArticle>().valueLabels("title", Map.of("a", "A"))));
        assertNull(free.getValue());
        var unknown = assertThrows(InvalidValueLabelsException.class, () -> new CrudEntity<>(CrudArticle.class,
            new CrudEntityOptions<CrudArticle>().valueLabels("status", Map.of("retracted", "Retracted"))));
        assertEquals("retracted", unknown.getValue());
        assertThrows(InvalidValueLabelsException.class, () -> new CrudEntity<>(TestCrudEntity.Scheduled.class,
            new CrudEntityOptions<TestCrudEntity.Scheduled>().valueLabels("day", Map.of("Monday", "Monday"))));
        assertThrows(IllegalArgumentException.class, () -> new CrudEntityOptions<CrudArticle>().valueLabels("status", Map.of("draft", " ")));
    }

    @Test
    void testTheHeadCanBeWrittenForEachRequest() {
        var conversation = admin(admin -> admin
            .head("<meta name=\"fixed\" content=\"yes\">")
            .head(c -> "<meta name=\"asked\" content=\"" + c.header("X-Who") + "\">")
            .entity(CrudArticle.class));
        var page = conversation.doRequest("/admin/", new MockRequest().header("X-Who", "erin")).getText();
        assertTrue(page.contains("<meta name=\"fixed\" content=\"yes\">\n<meta name=\"asked\" content=\"erin\">"), page);
    }

    public static class Assigned extends rife.validation.MetaData {
        private int id_ = -1;
        private String title_ = null;
        private java.util.List<String> labels_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("labels").notNull(true));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setLabels(java.util.List<String> labels) { labels_ = labels; }
        public java.util.List<String> getLabels() { return labels_; }
    }

    @Test
    void testAnEntityThatIsntAddedToNeedsNoFieldForWhatAnAdditionRequires() {
        // the labels can't be entered, so an addition could never provide them
        assertThrows(rife.crud.exceptions.MandatoryPropertyWithoutFieldException.class,
            () -> new CrudEntity<>(Assigned.class, new CrudEntityOptions<>()));
        // which doesn't matter when nothing is added
        assertDoesNotThrow(() -> new CrudEntity<>(Assigned.class, new CrudEntityOptions<Assigned>().addable(false)));
        assertDoesNotThrow(() -> new CrudEntity<>(Assigned.class, new CrudEntityOptions<Assigned>().readOnly()));
    }

    public enum Stage {
        DRAFT("Draft"), DONE("Done");

        private final String text_;

        Stage(String text) { text_ = text; }

        public String toString() { return text_; }
    }

    public static class Leveled extends rife.validation.MetaData {
        private int id_ = -1;
        private int level_ = 1000;
        private Stage stage_ = Stage.DRAFT;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("level").inList("1000", "2000").format(new java.text.DecimalFormat("#,##0")));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setLevel(int level) { level_ = level; }
        public int getLevel() { return level_; }
        public void setStage(Stage stage) { stage_ = stage; }
        public Stage getStage() { return stage_; }
    }

    @Test
    void testALabelGoesByTheValueHoweverItIsWritten() {
        var entity = new CrudEntity<>(Leveled.class, new CrudEntityOptions<Leveled>()
            .valueLabels("level", Map.of("1000", "Low"))
            .valueLabels("stage", Map.of("DRAFT", "Being written")));
        var instance = new Leveled();

        // a format writes the value differently, and an enum constant can
        // have a text of its own
        assertEquals("Low", entity.displayedValue(instance, "level", CrudTexts.english()));
        assertEquals("Being written", entity.displayedValue(instance, "stage", CrudTexts.english()));

        var fields = new CrudFormBuilder(entity, TemplateFactory.HTML.get("crud.fields"), false).generateFields(instance);
        assertTrue(fields.contains(">Low</option>"), fields);
        assertTrue(fields.contains(">Being written</option>"), fields);
    }

    @Test
    void testAChangeMadeMeanwhileIsHintedByItsLabel() {
        var article = addArticle("Hinted", "draft", 0);
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .valueLabels("status", Map.of("draft", "In progress", "published", "On the site"))));
        var edit = conversation.doRequest("/admin/crudArticle/edit/" + article).getText();
        var baseline = java.util.regex.Pattern.compile("name=\"crudBaseline\" value=\"([0-9a-f]+)\"").matcher(edit);
        assertTrue(baseline.find(), edit);

        var stored = articles_.restore(article);
        stored.setStatus("published");
        articles_.save(stored);

        var conflicted = conversation.doRequest("/admin/crudArticle/edit/" + article, post()
            .parameter("crudBaseline", baseline.group(1))
            .parameter("title", "Hinted")
            .parameter("status", "draft")).getText();
        assertTrue(conflicted.contains("Now stored: On the site"), conflicted);
    }

    @Test
    void testAnUnorderedDeletionDecidesAgainInItsTransaction() {
        var subscriber = addSubscriber("kept@example.com");
        // the page's own check accepts and the one in the transaction refuses,
        // the way a change that lands in between would make it
        var asked = new AtomicInteger();
        var conversation = admin(admin -> admin
            .entity(CrudSubscriber.class, e -> e
                .slug("subscribers")
                .deletable((c, s) -> c.method() != RequestMethod.POST || asked.incrementAndGet() < 2)));
        conversation.doRequest("/admin/subscribers/delete/" + subscriber, post());
        assertEquals(2, asked.get());
        assertNotNull(subscribers_.restore(subscriber));
        assertTrue(conversation.doRequest("/admin/subscribers").getText().contains("CrudSubscriber &quot;kept@example.com&quot; can't be deleted."));
    }

    @Test
    void testAnUnorderedActionDecidesAgainOnWhatIsStoredThen() {
        var subscriber = addSubscriber("kept@example.com");
        var asked = new AtomicInteger();
        var handled = new java.util.ArrayList<String>();
        var conversation = admin(admin -> admin
            .entity(CrudSubscriber.class, e -> e
                .slug("subscribers")
                .action("greet", "Greet", (c, s) -> {
                    handled.add(s.getName());
                    return "Greeted.";
                }, a -> a.visibleWhen((c, s) -> c.method() != RequestMethod.POST || asked.incrementAndGet() < 4))));

        // the handler gets the row as it's stored once its transaction runs
        var stored = subscribers_.restore(subscriber);
        stored.setName("Stored");
        subscribers_.save(stored);
        conversation.doRequest("/admin/subscribers/action/greet/" + subscriber, post());
        assertEquals(java.util.List.of("Stored"), handled);
        assertEquals(2, asked.get());

        // and it isn't performed when the second look refuses it
        conversation.doRequest("/admin/subscribers/action/greet/" + subscriber, post());
        assertEquals(4, asked.get());
        assertEquals(1, handled.size());
        assertTrue(conversation.doRequest("/admin/subscribers").getText().contains("doesn't apply to CrudSubscriber &quot;kept@example.com&quot;."));
    }

    private static java.util.List<String> warningsOf(rife.engine.Site site) {
        var logger = java.util.logging.Logger.getLogger("rife.crud");
        var warnings = new java.util.ArrayList<String>();
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord record) {
                if (record.getLevel() == java.util.logging.Level.WARNING) {
                    warnings.add(record.getMessage());
                }
            }
            public void flush() {}
            public void close() {}
        };
        logger.addHandler(handler);
        try {
            new rife.test.MockConversation(site);
        } finally {
            logger.removeHandler(handler);
        }
        return warnings;
    }

    @Test
    void testAnAdministrationWithoutCsrfProtectionIsReported() {
        var unprotected = warningsOf(new rife.engine.Site() {
            public void setup() {
                group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class));
            }
        });
        assertEquals(1, unprotected.size(), unprotected.toString());
        assertTrue(unprotected.get(0).contains("CsrfProtected"));

        // the protection can be on any router that the administration is
        // grouped in
        assertEquals(java.util.List.of(), warningsOf(new rife.engine.Site() {
            public void setup() {
                before(new rife.engine.elements.CsrfProtected());
                group(new rife.engine.Router() {
                    public void setup() {
                        group("/admin", new CrudAdmin(datasource_).entity(CrudArticle.class));
                    }
                });
            }
        }));
    }

    @Test
    void testAnEmptyOverviewSaysWhy() {
        var hidden = admin(admin -> admin.entity(CrudArticle.class, e -> e.role("editor"))).doRequest("/admin/").getText();
        assertTrue(hidden.contains("nothing here for you to manage"), hidden);
        assertFalse(hidden.contains("crud-cards"), hidden);

        var shown = admin(admin -> admin.entity(CrudArticle.class)).doRequest("/admin/").getText();
        assertFalse(shown.contains("nothing here for you to manage"), shown);
        assertTrue(shown.contains("crud-cards"), shown);
    }

    @Test
    void testAMessageNamesTheInstanceItIsAbout() {
        // markup has no text to name a row by
        var conversation = admin(admin -> admin.entity(CrudArticle.class, e -> e
            .column("status", (c, a, v) -> CrudCell.html("<i>" + v + "</i>"))
            .action("skip", "Skip", (c, a) -> null, a -> a.visibleWhen((c, a2) -> false))));
        var named = addArticle("Named one", "draft", 0);
        conversation.doRequest("/admin/crudArticle/action/skip/" + named, post());
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("The 'Skip' action doesn't apply to CrudArticle &quot;Named one&quot;."), browse);

        conversation.doRequest("/admin/crudArticle/delete/" + named, post());
        browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("CrudArticle &quot;Named one&quot; has been deleted."), browse);

        // an instance that shows no text is named by its identifier
        var unnamed = addArticle(" ", "draft", 0);
        conversation.doRequest("/admin/crudArticle/delete/" + unnamed, post());
        browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("CrudArticle " + unnamed + " has been deleted."), browse);
    }

    @Test
    void testTheMoveButtonsAreBigEnoughToTapOnAPhone() {
        var conversation = admin(admin -> admin.entity(CrudArticle.class));
        var page = conversation.doRequest("/admin/").getText();
        var link = java.util.regex.Pattern.compile("href=\"([^\"]*/style-[^\"]*)\"").matcher(page);
        assertTrue(link.find(), page);
        var styles = conversation.doRequest(link.group(1)).getText();
        var phone = styles.substring(styles.indexOf("@media (max-width: 34rem)"));
        assertTrue(phone.contains(".crud-move button {"), phone);
        assertTrue(phone.contains("min-height: 2.75rem"), phone);
    }

    @Test
    void testAnUnorderedDeletionAsksItsHooksAboutTheRowAsItIsThen() {
        var subscriber = addSubscriber("kept@example.com");
        var seenBefore = new java.util.ArrayList<String>();
        var seenAfter = new java.util.ArrayList<String>();
        var conversation = admin(admin -> admin
            .entity(CrudSubscriber.class, e -> e
                .slug("subscribers")
                // somebody renames it between the page's own check and the
                // transaction of the deletion
                .deletable((c, s) -> {
                    if (c.method() == RequestMethod.POST && !"Renamed".equals(s.getName())) {
                        var stored = subscribers_.restore(s.getId());
                        stored.setName("Renamed");
                        subscribers_.save(stored);
                    }
                    return true;
                })
                .beforeDelete((c, s) -> {
                    seenBefore.add(s.getName());
                    return null;
                })
                .afterDelete((c, s) -> seenAfter.add(s.getName()))));
        conversation.doRequest("/admin/subscribers/delete/" + subscriber, post());
        assertEquals(java.util.List.of("Renamed"), seenBefore);
        assertEquals(java.util.List.of("Renamed"), seenAfter);
        assertNull(subscribers_.restore(subscriber));
    }

    @Test
    void testAnInstanceThatStaysWhereItIsCantBeMovedOrPassed() {
        var first = addArticle("First", "draft", 0);
        var pinned = addArticle("Pinned", "draft", 1);
        var third = addArticle("Third", "draft", 2);
        var fourth = addArticle("Fourth", "draft", 3);
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class, e -> e
                .pageSize(2)
                .movable((c, a) -> !"Pinned".equals(a.getTitle()))));

        // nothing is offered that would move it, or move another past it
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertFalse(browse.contains("/move/" + pinned + "/"), browse);
        assertFalse(browse.contains("/move/" + first + "/down"), browse);
        // also across the edge of a page
        var second_page = conversation.doRequest("/admin/crudArticle?crudOffset=2").getText();
        assertFalse(second_page.contains("/move/" + third + "/up"), second_page);
        assertTrue(second_page.contains("/move/" + third + "/down"), second_page);
        assertTrue(second_page.contains("/move/" + fourth + "/up"), second_page);

        // and the moves themselves are refused
        conversation.doRequest("/admin/crudArticle/move/" + pinned + "/down", post());
        assertTrue(conversation.doRequest("/admin/crudArticle").getText().contains("CrudArticle &quot;Pinned&quot; stays where it is."));
        conversation.doRequest("/admin/crudArticle/move/" + third + "/up", post());
        var passed = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(passed.contains("CrudArticle &quot;Pinned&quot; stays where it is, so CrudArticle &quot;Third&quot; can't be moved past it."), passed);
        assertEquals(1, articles_.restore(pinned).getOrdinal());
        assertEquals(2, articles_.restore(third).getOrdinal());

        // while the others still move
        conversation.doRequest("/admin/crudArticle/move/" + fourth + "/up", post());
        assertEquals(2, articles_.restore(fourth).getOrdinal());
    }

    @Test
    void testALinkToARouteFollowsItsUrl() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                var elsewhere = get("/elsewhere", c -> c.print("elsewhere"));
                group("/admin", new CrudAdmin(datasource_)
                    .link("Elsewhere", elsewhere)
                    .entity(CrudArticle.class));
            }
        });
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("href=\"http://localhost/elsewhere\""), browse);
    }
}
