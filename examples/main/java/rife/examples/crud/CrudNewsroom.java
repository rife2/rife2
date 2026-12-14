/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import rife.authentication.credentialsmanagers.RoleUserAttributes;
import rife.authentication.elements.AuthConfig;
import rife.authentication.elements.Authenticated;
import rife.authentication.elements.Login;
import rife.authentication.elements.Logout;
import rife.authentication.sessionvalidators.MemorySessionValidator;
import rife.crud.CrudAdmin;
import rife.crud.CrudCell;
import rife.crud.exceptions.ActionRefusedException;
import rife.database.Datasource;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.Context;
import rife.engine.Route;
import rife.engine.Router;
import rife.engine.Server;
import rife.engine.Site;
import rife.engine.elements.CsrfProtected;
import rife.examples.crud.models.MenuItem;
import rife.examples.crud.models.Story;
import rife.resources.ResourceFinderClasspath;
import rife.template.TemplateFactory;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * The administration of an editorial site, behind a login: editors write
 * articles and take them through review, and only the editor in chief
 * deletes them and arranges the menu of the site.
 * <p>Log in as {@code erin.e} (an editor) or {@code chiara.c} (the editor in
 * chief), each with the password {@code headline}.
 */
public class CrudNewsroom extends Site {
    public final Datasource datasource;
    public final GenericQueryManager<Story> stories;
    public final GenericQueryManager<MenuItem> menu;
    public final List<String> history = new ArrayList<>();

    final MemorySessionValidator validator = new MemorySessionValidator();
    final AuthConfig config = new AuthConfig(validator);

    public CrudAdmin admin;
    Route login;

    public CrudNewsroom() {
        this(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_newsroom;DB_CLOSE_DELAY=-1", "sa", "", 5));
    }

    public CrudNewsroom(Datasource datasource) {
        this.datasource = datasource;
        stories = GenericQueryManagerFactory.instance(datasource, Story.class);
        menu = GenericQueryManagerFactory.instance(datasource, MenuItem.class);
    }

    public void setup() {
        var style = get("/newsroom-style", c -> {
            c.setContentType("text/css");
            c.print(ResourceFinderClasspath.instance().getContent("crud/newsroom.css"));
        });

        login = getPost("/newsroom/login", new Login(config, TemplateFactory.HTML.get("HelloLogin")));
        group("/newsroom", new Router() {
            public void setup() {
                before(new Authenticated(config), new CsrfProtected(config));
                var logout = post("/logout", new Logout(config, TemplateFactory.HTML.get("HelloLogout")));

                admin = new CrudAdmin(datasource)
                    .title("The Harbour Gazette")
                    .link("Log out", logout)
                    .head(c -> "<link rel=\"stylesheet\" href=\"" + c.urlFor(style) + "\">")
                    .entity(Story.class, e -> e
                        .slug("articles")
                        .label("Article")
                        .role("editor")
                        .pageSize(4)
                        .section("Headline", "title", "slug", "section", "author")
                        .section("Text", "summary", "body", "featured")
                        .help("slug", "This is what the address of the article ends with.")
                        .help("summary", "One or two sentences for the front page and for search engines.")
                        .column("status", (c, story, value) -> CrudCell.badge(value, story.getStatus()))
                        .column("publishedOn", (c, story, value) -> CrudCell.text(value.isEmpty() ? "not yet" : value))
                        // a published article is only changed by the editor in chief
                        .editable((c, story) -> !"published".equals(story.getStatus()) || isChief(c))
                        .afterUpdate((c, story) -> history.add(who(c) + " changed " + story.getSlug()))
                        .deletable((c, story) -> !"published".equals(story.getStatus()) && isChief(c))
                        .afterDelete((c, story) -> history.add(who(c) + " deleted " + story.getSlug()))
                        .action("submit", "Submit for review", (c, story) -> {
                            story.setStatus("review");
                            stories.save(story);
                            return "'" + story.getTitle() + "' is waiting for review.";
                        }, a -> a.visibleWhen((c, story) -> "draft".equals(story.getStatus())))
                        .action("publish", "Publish", (c, story) -> {
                            if (story.getSummary() == null || story.getSummary().isBlank()) {
                                throw new ActionRefusedException("'" + story.getTitle() + "' needs a summary before it's published.");
                            }
                            story.setStatus("published");
                            story.setPublishedOn(new Date());
                            stories.save(story);
                            history.add(who(c) + " published " + story.getSlug());
                            return "'" + story.getTitle() + "' is on the site.";
                        }, a -> a.visibleWhen((c, story) -> "review".equals(story.getStatus())).confirm())
                        .action("withdraw", "Withdraw", (c, story) -> {
                            story.setStatus("draft");
                            story.setPublishedOn(null);
                            stories.save(story);
                            return "'" + story.getTitle() + "' is a draft again.";
                        }, a -> a.visibleWhen((c, story) -> "review".equals(story.getStatus()) ||
                                                            "published".equals(story.getStatus()) && isChief(c)).confirm()))
                    .entity(MenuItem.class, e -> e
                        .slug("menu")
                        .label("Menu item")
                        .role("chief")
                        .help("url", "A full address, starting with https://")
                        // nothing is moved past Home either, so it stays first
                        .movable((c, item) -> !"Home".equals(item.getLabel()))
                        .afterMove((c, id, upwards) -> history.add(who(c) + " moved " + menu.restore(id).getLabel() + (upwards ? " up" : " down"))));

                group("/admin", admin);
            }
        });

        config
            .loginRoute(login)
            .landingRoute(admin.getDashboardRoute());

        validator.getCredentialsManager()
            .addRole("editor")
            .addRole("chief")
            .addUser("erin.e", new RoleUserAttributes().password("headline").roles("editor"))
            .addUser("chiara.c", new RoleUserAttributes().password("headline").roles("editor", "chief"))
            .addUser("ivo.intern", new RoleUserAttributes().password("headline"));
    }

    private String who(Context c) {
        return config.identityAttribute(c).getLogin();
    }

    private boolean isChief(Context c) {
        return config.identityAttribute(c).getAttributes().isInRole("chief");
    }

    public void seed() {
        stories.save(story("Ferry timetable changes in January", "ferry-timetable", "news", "Erin", "published"));
        stories.save(story("Council votes on the new quay", "council-quay-vote", "news", "Erin", "review"));
        stories.save(story("A winter of chamber music", "winter-chamber-music", "culture", "Malik", "draft"));
        stories.save(story("Rowing club takes the regional cup", "rowing-regional-cup", "sport", "Sanne", "draft"));
        stories.save(story("Lighthouse opens for visitors", "lighthouse-visitors", "culture", "Malik", "review"));

        var ordinal = 0;
        for (var label : new String[]{"Home", "News", "Culture", "Sport"}) {
            var item = new MenuItem();
            item.setLabel(label);
            item.setUrl("https://gazette.example.com/" + ("Home".equals(label) ? "" : label.toLowerCase()));
            item.setOrdinal(ordinal++);
            menu.save(item);
        }
    }

    private static Story story(String title, String slug, String section, String author, String status) {
        var story = new Story();
        story.setTitle(title);
        story.setSlug(slug);
        story.setSection(section);
        story.setAuthor(author);
        story.setStatus(status);
        if ("published".equals(status)) {
            story.setPublishedOn(new Date(1796122800000L));
        }
        story.setBody("The text of '" + title + "'.");
        if (!"draft".equals(status)) {
            story.setSummary("What '" + title + "' is about.");
        }
        return story;
    }

    public static void main(String[] args) {
        var site = new CrudNewsroom();
        new Server().start(site);
        site.admin.install();
        site.seed();
    }
}
