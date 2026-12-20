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
import rife.engine.Route;
import rife.engine.Site;
import rife.test.MockConversation;
import rifetestmodels.CrudArticle;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudTemplates {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudArticle> articles_;

    @BeforeEach
    void setup() {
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
        articles_.remove();
    }

    // a route of the site that the templates link to
    public static class Styled extends Site {
        private final CrudAdmin admin_;
        public Route styles;

        Styled(CrudAdmin admin) {
            admin_ = admin;
        }

        public void setup() {
            styles = get("/styles.css", c -> c.print("body {}"));
            group("/admin", admin_);
        }
    }

    private MockConversation admin(Consumer<CrudAdmin> configuration) {
        var admin = new CrudAdmin(datasource_);
        configuration.accept(admin);
        return new MockConversation(new Styled(admin));
    }

    private int addArticle(String title, boolean featured) {
        var article = new CrudArticle();
        article.setTitle(title);
        article.setFeatured(featured);
        return articles_.save(article);
    }

    @Test
    void testACellIsWrittenFromATemplate() {
        addArticle("<Tom & Jerry>", true);
        addArticle("Plain", false);
        var conversation = admin(admin -> admin.entity(CrudArticle.class, e -> e
            .column("title", (c, article, value) -> {
                var t = c.template("crud_templated");
                t.setValueEncoded("name", value);
                if (article.isFeatured()) {
                    t.setBlock("extra", "extra:present");
                }
                return CrudCell.html(t, value);
            })));
        var browse = conversation.doRequest("/admin/crudArticle").getText();
        assertTrue(browse.contains("<div class=\"crud-cell-html\"><a class=\"templated\" href=\"http://localhost/styles.css\">&lt;Tom &amp; Jerry&gt;</a> <em>extra</em></div>"), browse);
        assertTrue(browse.contains("<div class=\"crud-cell-html\"><a class=\"templated\" href=\"http://localhost/styles.css\">Plain</a></div>"), browse);
        // the text that it reads as names its row
        assertTrue(browse.contains("Edit<span class=\"crud-hidden\"> &lt;Tom &amp; Jerry&gt;</span>"), browse);
    }

    @Test
    void testAPageIsWrittenFromATemplate() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class)
            .page("styled", "Styled", (c, page) -> {
                var t = c.template("crud_templated");
                t.setValueEncoded("name", "<b>");
                page.content(t);
                // values set once the content was given still count
                t.setBlock("extra", "extra:present");
            }));
        var styled = conversation.doRequest("/admin/styled").getText();
        assertTrue(styled.contains("<a class=\"templated\" href=\"http://localhost/styles.css\">&lt;b&gt;</a> <em>extra</em>"), styled);

        // markup that's given afterwards replaces it, and the other way round
        var replaced = admin(admin -> admin
            .entity(CrudArticle.class)
            .page("styled", "Styled", (c, page) -> page.content(c.template("crud_templated")).content("<p>plain</p>")))
            .doRequest("/admin/styled").getText();
        assertTrue(replaced.contains("<p>plain</p>"), replaced);
        assertFalse(replaced.contains("templated"), replaced);
        var templated = admin(admin -> admin
            .entity(CrudArticle.class)
            .page("styled", "Styled", (c, page) -> {
                var t = c.template("crud_templated");
                t.setValue("name", "again");
                page.content("<p>plain</p>").content(t);
            }))
            .doRequest("/admin/styled").getText();
        assertTrue(templated.contains(">again</a>"), templated);
        assertFalse(templated.contains("<p>plain</p>"), templated);
    }

    @Test
    void testTheHeadIsWrittenFromATemplate() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class)
            .headTemplate(c -> c.template("crud_templated_head"))
            .headTemplate(c -> null));
        var overview = conversation.doRequest("/admin/").getText();
        assertTrue(overview.contains("<link rel=\"stylesheet\" href=\"http://localhost/styles.css\">"), overview);
        assertThrows(IllegalArgumentException.class, () -> new CrudAdmin(datasource_).headTemplate(null));
    }

    @Test
    void testTheOverviewIsWrittenFromTemplates() {
        var conversation = admin(admin -> admin
            .entity(CrudArticle.class)
            .dashboardTemplate(c -> {
                var t = c.template("crud_templated");
                t.setValueEncoded("name", "before & after");
                return t;
            })
            .dashboardTemplate(c -> null)
            .dashboardAfterTemplate(c -> {
                var t = c.template("crud_templated");
                t.setValue("name", "below");
                t.setBlock("extra", "extra:present");
                return t;
            })
            .dashboardAfterTemplate(c -> null));
        var overview = conversation.doRequest("/admin/").getText();
        var above = overview.indexOf("<a class=\"templated\" href=\"http://localhost/styles.css\">before &amp; after</a>");
        var below = overview.indexOf("<a class=\"templated\" href=\"http://localhost/styles.css\">below</a> <em>extra</em>");
        assertTrue(above >= 0, overview);
        assertTrue(below > above, overview);
        assertThrows(IllegalArgumentException.class, () -> new CrudAdmin(datasource_).dashboardTemplate(null));
        assertThrows(IllegalArgumentException.class, () -> new CrudAdmin(datasource_).dashboardAfterTemplate(null));
    }
}
