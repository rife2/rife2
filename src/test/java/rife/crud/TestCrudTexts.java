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
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudArticle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.Properties;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudTexts {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudArticle> articles_;

    private Locale defaultLocale_;

    @BeforeEach
    void setup() {
        // a language without a file falls back to the default one first
        defaultLocale_ = Locale.getDefault();
        Locale.setDefault(Locale.ENGLISH);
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
        Locale.setDefault(defaultLocale_);
        articles_.remove();
    }

    private MockConversation admin(Consumer<CrudAdmin> setup) {
        var admin = new CrudAdmin(datasource_);
        admin.entity(CrudArticle.class, e -> e.label("Article"));
        setup.accept(admin);
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    private void addArticle(String title) {
        var article = new CrudArticle();
        article.setTitle(title);
        article.setStatus("draft");
        article.setFeatured(true);
        articles_.save(article);
    }

    @Test
    void testATextOfTheApplicationTakesThePlaceOfItsOwn() {
        var conversation = admin(admin -> admin.texts("rife.crud.texts.AdminTexts"));

        var empty = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(empty.contains("<p>Nothing to see.</p>"), empty);
        assertTrue(empty.contains(">Add the first one</a>"), empty);
        assertTrue(empty.contains("<title>Articles &middot; Back office</title>"), empty);

        var refused = conversation.doRequest("/admin/crudArticle/add", new MockRequest().method(rife.engine.RequestMethod.POST)
            .parameter("title", "").parameter("status", "draft")).getText();
        assertTrue(refused.contains("Title can't be left empty."), refused);
    }

    @Test
    void testTheLanguageOfARequestChoosesItsTexts() {
        addArticle("Bonjour");
        var conversation = admin(admin -> admin
            .texts("rife.crud.texts.AdminTexts")
            .locale(c -> "fr".equals(c.parameter("lang")) ? Locale.FRENCH : null));

        var french = conversation.doRequest("/admin/crudArticle?lang=fr").getText();
        // from the template, from the code, a value and the bundle of the
        // application without a language
        assertTrue(french.contains(" aria-label=\"Edit Bonjour\">Modifier</a>"), french);
        assertTrue(french.contains(">Ajouter Article</a>"), french);
        assertTrue(french.contains(">Oui</span>"), french);
        assertTrue(french.contains(">Sommaire</button>"), french);
        assertTrue(french.contains("<title>Back office : Articles</title>"), french);
        assertTrue(french.contains(" aria-label=\"Delete Bonjour\">Delete</a>"), french);

        // the fields of a form are blocks of a template of their own
        var form = conversation.doRequest("/admin/crudArticle/add?lang=fr").getText();
        assertTrue(form.contains("<abbr title=\"obligatoire\">*</abbr>"), form);

        var english = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(english.contains(" aria-label=\"Edit Bonjour\">Edit</a>"), english);
        assertTrue(english.contains(">Add Article</a>"), english);
        assertTrue(english.contains(">Yes</span>"), english);
        assertTrue(english.contains(">Menu</button>"), english);
    }

    @Test
    void testEveryTextIsEncodedAndFormatted() {
        addArticle("Gone");
        var conversation = admin(admin -> admin.texts("rife.crud.texts.Marked"));
        var page = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(page.contains("aria-label=\"Menu &quot;main&quot; &lt;b&gt; &amp;\""), page);
        assertTrue(page.contains(">Menu &quot;main&quot; &lt;b&gt; &amp;</button>"), page);
        var id = articles_.restore().get(0).getId();
        var delete = conversation.doRequest("/admin/crudArticle/delete/" + id).getText();
        assertTrue(delete.contains("<p class=\"crud-warning\">It's gone for good.</p>"), delete);
    }

    @Test
    void testThePageSaysTheLanguageOfItsTexts() {
        var conversation = admin(admin -> admin
            .texts("rife.crud.texts.AdminTexts")
            .locale(c -> c.parameter("lang") == null ? null : Locale.forLanguageTag(c.parameter("lang"))));
        assertTrue(conversation.doRequest("/admin/crudArticle?lang=fr").getText().contains("<html lang=\"fr\" dir=\"ltr\">"));
        assertTrue(conversation.doRequest("/admin/crudArticle?lang=pt-BR").getText().contains("<html lang=\"pt-BR\" dir=\"ltr\">"));
        // the texts of the application without a language are in the default one
        assertTrue(conversation.doRequest("/admin/crudArticle?lang=de").getText().contains("<html lang=\"en\" dir=\"ltr\">"));
        var english = admin(admin -> admin.locale(c -> Locale.FRENCH));
        assertTrue(english.doRequest("/admin/crudArticle").getText().contains("<html lang=\"en\" dir=\"ltr\">"));
    }

    @Test
    void testANumberIsWrittenTheWayItsTextsLanguageWritesIt() {
        var german = new CrudTexts(Locale.GERMAN, java.util.List.of());
        assertEquals("1.5 kB", CrudEntity.fileSize(1500, german));
        assertEquals(Locale.ENGLISH, german.localeOf("crud.size.kB"));
        var french = new CrudTexts(Locale.FRENCH, java.util.List.of("rife.crud.texts.AdminTexts"));
        assertEquals("1,5 ko", CrudEntity.fileSize(1500, french));
        assertEquals(Locale.FRENCH, french.localeOf("crud.size.kB"));
        var reworded = new CrudTexts(Locale.FRENCH, java.util.List.of("rife.crud.texts.Reworded"));
        assertEquals(Locale.ENGLISH, reworded.localeOf("crud.size.kB"));
        assertEquals("1.5 kB", CrudEntity.fileSize(1500, reworded));
        assertEquals("Articles matching 'x' (Status: Draft): 1234", french.get("crud.browse.countMatchingFiltered", "Articles", 1234, "x", "Status: Draft"));
    }

    @Test
    void testATitleIsGivenToATemplateWithoutTheAdministrationsTitle() {
        var template = rife.template.TemplateFactory.HTML.get("crud_titled");
        new CrudDashboard(new CrudAdmin(datasource_)).pageTitle(null, template, "Mine & yours");
        assertEquals("<title>Mine &amp; yours</title>\n", template.getContent());
    }

    @Test
    void testTheFirstBundleThatWasAddedWins() {
        assertTrue(admin(admin -> admin.texts("rife.crud.texts.First").texts("rife.crud.texts.AdminTexts"))
            .doRequest("/admin/crudArticle").getText().contains("First office"));
        assertTrue(admin(admin -> admin.texts("rife.crud.texts.AdminTexts").texts("rife.crud.texts.First"))
            .doRequest("/admin/crudArticle").getText().contains("Back office"));
    }

    @Test
    void testALabelCanBeWrittenInLowercaseInsideATranslation() {
        var conversation = admin(admin -> admin
            .texts("rife.crud.texts.AdminTexts")
            .locale(c -> Locale.FRENCH));
        var add = conversation.doRequest("/admin/crudArticle/add").getText();
        assertTrue(add.contains("<h1>Ajouter un article</h1>"), add);
        addArticle("Bonjour");
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("placeholder=\"Rechercher des articles\""), browse);
        var id = articles_.restore().get(0).getId();
        var edit = conversation.doRequest("/admin/crudArticle/edit/" + id).getText();
        assertTrue(edit.contains("<h1>Edit article &laquo; Bonjour &raquo;</h1>"), edit);
        assertTrue(edit.contains("<title>Back office : Edit article &laquo; Bonjour &raquo;</title>"), edit);
    }

    @Test
    void testThePageSaysWhichWayItsTextsAreRead() {
        var conversation = admin(admin -> admin
            .texts("rife.crud.texts.AdminTexts")
            .locale(c -> Locale.forLanguageTag(c.parameter("lang"))));
        assertTrue(conversation.doRequest("/admin/crudArticle?lang=ar").getText().contains("<html lang=\"ar\" dir=\"rtl\">"));
        assertTrue(conversation.doRequest("/admin/crudArticle?lang=fr").getText().contains("<html lang=\"fr\" dir=\"ltr\">"));
    }

    @Test
    void testABundleHasToExist() {
        var admin = new CrudAdmin(datasource_);
        assertThrows(IllegalArgumentException.class, () -> admin.texts("rife.crud.texts.Missing"));
        // also where the language of the server has a file
        Locale.setDefault(Locale.FRENCH);
        assertThrows(IllegalArgumentException.class, () -> admin.texts("rife.crud.texts.Baseless"));
        assertThrows(IllegalArgumentException.class, () -> admin.texts(null));
        assertThrows(IllegalArgumentException.class, () -> admin.texts(" "));
        assertThrows(IllegalArgumentException.class, () -> admin.locale(null));
    }

    private static Properties englishTexts() throws IOException {
        var texts = new Properties();
        try (var in = TestCrudTexts.class.getResourceAsStream("/" + CrudTexts.BUNDLE.replace('.', '/') + ".properties")) {
            texts.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
        }
        return texts;
    }

    @Test
    void testEveryTextIsWrittenTheWayItsRead() throws IOException {
        for (var entry : englishTexts().entrySet()) {
            var key = (String) entry.getKey();
            var text = (String) entry.getValue();
            // every text is formatted, so an apostrophe is written twice
            var formatted = new MessageFormat(text, Locale.ENGLISH).format(new Object[]{1, 2, 3, 4});
            assertFalse(formatted.contains("{"), key);
            assertFalse(text.replace("''", "").contains("'"), key);
            assertEquals(text.split("''", -1).length - 1, formatted.chars().filter(ch -> ch == '\'').count(), key);
        }
    }

    @Test
    void testEveryTextIsUsedAndEveryUsedTextExists() throws IOException {
        var keys = new TreeSet<String>();
        for (var key : englishTexts().keySet()) {
            keys.add((String) key);
        }

        var used = new TreeSet<String>();
        var sources = new StringBuilder();
        for (var dir : new String[]{"src/main/java/rife/crud", "src/main/resources/templates/crud"}) {
            try (var files = Files.list(Path.of(dir))) {
                for (var file : files.filter(Files::isRegularFile).toList()) {
                    sources.append(Files.readString(file));
                }
            }
        }
        var literal = Pattern.compile("(?:l10n:|\")(crud\\.[A-Za-z.]+)");
        var matcher = literal.matcher(sources);
        while (matcher.find()) {
            used.add(matcher.group(1));
        }
        // the names of the templates
        used.removeAll(java.util.Set.of("crud.page", "crud.fields", "crud.navigation"));
        // the parts that the code puts keys together from
        used.removeAll(java.util.Set.of("crud.error.", "crud.error.range"));
        for (var kind : new String[]{"number", "date", "time", "dateTime"}) {
            used.add("crud.error." + kind);
        }
        for (var bound : new String[]{"Between", "AtLeast", "AtMost"}) {
            used.add("crud.error.date" + bound);
            used.add("crud.error.range" + bound);
        }
        for (var done : new TreeSet<>(used)) {
            if (done.endsWith(".done")) {
                used.add(done + "FailedAfter");
            }
        }
        used.remove(CrudTexts.BUNDLE);
        used.removeIf(k -> k.startsWith("crud.exceptions"));

        var missing = new TreeSet<>(used);
        missing.removeAll(keys);
        assertEquals(new TreeSet<String>(), missing, "used without a text");

        var unused = new TreeSet<>(keys);
        unused.removeAll(used);
        assertEquals(new TreeSet<String>(), unused, "texts that nothing uses");
    }
}
