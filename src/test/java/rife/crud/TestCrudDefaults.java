/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.cmf.dam.ContentQueryManager;
import rife.cmf.dam.contentmanagers.DatabaseContentFactory;
import rife.crud.exceptions.UndisplayablePropertyException;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.template.TemplateFactory;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;
import rifetestmodels.CrudBanner;
import rifetestmodels.CrudDated;

import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises what the administration makes of a bean that says little about
 * its properties.
 */
public class TestCrudDefaults {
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

    private static GenericQueryManager<CrudDated> installDated(Datasource datasource) {
        var manager = GenericQueryManagerFactory.instance(datasource, CrudDated.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        return manager;
    }

    private static CrudDated dated(String category, int priority) {
        var dated = new CrudDated();
        dated.setCategory(category);
        dated.setPriority(priority);
        return dated;
    }

    public static class Texts extends MetaData {
        private int id_ = -1;
        private String plain_ = "plain";
        private String brief_ = "one\ntwo";
        private String line_ = "line";
        private String site_ = null;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("brief").maxLength(20));
            addConstraint(new ConstrainedProperty("line").maxLength(20));
            addConstraint(new ConstrainedProperty("site").url(true));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setPlain(String plain) { plain_ = plain; }
        public String getPlain() { return plain_; }
        public void setBrief(String brief) { brief_ = brief; }
        public String getBrief() { return brief_; }
        public void setLine(String line) { line_ = line; }
        public String getLine() { return line_; }
        public void setSite(String site) { site_ = site; }
        public String getSite() { return site_; }
    }

    @Test
    void testATextThatCanHaveLinesKeepsThem() {
        var fields = new CrudFormBuilder(new CrudEntity<>(Texts.class, new CrudEntityOptions<>()), TemplateFactory.HTML.get("crud.fields"), false)
            .generateFields(new Texts());
        assertTrue(Pattern.compile("<textarea[^>]*name=\"plain\"").matcher(fields).find(), fields);
        assertTrue(Pattern.compile("<textarea[^>]*name=\"brief\"[^>]*maxlength=\"20\"[^>]*>\\s*one\ntwo</textarea>").matcher(fields).find(), fields);
        assertTrue(fields.contains("name=\"line\" type=\"text\""), fields);
        assertTrue(fields.contains("name=\"site\" type=\"url\""), fields);
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testADayIsEnteredThroughTheDateControl(Datasource datasource) {
        var manager = installDated(datasource);
        try {
            var conversation = conversation(new CrudAdmin(datasource).entity(CrudDated.class));
            assertEquals(302, conversation.doRequest("/admin/crudDated/add", post()
                .parameter("category", "a").parameter("priority", "1").parameter("heldOn", "2026-12-22")).getStatus());
            var stored = manager.restore().get(0);
            assertEquals(LocalDate.of(2026, 12, 22), stored.getHeldOn());

            var edit = conversation.doRequest("/admin/crudDated/edit/" + stored.getId()).getText();
            assertTrue(edit.contains("name=\"heldOn\" type=\"date\" value=\"2026-12-22\""), edit);

            // the exact form that RIFE writes a date in is still read
            assertEquals(302, conversation.doRequest("/admin/crudDated/edit/" + stored.getId(), post()
                .parameter("category", "a").parameter("priority", "1").parameter("heldOn", "2026-12-23 00:00")).getStatus());
            assertEquals(LocalDate.of(2026, 12, 23), manager.restore(stored.getId()).getHeldOn());

            var wrong = conversation.doRequest("/admin/crudDated/edit/" + stored.getId(), post()
                .parameter("category", "a").parameter("priority", "1").parameter("heldOn", "tomorrow")).getText();
            assertTrue(wrong.contains("Held On has to be a date."), wrong);

            var conflict = conversation.doRequest("/admin/crudDated/edit/" + stored.getId(), post()
                .parameter("category", "a").parameter("priority", "1").parameter("heldOn", "2026-12-25").parameter("crudBaseline", "old")).getText();
            assertTrue(conflict.contains("Now stored: 2026-12-23"), conflict);

            conversation.doRequest("/admin/crudDated/edit/" + stored.getId(), post()
                .parameter("category", "a").parameter("priority", "1").parameter("heldOn", ""));
            assertNull(manager.restore(stored.getId()).getHeldOn());
        } finally {
            manager.remove();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testTheListOpensInTheDefaultOrderOfTheBean(Datasource datasource) {
        var manager = installDated(datasource);
        try {
            var b = manager.save(dated("b", 1));
            var a_low = manager.save(dated("a", 1));
            var a_high = manager.save(dated("a", 9));
            var b_high = manager.save(dated("b", 5));

            var conversation = conversation(new CrudAdmin(datasource).entity(CrudDated.class));
            assertEquals(List.of(a_high, a_low, b_high, b), rows(conversation.doRequest("/admin/crudDated").getText()));
            // a header sorts by its own column only
            assertEquals(List.of(b, a_low, b_high, a_high), rows(conversation.doRequest("/admin/crudDated?crudSort=priority").getText()));

            var chosen = conversation(new CrudAdmin(datasource).entity(CrudDated.class, e -> e.sortBy("priority")));
            assertEquals(List.of(b, a_low, b_high, a_high), rows(chosen.doRequest("/admin/crudDated").getText()));

            // the last of the ties on both columns
            var paged = conversation(new CrudAdmin(datasource).entity(CrudDated.class, e -> e.pageSize(1)));
            var added = paged.doRequest("/admin/crudDated/add", post().parameter("category", "b").parameter("priority", "5")).getHeader("Location");
            assertTrue(added.contains("/admin/crudDated?crudOffset=3#crud-row-"), added);
        } finally {
            manager.remove();
        }
    }

    public static class Silent extends CrudDated {
        public boolean validate() {
            super.validate();
            return false;
        }

        public boolean validate(rife.validation.ValidationContext context) {
            super.validate(context);
            return false;
        }
    }

    @Test
    void testAnEditThatIsRefusedWithoutAnErrorIsntSaved() {
        var datasource = TestDatasources.H2;
        var manager = GenericQueryManagerFactory.instance(datasource, Silent.class);
        try {
            manager.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        manager.install();
        try {
            var silent = new Silent();
            silent.setCategory("kept");
            var id = manager.save(silent);
            conversation(new CrudAdmin(datasource).entity(Silent.class, e -> e.slug("silent")))
                .doRequest("/admin/silent/edit/" + id, post().parameter("category", "changed").parameter("priority", "1"));
            assertEquals("kept", manager.restore(id).getCategory());
        } finally {
            manager.remove();
        }
    }

    public static class Limited extends MetaData {
        private int id_ = -1;
        private java.time.LocalDate day_ = null;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("day").minDate(rife.tools.Convert.toDate(java.time.LocalDate.of(2026, 1, 1))));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setDay(java.time.LocalDate day) { day_ = day; }
        public java.time.LocalDate getDay() { return day_; }
    }

    @Test
    void testTheLimitOfADayIsWrittenAsADay() {
        var refused = conversation(new CrudAdmin(TestDatasources.H2).entity(Limited.class))
            .doRequest("/admin/limited/add", post().parameter("day", "2025-12-31")).getText();
        assertTrue(refused.contains("Day has to be on or after 2026-01-01."), refused);
    }

    private static List<Integer> rows(String page) {
        return Pattern.compile("id=\"crud-row-(\\d+)\"").matcher(page).results().map(row -> Integer.valueOf(row.group(1))).toList();
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testContentIsReportedKeptByAnEditAndDeletedWithItsRow(Datasource datasource) {
        var contents = DatabaseContentFactory.instance(datasource);
        var banners = new ContentQueryManager<>(datasource, CrudBanner.class);
        try {
            banners.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        banners.install();
        try {
            // without the framework there's no content to delete
            var bare = new CrudBanner();
            bare.setTitle("Bare");
            var bare_id = GenericQueryManagerFactory.instance(datasource, CrudBanner.class).save(bare);
            var admin = new CrudAdmin(datasource).entity(CrudBanner.class, e -> e.addable(false));
            var conversation = conversation(admin);
            conversation.doRequest("/admin/crudBanner/delete/" + bare_id, post());
            assertEquals(0, banners.count());

            contents.install();
            var ids = new int[2];
            for (var i = 0; i < 2; ++i) {
                var banner = new CrudBanner();
                banner.setTitle("Sale " + i);
                banner.setHtml("<p>Sale " + i + "</p>");
                ids[i] = banners.save(banner);
            }

            assertTrue(admin.getEntities().get(0).getUndisplayableProperties().get("html").contains("content management framework"));
            assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource).entity(CrudBanner.class, e -> e.addable(false).details("html")));

            assertEquals(302, conversation.doRequest("/admin/crudBanner/edit/" + ids[0], post().parameter("title", "Changed")).getStatus());
            assertEquals("Changed", banners.restore(ids[0]).getTitle());
            assertEquals("<p>Sale 0</p>", banners.restore(ids[0]).getHtml());

            conversation.doRequest("/admin/crudBanner/delete/" + ids[0], post());
            assertFalse(banners.hasContent(ids[0], "html"));
            assertTrue(banners.hasContent(ids[1], "html"));

            // a table of its own can share its content path with another one
            var tabled = conversation(new CrudAdmin(datasource).entity(CrudBanner.class, e -> e.addable(false).table("CrudBanner")));
            tabled.doRequest("/admin/crudBanner/delete/" + ids[1], post());
            assertEquals(0, banners.count());
            assertTrue(banners.hasContent(ids[1], "html"));
        } finally {
            banners.remove();
            try {
                contents.remove();
            } catch (Exception e) {
                // it was never installed
            }
        }
    }

    public static class Download extends MetaData {
        private int id_ = -1;
        private byte[] data_ = null;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("data").mimeType(rife.cmf.MimeType.RAW));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setData(byte[] data) { data_ = data; }
        public byte[] getData() { return data_; }
    }

    @Test
    void testARowIsOnlyDeletedTogetherWithItsContent() {
        var datasource = TestDatasources.H2;
        var contents = DatabaseContentFactory.instance(datasource);
        var downloads = new ContentQueryManager<>(datasource, Download.class);
        downloads.install();
        contents.install();
        try {
            var ids = new int[2];
            for (var i = 0; i < 2; ++i) {
                var download = new Download();
                download.setData(new byte[i]);
                ids[i] = downloads.save(download);
            }
            var conversation = conversation(new CrudAdmin(datasource).entity(Download.class, e -> e.addable(false)));
            assertEquals(302, conversation.doRequest("/admin/download/delete/" + ids[0], post()).getStatus());
            assertNull(downloads.restore(ids[0]));
            assertFalse(downloads.hasContent(ids[0], "data"));

            // the framework refuses to delete content whose data is gone
            var info = contents.getContentInfo(downloads.buildCmfPath(ids[1], "data"));
            rife.cmf.dam.contentstores.DatabaseRawStoreFactory.instance(datasource).deleteContentData(info.getContentId());
            assertEquals(302, conversation.doRequest("/admin/download/delete/" + ids[1], post()).getStatus());
            var list = conversation.doRequest("/admin/download").getText();
            assertTrue(list.contains("crud-flash-warn"), list);
            assertEquals(1, downloads.count());
        } finally {
            contents.remove();
            downloads.remove();
        }
    }
}
