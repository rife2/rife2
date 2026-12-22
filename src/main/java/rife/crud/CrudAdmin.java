/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.crud.exceptions.*;
import rife.cmf.dam.ContentQueryManager;
import rife.config.RifeConfig;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.database.Datasource;
import rife.database.DbConnection;
import rife.database.DbConnectionUser;
import rife.database.DbQueryManager;
import rife.database.exceptions.DatabaseException;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.engine.Context;
import rife.engine.elements.CsrfProtected;
import rife.engine.PathInfoHandling;
import rife.engine.Route;
import rife.engine.Router;
import rife.template.Template;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.logging.Logger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Provides a complete administration for the bean classes that are
 * registered with it.
 * <p>The constraints of a bean are all that's needed to browse, add, edit,
 * delete and reorder its instances:
 * <pre>public void setup() {
 *    group("/admin", new CrudAdmin(datasource)
 *        .entity(Person.class)
 *        .entity(Article.class, e -&gt; e.pageSize(10)));
 *}</pre>
 * <h3>What a bean has to be</h3>
 * <p>A bean that is administered has to validate, which it does by
 * extending {@link rife.validation.Validation} or
 * {@link rife.validation.MetaData}, by carrying a metadata class of its own
 * that is merged into it, or by implementing {@link
 * rife.validation.Validated} itself. What an administration refuses is
 * reported through the validation of the instance that it was given, so a
 * bean that validates nothing has nowhere to say that a submitted value
 * couldn't be read at all, and every operation on it would report that it
 * succeeded. One that doesn't is refused with an {@link
 * rife.crud.exceptions.UnvalidatedBeanException} where it's registered.
 * <p>Every operation also constructs an instance, so the bean needs an
 * accessible constructor without arguments, which is verified when it's
 * registered as well.
 * <p>Every bean also needs an identifier: an {@code int} or {@code Integer}
 * property that can be read and written and that the database keeps, which
 * the administration assigns instead of asking for. Which property that is
 * comes from the {@code identifier} constraint, and a bean that doesn't
 * declare one has to call it {@code id}.
 * <p>Beyond the identifier, constraints aren't required, but without them an
 * administration only has the properties of the bean to go by and falls back
 * to its defaults for everything else.
 * <p>Authentication and CSRF protection aren't provided by this router
 * itself, you compose them from the outside by preceding the group that
 * this administration is mounted in with the corresponding elements, just
 * like you do for your own routes.
 * <p>The database structure of the registered entities can be created with
 * {@link #install()}, which is mostly convenient during development since
 * an application typically evolves its schema with
 * {@code rife.database.migrations} instead.
 * <h3>Doing your own work during the operations</h3>
 * <p>When something of your own has to happen while an operation is
 * performed, give it to the hooks of {@link CrudEntityOptions}:
 * {@code prepare}, {@code beforeAdd}, {@code afterAdd},
 * {@code afterAddCommit}, {@code beforeUpdate}, {@code afterUpdate},
 * {@code afterUpdateCommit}, {@code beforeDelete}, {@code afterDelete},
 * {@code afterDeleteCommit}, {@code beforeMove} and {@code afterMove}.
 * They receive the context of the
 * request that performs the operation, a before hook can refuse it with a
 * message that the user gets to read, and an after hook runs inside the
 * transaction of the operation after what reached the database was
 * verified, so throwing from one takes the whole operation back:
 * <pre>.entity(Article.class, e -&gt; e
 *    .beforeAdd((c, article) -&gt; article.isSpam() ? "This looks like spam." : null)
 *    .afterDelete((c, article) -&gt; audit.deleted(c, article)))</pre>
 * <p>The hooks only run for operations that come through this
 * administration, code that stores the same beans directly doesn't trigger
 * them. A hook that fails is reported as that hook having failed, rather
 * than as the database having refused what was submitted, except for the
 * hooks that run after the commit, which can't take anything back and are
 * logged instead.
 * <p>The before hooks decide, the after hooks do. An instance isn't
 * validated again after the before hooks have seen it, so a value that one
 * of them puts on it is stored unchecked, and whether the transaction of
 * the operation is already open when a before hook runs depends on the
 * entity, so what a before hook writes isn't taken back with the operation.
 * Values that are worked out from what was entered belong in
 * {@code prepare}, which runs before the validation.
 * The after hooks are the ones that run inside it.
 * <p>The three values below aren't a hook's to change either. An instance
 * that an after hook stores again into another list than the one that is
 * being held reports a
 * {@link rife.crud.exceptions.PlacementChangedException}, since the
 * ordinals of the list it went to were never locked for it.
 * <p>Reordering is the one operation that doesn't hand instances around.
 * {@code beforeMove} and {@code afterMove} are given the identifier of the
 * instance and the direction instead, since a move works with where a row
 * sits and never restores it.
 * <h3>What the callbacks of a bean may do</h3>
 * <p>The {@link rife.database.querymanagers.generic.Callbacks callbacks} of
 * an administered bean keep running for every operation, whether this
 * administration performs it or your own code does, so keep them for what
 * belongs to the bean and give what belongs to the administration to the
 * hooks above. Under an administration they are yours to use, for
 * everything except the three values that it identifies and places an
 * instance by:
 * <ul>
 * <li>the identifier, which says which row an operation is about</li>
 * <li>the ordinal, which says where an instance sits</li>
 * <li>the property that the ordinal is restricted to, which says which
 * instances it sits between</li>
 * </ul>
 * <p>A callback that changes one of those makes an instance describe a
 * different row than the one that a request asked for, or moves it out of
 * the list whose ordinals were locked for it, which is something that this
 * administration relies on not happening rather than something it can undo.
 * <p>Where noticing it costs nothing, it's noticed: an operation that ends
 * up having stored other values than it was asked to store reports a
 * {@link rife.crud.exceptions.CallbackChangedIdentifierException} or a
 * {@link rife.crud.exceptions.PlacementChangedException} and takes
 * the change back. The pages that list instances trust what they were
 * handed, since checking every row of every page would cost a query for
 * each of them.
 * <p>{@code afterRestore} has to return {@code true}. Returning
 * {@code false} from it doesn't leave out the instance that it was given,
 * it keeps that one and stops the ones behind it from being read at all,
 * which is a page that shows a row it refused while hiding the rows that
 * come after it.
 * <p>There is no way yet to leave individual instances out of an
 * administration. A {@link CrudEntityOptions#deletable(CrudCondition)
 * condition} decides whether an instance can be deleted and a
 * {@link CrudEntityOptions#role(String) role} decides who reaches an entity
 * at all, so neither of them hides a row that somebody shouldn't see. Keep
 * the instances that not everybody may reach in an entity of their own.
 * <p>Everything else is fair game. Refusing an operation by returning
 * {@code false} from {@code beforeInsert}, {@code beforeUpdate} or
 * {@code beforeDelete}, filling in values that no form shows, and doing
 * work elsewhere are all things that the operations of this administration
 * account for, and a refusal is reported as the instance not having been
 * stored rather than as a failure. A callback can't say why it refused,
 * which the before hooks above do better.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntity
 * @see CrudEntityOptions
 * @since 1.11.0
 */
public class CrudAdmin extends Router {
    private final Datasource datasource_;
    private final List<CrudEntity<?>> entities_ = new ArrayList<>();
    private final Map<String, java.util.function.Function<Context, String>> links_ = new LinkedHashMap<>();
    private final java.util.Set<String> postLinks_ = new java.util.HashSet<>();
    private final List<CrudPageEntry<Void>> pages_ = new ArrayList<>();
    private final Map<String, Route> pageRoutes_ = new LinkedHashMap<>();
    private final Map<String, CrudRoutes> routes_ = new LinkedHashMap<>();
    private String title_ = null;
    private final List<String> textBundles_ = new ArrayList<>();
    private java.util.function.Function<Context, java.util.Locale> locale_ = null;
    private String environment_ = null;
    private volatile Boolean transactional_ = null;
    private Route dashboardRoute_ = null;
    private Route styleRoute_ = null;
    private final List<java.util.function.Function<Context, String>> head_ = new ArrayList<>();
    private final List<java.util.function.Function<Context, String>> dashboard_ = new ArrayList<>();
    private final List<java.util.function.Function<Context, String>> dashboardAfter_ = new ArrayList<>();
    private boolean setup_ = false;

    /**
     * Creates a new administration for a datasource.
     *
     * @param datasource the datasource that the instances are stored in
     * @since 1.11.0
     */
    public CrudAdmin(Datasource datasource) {
        if (null == datasource) throw new IllegalArgumentException("datasource can't be null.");

        datasource_ = datasource;
    }

    /**
     * Registers a bean class to be administered.
     *
     * @param beanClass the bean class to administer, which has to validate
     *                  and to be constructible without arguments
     * @return this administration instance
     * @throws rife.crud.exceptions.UnvalidatedBeanException when the bean
     *                                                       doesn't validate
     * @throws rife.crud.exceptions.InstanceCreationException when an instance
     *                                                        of the bean
     *                                                        can't be created
     * @see #entity(Class, CrudEntityBuilder)
     * @since 1.11.0
     */
    public <T> CrudAdmin entity(Class<T> beanClass) {
        return entity(beanClass, new CrudEntityOptions<T>());
    }

    /**
     * Registers a bean class to be administered, with options.
     * <p>The options make it possible to tailor the administration of this
     * entity, for instance:
     * <pre>.entity(Article.class, e -&gt; e
     *    .pageSize(10)
     *    .action("publish", "Publish", (c, article) -&gt; {
     *        manager.publish(article);
     *        return "The article has been published.";
     *    }))</pre>
     *
     * @param beanClass the bean class to administer, which has to validate
     *                  and to be constructible without arguments
     * @param options   the builder that configures the administration of
     *                  this entity
     * @return this administration instance
     * @throws rife.crud.exceptions.UnvalidatedBeanException when the bean
     *                                                       doesn't validate
     * @throws rife.crud.exceptions.InstanceCreationException when an instance
     *                                                        of the bean
     *                                                        can't be created
     * @see CrudEntityOptions
     * @see #entity(Class, CrudEntityOptions)
     * @since 1.11.0
     */
    public <T> CrudAdmin entity(Class<T> beanClass, CrudEntityBuilder<T> options) {
        if (null == beanClass) throw new IllegalArgumentException("beanClass can't be null.");
        if (null == options) throw new IllegalArgumentException("options can't be null.");

        // checked before the builder runs, so that a registration that is
        // refused anyway doesn't execute its effects first
        verifyChangeable();

        var entity_options = new CrudEntityOptions<T>();
        options.build(entity_options);
        return entity(beanClass, entity_options);
    }

    /**
     * Registers a bean class to be administered, with the options that
     * tailor its administration.
     * <p>Providing the options as an instance keeps a site declaration a
     * declaration, since everything that configures an entity can live in
     * its own class:
     * <pre>group("/admin", new CrudAdmin(datasource)
     *    .entity(Article.class, new ArticleOptions()));</pre>
     *
     * @param beanClass the bean class to administer, which has to validate
     *                  and to be constructible without arguments
     * @param options   the options that this entity is administered with
     * @return this administration instance
     * @throws rife.crud.exceptions.UnvalidatedBeanException when the bean
     *                                                       doesn't validate
     * @throws rife.crud.exceptions.InstanceCreationException when an instance
     *                                                        of the bean
     *                                                        can't be created
     * @see CrudEntityOptions
     * @see #entity(Class, CrudEntityBuilder)
     * @since 1.11.0
     */
    public <T> CrudAdmin entity(Class<T> beanClass, CrudEntityOptions<T> options) {
        if (null == beanClass) throw new IllegalArgumentException("beanClass can't be null.");
        if (null == options) throw new IllegalArgumentException("options can't be null.");

        verifyChangeable();

        var entity = new CrudEntity<>(beanClass, options);

        for (var registered : entities_) {
            if (registered.getSlug().equals(entity.getSlug())) {
                throw new DuplicateSlugException(entity.getSlug(), beanClass, registered.getBeanClass());
            }
        }
        for (var page : pages_) {
            if (page.name().equals(entity.getSlug())) {
                throw new DuplicatePageNameException(page.name());
            }
        }

        // the configuration is only frozen once it has actually been
        // accepted, so that a registration that was refused leaves what it
        // was given in a state that can still be corrected
        entity.getOptions().register();
        entities_.add(entity);
        return this;
    }

    // refuses a change that comes after the routes of this administration
    // have been set up
    private void verifyChangeable() {
        if (setup_) {
            throw new ConfigurationRegisteredException("entities and links of this administration");
        }
    }

    /**
     * Adds a link to the header of this administration.
     * <p>The links lead out of the administration, like to the site that it
     * administers, and sit apart from its menu. A page that you want in the
     * menu is added with {@link #page}.
     *
     * @param label the label of the link
     * @param url   the URL that the link points to
     * @return this administration instance
     * @since 1.11.0
     */
    public CrudAdmin link(String label, String url) {
        verifyChangeable();
        if (null == label) throw new IllegalArgumentException("label can't be null.");
        if (label.isBlank()) throw new IllegalArgumentException("label can't be blank.");
        if (null == url) throw new IllegalArgumentException("url can't be null.");
        if (url.isBlank()) throw new IllegalArgumentException("url can't be blank.");

        links_.put(label, c -> url);
        postLinks_.remove(label);
        return this;
    }

    /**
     * Adds a link to a route of your site to the header of this
     * administration.
     * <p>The URL is built for every request, so it follows the context path
     * that the site is deployed under. A route that only accepts
     * {@code POST}, like one that logs out, becomes a button that submits a
     * form, with the CSRF token when the site uses one:
     * <pre>logout = post("/logout", new Logout(config, TemplateFactory.HTML.get("HelloLogout")));
     *admin.link("Log out", logout);</pre>
     *
     * @param label the label of the link
     * @param route the route that the link points to
     * @return this administration instance
     * @since 1.11.0
     */
    public CrudAdmin link(String label, Route route) {
        verifyChangeable();
        if (null == label) throw new IllegalArgumentException("label can't be null.");
        if (label.isBlank()) throw new IllegalArgumentException("label can't be blank.");
        if (null == route) throw new IllegalArgumentException("route can't be null.");

        links_.put(label, c -> c.urlFor(route).toString());
        postLinks_.remove(label);
        if (route.methods() != null && route.methods().length > 0 &&
            java.util.Arrays.stream(route.methods()).allMatch(method -> method == rife.engine.RequestMethod.POST)) {
            postLinks_.add(label);
        }
        return this;
    }

    /**
     * Adds a page of your own to this administration, which its menu
     * links to after the entities, or in the group that
     * {@link #menuGroup} puts it in.
     * <p>The page is shown inside the administration, so the handler only
     * decides its title and its content:
     * <pre>new CrudAdmin(datasource)
     *    .page("reports", "Reports", (c, page) -&gt; page.content(reportsHtml()))</pre>
     * <p>It answers both {@code GET} and {@code POST}, so it can show a form
     * of its own that is submitted to it again. It isn't restricted to a
     * role, so a page that only some users may see checks that itself.
     *
     * @param name    the name of the page, which is its URL below the
     *                administration and can't be the slug of an entity
     * @param label   the label of its menu entry, and its title by default
     * @param handler the handler that decides what the page shows
     * @return this administration instance
     * @see CrudPage
     * @since 1.11.0
     */
    public CrudAdmin page(String name, String label, CrudPageHandler<Void> handler) {
        verifyChangeable();
        var page = new CrudPageEntry<>(name, label, handler, null, false);
        for (var registered : pages_) {
            if (registered.name().equals(name)) {
                throw new DuplicatePageNameException(name);
            }
        }
        for (var entity : entities_) {
            if (entity.getSlug().equals(name)) {
                throw new DuplicatePageNameException(name);
            }
        }
        pages_.add(page);
        return this;
    }

    List<CrudPageEntry<Void>> pages() {
        return pages_;
    }

    /**
     * Groups entries of the menu under a heading, for an administration with
     * enough entities and pages that a single list gets long:
     * <pre>new CrudAdmin(datasource)
     *    .entity(Model.class, e -&gt; e.slug("models"))
     *    .entity(Preset.class, e -&gt; e.slug("presets"))
     *    .page("stats", "Statistics", handler)
     *    .menuGroup("Catalog", "models", "presets", "stats")</pre>
     * <p>The menu lists the entries that aren't in a group first, then each
     * group in the order they're declared, with its entries in the order
     * they're named. A group whose entries the user can't see isn't shown.
     *
     * @param label   the heading of the group
     * @param entries the slugs of entities and the names of pages that are
     *                in the group, which are verified once the
     *                administration is set up
     * @return this administration instance
     * @throws IllegalArgumentException    when the label is null or blank,
     *                                     or when there are no entries
     * @throws DuplicateMenuEntryException when a group with that label was
     *                                     already declared, or one of its
     *                                     entries is already in a group
     * @since 1.11.0
     */
    public CrudAdmin menuGroup(String label, String... entries) {
        verifyChangeable();
        if (null == label) throw new IllegalArgumentException("label can't be null.");
        if (label.isBlank()) throw new IllegalArgumentException("label can't be blank.");
        if (null == entries || 0 == entries.length) throw new IllegalArgumentException("entries can't be empty.");
        if (menuGroups_.containsKey(label)) {
            throw new DuplicateMenuEntryException(label);
        }
        var named = new ArrayList<String>();
        for (var entry : entries) {
            if (null == entry) throw new IllegalArgumentException("entries can't contain null.");
            if (named.contains(entry) || menuGroups_.values().stream().anyMatch(group -> group.contains(entry))) {
                throw new DuplicateMenuEntryException(entry);
            }
            named.add(entry);
        }
        menuGroups_.put(label, List.copyOf(named));
        return this;
    }

    private final Map<String, List<String>> menuGroups_ = new LinkedHashMap<>();

    Map<String, List<String>> menuGroups() {
        return menuGroups_;
    }

    Route pageRoute(String name) {
        return pageRoutes_.get(name);
    }

    /**
     * Sets the title of this administration.
     *
     * @param title the title that is displayed on every page
     * @return this administration instance
     * @since 1.11.0
     */
    public CrudAdmin title(String title) {
        verifyChangeable();
        if (null == title) throw new IllegalArgumentException("title can't be null.");
        if (title.isBlank()) throw new IllegalArgumentException("title can't be blank.");

        title_ = title;
        return this;
    }

    // whatever the language of the server, so that it fails the same way everywhere
    private static boolean hasBaseBundle(String basename) {
        if (rife.resources.ResourceFinderClasspath.instance().getResource(basename.replace('.', '/') + ".properties") != null) {
            return true;
        }
        try {
            return java.util.ResourceBundle.class.isAssignableFrom(CrudAdmin.class.getClassLoader().loadClass(basename));
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /**
     * Adds a resource bundle with texts that this administration shows
     * instead of its own.
     * <p>Every text that the administration writes has a key in the
     * {@code rife.crud.CrudTexts} bundle that RIFE2 ships, and a text with
     * the same key in your bundle takes its place. A key that your bundle
     * doesn't hold keeps the English text, so rewording a single text takes
     * a single line:
     * <pre>.texts("com.example.AdminTexts")</pre>
     * <pre># com/example/AdminTexts.properties
     *crud.file.download=Listen</pre>
     * <p>A bundle for each language, such as {@code AdminTexts_fr.properties},
     * translates the administration, with {@link #locale locale} choosing the
     * language of each request. Every text follows the rules of
     * {@link java.text.MessageFormat}, so a value is written as {@code {0}}
     * and an apostrophe is written twice, and it's shown as plain text.
     * <p>The bundle needs its base file, {@code AdminTexts.properties} here,
     * even when it only holds texts for other languages. When several
     * bundles are added, they're searched in the order that they were added. The labels, help texts and titles that you give the
     * administration yourself are shown as you wrote them.
     *
     * @param basename the base name of the resource bundle
     * @return this administration instance
     * @see #locale
     * @since 1.11.0
     */
    public CrudAdmin texts(String basename) {
        verifyChangeable();
        if (null == basename) throw new IllegalArgumentException("basename can't be null.");
        if (basename.isBlank()) throw new IllegalArgumentException("basename can't be blank.");
        if (!hasBaseBundle(basename)) {
            throw new IllegalArgumentException("No resource bundle '" + basename + "' can be found, it needs a base file without a language in its name.");
        }

        textBundles_.add(basename);
        return this;
    }

    /**
     * Sets how this administration chooses the language of a request.
     * <p>The texts of the {@link #texts texts} bundles are looked up in the
     * language that this returns, for instance the one that a signed in user
     * picked:
     * <pre>.locale(c -&gt; Locale.forLanguageTag(currentUser(c).getLanguage()))</pre>
     * <p>or the one that the browser asks for:
     * <pre>.locale(Context::locale)</pre>
     * <p>Without it, or when it returns {@code null}, the
     * {@linkplain rife.config.RifeConfig.ToolsConfig#getDefaultLanguage
     * default language} of RIFE2 is used.
     *
     * @param locale the function that gives the locale of a request
     * @return this administration instance
     * @since 1.11.0
     */
    public CrudAdmin locale(java.util.function.Function<Context, java.util.Locale> locale) {
        verifyChangeable();
        if (null == locale) throw new IllegalArgumentException("locale can't be null.");

        locale_ = locale;
        return this;
    }

    List<String> textBundles() {
        return textBundles_;
    }

    java.util.Locale localeOf(Context c) {
        if (c != null && locale_ != null) {
            var locale = locale_.apply(c);
            if (locale != null) {
                return locale;
            }
        }
        return rife.tools.Localization.getLocale();
    }

    CrudTexts textsFor(Context c) {
        return CrudTexts.of(c, this);
    }

    /**
     * Sets the name of the environment that this administration runs in.
     * <p>When it's provided, the name shows up in the header of every page,
     * so that a development or staging deployment can't be mistaken for the
     * production one.
     *
     * @param environment the name of the environment
     * @return this administration instance
     * @since 1.11.0
     */
    public CrudAdmin environment(String environment) {
        verifyChangeable();
        if (null == environment) throw new IllegalArgumentException("environment can't be null.");
        if (environment.isBlank()) throw new IllegalArgumentException("environment can't be blank.");

        environment_ = environment;
        return this;
    }

    /**
     * Creates the database structure of every registered entity.
     * <p>This is a convenience for development, where the structure follows
     * the beans that are being written. An application evolves its schema
     * with {@code rife.database.migrations} instead, which is also what
     * belongs in the startup of one that runs more than once at a time.
     * <p>The table of an entity that is ordered manually gets a unique
     * constraint on its ordinal, combined with the restriction when there
     * is one, since a list that holds nothing yet has no rows to lock and the
     * first additions to it would otherwise be handed the same ordinal. A
     * schema that evolves with {@code rife.database.migrations} declares
     * that constraint itself.
     * <p>An entity whose table is already there is skipped, so that this can
     * be called on every startup. Only that table is looked at, so a
     * structure whose creation stopped after it was made is skipped as well
     * and has to be removed by hand. A failure is reported and nothing is
     * recovered from, since guessing what went wrong could take away a
     * structure that something else is already using.
     *
     * @return this administration instance
     * @throws rife.database.exceptions.DatabaseException when the structure
     *                                                    couldn't be created
     * @since 1.11.0
     */
    public CrudAdmin install() {
        for (var entity : entities_) {
            var manager = entity.createManager(datasource_);
            if (hasStructure(manager)) {
                continue;
            }
            if (!entity.isOrdered()) {
                manager.install();
                continue;
            }

            // a list that holds nothing yet has no rows to lock, so the
            // very first additions to it can obtain the same ordinal, and
            // this uniqueness is what refuses that
            var query = manager.getInstallTableQuery();
            if (entity.getOrdinalRestriction() != null) {
                query.unique(new String[]{entity.getOrdinalRestrictionColumn(), entity.getOrdinalColumn()});
            } else {
                query.unique(entity.getOrdinalColumn());
            }
            manager.install(query);
        }
        return this;
    }

    /**
     * Removes the database structure of every registered entity.
     * <p>An entity whose structure isn't there is skipped, just like
     * {@link #install()} skips the ones that are.
     *
     * @return this administration instance
     * @throws rife.database.exceptions.DatabaseException when the structure
     *                                                    couldn't be removed
     * @see #install()
     * @since 1.11.0
     */
    public CrudAdmin remove() {
        // the tables that refer to others are removed before the ones that
        // they refer to, which is the reverse of how they're created
        for (var i = entities_.size() - 1; i >= 0; i--) {
            var manager = entities_.get(i).createManager(datasource_);
            if (hasStructure(manager)) {
                manager.remove();
            }
        }
        return this;
    }

    // checks whether the table of an entity is present, to tell an already
    // installed structure apart from a failure that has to be reported; the
    // database is asked for its tables instead of probing the structure with
    // a query, so that a connection that can't be established or a table
    // that can't be read isn't mistaken for a table that isn't there
    private boolean hasStructure(GenericQueryManager<?> manager) {
        return hasTable(manager.getTable());
    }

    // deletes what the content management framework keeps for an instance; a
    // table of its own doesn't say which class its content is stored under,
    // so that content is left to a hook
    void deleteContent(CrudEntity<?> entity, int id) {
        var properties = entity.contentProperties();
        if (properties.isEmpty() || entity.getOptions().table() != null ||
            !hasTable(RifeConfig.cmf().getTableContentInfo())) {
            return;
        }
        var contents = new ContentQueryManager<>(datasource_, entity.getBeanClass());
        for (var property : properties) {
            contents.getContentManager().deleteContent(contents.buildCmfPath(id, property));
        }
    }

    private boolean hasTable(String table) {
        // the tables are read through the connection, which the other
        // threads have to keep off until then
        return new DbQueryManager(datasource_).reserveConnection(new DbConnectionUser<Boolean, Object>() {
            public Boolean useConnection(DbConnection connection) {
                try {
                    var metadata = connection.getMetaData();
                    var jdbc = metadata.getConnection();

                    // the tables of the schema are listed without a name pattern,
                    // since a pattern is both case-sensitive and treats underscores
                    // as wildcards, while the drivers don't agree on the case that
                    // they store an unquoted table name in
                    try (var tables = metadata.getTables(catalog(jdbc), schema(jdbc), null, new String[]{"TABLE"})) {
                        while (tables.next()) {
                            if (table.equalsIgnoreCase(tables.getString("TABLE_NAME"))) {
                                return true;
                            }
                        }
                    }
                    return false;
                } catch (SQLException e) {
                    throw new DatabaseException("Unable to determine whether the table '" + table + "' is present.", e);
                }
            }
        });
    }

    // the catalog that the tables are looked up in, unrestricted when the
    // driver doesn't provide one
    private static String catalog(java.sql.Connection connection) {
        try {
            return connection.getCatalog();
        } catch (Exception e) {
            return null;
        }
    }

    // the schema that the tables are looked up in, unrestricted when the
    // driver doesn't provide one
    private static String schema(java.sql.Connection connection) {
        try {
            return connection.getSchema();
        } catch (Exception e) {
            return null;
        }
    }

    public void setup() {
        setup_ = true;
        for (var group : menuGroups_.entrySet()) {
            for (var entry : group.getValue()) {
                if (entities_.stream().noneMatch(entity -> entity.getSlug().equals(entry)) &&
                    pages_.stream().noneMatch(page -> page.name().equals(entry))) {
                    throw new UnknownMenuEntryException(group.getKey(), entry);
                }
            }
        }
        for (var entity : entities_) {
            entity.verifyReferenceFilters(property -> referencedEntity(entity, property) != null);
        }
        // every operation is a form that changes something, which another
        // site can submit in the name of somebody who is logged in
        if (!isPrecededBy(CsrfProtected.class)) {
            Logger.getLogger("rife.crud").warning("The administration isn't preceded by a CsrfProtected element, " +
                "so another site can submit its forms in the name of a user who is logged in. " +
                "Add before(new CsrfProtected()) to the router that it's grouped in, or ignore this when it's protected another way.");
        }
        var styles = styles();
        // the styles aren't restricted to the role that the operations are,
        // so that a page which says something isn't yours to see still looks
        // like every other page
        // no .css suffix, since the servlet filter passes requests with that
        // suffix to the container instead of to the routes
        styleRoute_ = get("/style-" + fingerprint(styles), c -> {
            c.setContentType("text/css; charset=utf-8");
            // the fingerprint in the name changes with the content, so the
            // browser asks for a new URL when the styles change and never has
            // to ask for this one again
            c.setHeader("Cache-Control", "public, max-age=31536000, immutable");
            c.print(styles);
        });

        dashboardRoute_ = get("/", new CrudDashboard(this));
        // the address of the administration is typed without its slash as
        // often as with it
        get("", c -> c.redirect(dashboardRoute_));

        for (var entity : entities_) {
            routes_.put(entity.getSlug(), setupEntity(entity));
        }
        for (var page : pages_) {
            pageRoutes_.put(page.name(), route("/" + page.name(), new CrudCustomPage<>(this, null, page)));
        }
    }

    private <T> CrudRoutes setupEntity(CrudEntity<T> entity) {
        var slug = entity.getSlug();
        var identifier = PathInfoHandling.MAP(m -> m.p("crudId", "\\d+"));

        var routes = new CrudRoutes();
        routes.browse = get("/" + slug, new CrudBrowse<>(this, entity));
        routes.add = route("/" + slug + "/add", new CrudAdd<>(this, entity));
        routes.edit = route("/" + slug + "/edit", identifier, new CrudEdit<>(this, entity));
        routes.delete = route("/" + slug + "/delete", identifier, new CrudDelete<>(this, entity));
        if (entity.isOrdered()) {
            routes.move = post("/" + slug + "/move",
                PathInfoHandling.MAP(m -> m.p("crudId", "\\d+").s().p("crudDirection", "up|down")),
                new CrudMove<>(this, entity));
        }
        if (entity.hasDownloads()) {
            routes.download = get("/" + slug + "/file",
                PathInfoHandling.MAP(m -> m.p("crudProperty", "\\w+").s().p("crudId", "\\d+")),
                new CrudDownload<>(this, entity));
        }
        for (var action : entity.getOptions().getActions()) {
            routes.actions.put(action.getName(),
                route("/" + slug + "/action/" + action.getName(), identifier, new CrudPerform<>(this, entity, action)));
        }
        for (var page : entity.getOptions().pages()) {
            var element = new CrudCustomPage<>(this, entity, page);
            routes.pages.put(page.name(), page.row() ?
                route("/" + slug + "/page/" + page.name(), identifier, element) :
                route("/" + slug + "/page/" + page.name(), element));
        }
        return routes;
    }

    /**
     * Adds content to the head of every page of this administration.
     * <p>This is where a stylesheet of your own goes, which is all that
     * changing the way the administration looks takes, since the styles that
     * it ships with are written against the custom properties that it
     * declares:
     * <pre>.entity(Article.class)
     *    .head("&lt;link rel=\"stylesheet\" href=\"/css/admin.css\"&gt;")</pre>
     * <p>The content is written into the page as it stands, so it's yours to
     * make sure that it holds what you mean it to hold.
     *
     * @param content the content to add to the head of every page
     * @return this administration instance
     * @since 1.11.0
     */
    public CrudAdmin head(String content) {
        if (null == content) throw new IllegalArgumentException("content can't be null.");

        verifyChangeable();

        head_.add(c -> content);
        return this;
    }

    /**
     * Adds content to the head of every page of this administration, written
     * for each request.
     * <p>The content can then use the context of the request, for instance to
     * build the URL of a stylesheet that a route of your own serves, which
     * keeps working under any context path:
     * <pre>.head(c -&gt; "&lt;link rel=\"stylesheet\" href=\"" + c.urlFor(adminStyles) + "\"&gt;")</pre>
     * <p>The content is written into the page as it stands, so it's yours to
     * make sure that it holds what you mean it to hold.
     *
     * @param content the function that writes the content for a request
     * @return this administration instance
     * @see #head(String)
     * @since 1.11.0
     */
    public CrudAdmin head(java.util.function.Function<Context, String> content) {
        if (null == content) throw new IllegalArgumentException("content can't be null.");

        verifyChangeable();

        head_.add(content);
        return this;
    }

    /**
     * Adds the content of a template to the head of every page of this
     * administration, written for each request.
     * <p>The template is processed like printing it would, which fills in
     * the values that the engine provides, like {@code route:} tags, so a
     * stylesheet that a route of your own serves needs no code at all. A
     * {@code route:} tag starts from the administration, so a route of your
     * site is named with a dot in front of it:
     * <pre>.headTemplate(c -&gt; c.template("admin.head"))</pre>
     * <pre>&lt;link rel="stylesheet" href="{{v route:.adminStyles/}}"&gt;</pre>
     *
     * @param template the function that provides the template for a
     *                 request, which can return {@code null} to add nothing
     * @return this administration instance
     * @see #head(java.util.function.Function)
     * @since 1.11.0
     */
    public CrudAdmin headTemplate(java.util.function.Function<Context, Template> template) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");

        return head(processed(template));
    }

    /**
     * Adds content to the overview, above the number of instances of each
     * entity.
     * <p>The content is written for each request, so it can show what's
     * waiting right now:
     * <pre>.dashboard(c -&gt; "&lt;p&gt;" + pendingReviews() + " models wait for a review.&lt;/p&gt;")</pre>
     * <p>Everybody who can open the administration sees the overview, so
     * content that only some users may see checks that itself. The content
     * is written into the page as it stands, so encode the values that you
     * put into it.
     *
     * @param content the function that writes the content for a request,
     *                which can return {@code null} to add nothing
     * @return this administration instance
     * @see #dashboardAfter(java.util.function.Function)
     * @see CrudEntityOptions#summary(java.util.function.Function)
     * @since 1.11.0
     */
    public CrudAdmin dashboard(java.util.function.Function<Context, String> content) {
        if (null == content) throw new IllegalArgumentException("content can't be null.");

        verifyChangeable();

        dashboard_.add(content);
        return this;
    }

    /**
     * Adds the content of a template to the overview, above the number of
     * instances of each entity.
     * <p>The template is provided for each request and processed like
     * printing it would, which fills in the values that the engine
     * provides, like {@code route:} tags. Set the values that it shows with
     * {@link Template#setValueEncoded(String, Object) setValueEncoded}, so
     * that they're encoded:
     * <pre>.dashboardTemplate(c -&gt; {
     *     var t = c.template("admin.reviews");
     *     t.setValueEncoded("pending", pendingReviews());
     *     return t;
     * })</pre>
     * <p>Everybody who can open the administration sees the overview, so
     * content that only some users may see checks that itself.
     *
     * @param template the function that provides the template for a
     *                 request, which can return {@code null} to add nothing
     * @return this administration instance
     * @see #dashboard(java.util.function.Function)
     * @see #dashboardAfterTemplate(java.util.function.Function)
     * @since 1.11.0
     */
    public CrudAdmin dashboardTemplate(java.util.function.Function<Context, Template> template) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");

        return dashboard(processed(template));
    }

    /**
     * Adds content to the overview, below the number of instances of each
     * entity, so that the numbers are seen first.
     * <p>It's written in the same way as the content of
     * {@link #dashboard(java.util.function.Function) dashboard}, for each
     * request and into the page as it stands.
     *
     * @param content the function that writes the content for a request,
     *                which can return {@code null} to add nothing
     * @return this administration instance
     * @see #dashboard(java.util.function.Function)
     * @since 1.11.0
     */
    public CrudAdmin dashboardAfter(java.util.function.Function<Context, String> content) {
        if (null == content) throw new IllegalArgumentException("content can't be null.");

        verifyChangeable();

        dashboardAfter_.add(content);
        return this;
    }

    /**
     * Adds the content of a template to the overview, below the number of
     * instances of each entity, so that the numbers are seen first.
     * <p>It's provided and processed in the same way as the template of
     * {@link #dashboardTemplate(java.util.function.Function) dashboardTemplate}.
     *
     * @param template the function that provides the template for a
     *                 request, which can return {@code null} to add nothing
     * @return this administration instance
     * @see #dashboardAfter(java.util.function.Function)
     * @since 1.11.0
     */
    public CrudAdmin dashboardAfterTemplate(java.util.function.Function<Context, Template> template) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");

        return dashboardAfter(processed(template));
    }

    // the content of a template, as printing it would have filled it in
    private static java.util.function.Function<Context, String> processed(java.util.function.Function<Context, Template> template) {
        return c -> {
            var provided = template.apply(c);
            return null == provided ? null : c.processTemplate(provided).getContent();
        };
    }

    String dashboard(Context c) {
        return write(dashboard_, c);
    }

    String dashboardAfter(Context c) {
        return write(dashboardAfter_, c);
    }

    private static String write(List<java.util.function.Function<Context, String>> contents, Context c) {
        var dashboard = new StringBuilder();
        for (var content : contents) {
            var written = content.apply(c);
            if (written != null) {
                dashboard.append(written);
            }
        }
        return dashboard.toString();
    }

    String head(Context c) {
        var head = new StringBuilder();
        for (var content : head_) {
            var written = content.apply(c);
            if (written != null) {
                if (!head.isEmpty()) {
                    head.append("\n");
                }
                head.append(written);
            }
        }
        return head.toString();
    }

    Route styleRoute() {
        return styleRoute_;
    }

    // reads the styles that this administration ships with, which travel in
    // the jar of the framework the way its templates do
    private String styles() {
        // they're read through the class that they sit beside, since a
        // module provides its resources to itself, while a package that is
        // exported without being opened doesn't provide them to anybody else
        try (var stream = CrudAdmin.class.getResourceAsStream("style.css")) {
            if (null == stream) {
                throw new MissingStylesException();
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new MissingStylesException(e);
        }
    }

    private static String fingerprint(String content) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256").digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var result = new StringBuilder();
            for (var i = 0; i < 6; i++) {
                result.append(String.format("%02x", digest[i]));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }

    Datasource datasource() {
        return datasource_;
    }

    // refuses a datasource whose driver has no transactions, asked once and
    // remembered; the driver is asked through a connection of its own, so
    // this isn't done while the administration is being set up, where a
    // database that isn't up yet would keep a site from starting at all
    void verifyTransactions() {
        var transactional = transactional_;
        if (null == transactional) {
            var connection = datasource_.getConnection();
            try {
                transactional = connection.supportsTransactions();
            } finally {
                // a pooled connection is returned to the pool by the level
                // that takes it out next, the way the query manager does it
                if (!datasource_.isPooled()) {
                    connection.close();
                }
            }
            transactional_ = transactional;
        }

        if (!transactional) {
            throw new TransactionsRequiredException(datasource_.getDriver());
        }
    }

    String title(Context c) {
        return null == title_ ? textsFor(c).get("crud.title") : title_;
    }

    String environment() {
        return environment_;
    }

    Map<String, java.util.function.Function<Context, String>> links() {
        return links_;
    }

    boolean isPostLink(String label) {
        return postLinks_.contains(label);
    }

    /**
     * Retrieves the entities that are registered with this administration.
     *
     * @return the registered entities
     * @since 1.11.0
     */
    public List<CrudEntity<?>> getEntities() {
        return Collections.unmodifiableList(entities_);
    }

    /**
     * Retrieves the route of the dashboard of this administration.
     *
     * @return the dashboard route; or
     * <p>{@code null} when the administration isn't grouped yet
     * @since 1.11.0
     */
    public Route getDashboardRoute() {
        return dashboardRoute_;
    }

    /**
     * Retrieves the route of the list of an entity, to link to it from a
     * page of your own or from the overview, with a filter for instance:
     * <pre>c.urlFor(admin.getBrowseRoute(Model.class)).param("crudFilter.status", "hidden")</pre>
     * <p>Like {@link #getDashboardRoute()}, it exists once the
     * administration is grouped.
     *
     * @param beanClass the class of the entity
     * @return the route of the list; or
     * <p>{@code null} when the administration isn't grouped yet
     * @throws IllegalArgumentException when the class isn't registered, or
     *                                  is registered several times, which
     *                                  {@link #getBrowseRoute(String)} tells
     *                                  apart by their slugs
     * @since 1.11.0
     */
    public Route getBrowseRoute(Class<?> beanClass) {
        return getBrowseRoute(slugOf(beanClass));
    }

    private String slugOf(Class<?> beanClass) {
        if (null == beanClass) throw new IllegalArgumentException("beanClass can't be null.");

        CrudEntity<?> found = null;
        for (var entity : entities_) {
            if (entity.getBeanClass().equals(beanClass)) {
                if (found != null) {
                    throw new IllegalArgumentException("The class '" + beanClass.getName() + "' is registered several times, ask for its routes by its slug.");
                }
                found = entity;
            }
        }
        if (null == found) {
            throw new IllegalArgumentException("The class '" + beanClass.getName() + "' isn't registered.");
        }
        return found.getSlug();
    }

    /**
     * Retrieves the route of the list of an entity by its slug.
     *
     * @param slug the slug of the entity
     * @return the route of the list; or
     * <p>{@code null} when the administration isn't grouped yet
     * @throws IllegalArgumentException when no entity has that slug
     * @see #getBrowseRoute(Class)
     * @since 1.11.0
     */
    public Route getBrowseRoute(String slug) {
        if (null == slug) throw new IllegalArgumentException("slug can't be null.");

        var found = false;
        for (var entity : entities_) {
            if (entity.getSlug().equals(slug)) {
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IllegalArgumentException("No entity has the slug '" + slug + "'.");
        }
        var routes = routes_.get(slug);
        return null == routes ? null : routes.browse;
    }

    /**
     * Retrieves the route of the edit page of an entity, to link to an
     * instance from a page of your own, with its identifier as the path
     * info:
     * <pre>c.urlFor(admin.getEditRoute(Model.class)).pathInfo(String.valueOf(model.getId()))</pre>
     * <p>Like {@link #getDashboardRoute()}, it exists once the
     * administration is grouped.
     *
     * @param beanClass the class of the entity
     * @return the route of the edit page; or
     * <p>{@code null} when the administration isn't grouped yet
     * @throws IllegalArgumentException when the class isn't registered, or
     *                                  is registered several times, which
     *                                  {@link #getEditRoute(String)} tells
     *                                  apart by their slugs
     * @since 1.11.0
     */
    public Route getEditRoute(Class<?> beanClass) {
        return getEditRoute(slugOf(beanClass));
    }

    /**
     * Retrieves the route of the edit page of an entity by its slug.
     *
     * @param slug the slug of the entity
     * @return the route of the edit page; or
     * <p>{@code null} when the administration isn't grouped yet
     * @throws IllegalArgumentException when no entity has that slug
     * @see #getEditRoute(Class)
     * @since 1.11.0
     */
    public Route getEditRoute(String slug) {
        // the list's lookup refuses an unknown slug
        if (null == getBrowseRoute(slug)) {
            return null;
        }
        return routes_.get(slug).edit;
    }

    // the entity that a property refers to, when exactly one entity of this
    // administration stores the instances it refers to and is told apart by
    // the column it refers to them by; looked up as it's needed, since that
    // entity can be registered after the one that refers to it
    CrudEntity<?> referencedEntity(CrudEntity<?> entity, String property) {
        // the entities can't change anymore once the routes are set up, so
        // what a property refers to is only looked up once from then on
        if (!setup_) {
            return lookUpReferencedEntity(entity, property);
        }
        return referenced_.computeIfAbsent(entity.getSlug() + "\n" + property,
            key -> Optional.ofNullable(lookUpReferencedEntity(entity, property))).orElse(null);
    }

    private final Map<String, Optional<CrudEntity<?>>> referenced_ = new java.util.concurrent.ConcurrentHashMap<>();

    // the entities that store their instances in a table, and the table of
    // a class, both looked up once the entities can't change anymore
    List<CrudEntity<?>> entitiesOfTable(String table) {
        if (!setup_) {
            return lookUpEntitiesOfTable(table);
        }
        return tables_.computeIfAbsent(table.toLowerCase(), key -> lookUpEntitiesOfTable(table));
    }

    private List<CrudEntity<?>> lookUpEntitiesOfTable(String table) {
        var result = new ArrayList<CrudEntity<?>>();
        for (var entity : entities_) {
            if (entity.createManager(datasource_).getTable().equalsIgnoreCase(table)) {
                result.add(entity);
            }
        }
        return List.copyOf(result);
    }

    String tableOf(Class<?> beanClass) {
        if (!setup_) {
            return GenericQueryManagerFactory.instance(datasource_, beanClass).getTable();
        }
        return classTables_.computeIfAbsent(beanClass, key -> GenericQueryManagerFactory.instance(datasource_, key).getTable());
    }

    private final Map<String, List<CrudEntity<?>>> tables_ = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Class<?>, String> classTables_ = new java.util.concurrent.ConcurrentHashMap<>();

    // a reference is to a table, which is the one that a class is stored in
    // by default when it names a class, like the foreign key and the
    // validation of the reference have it
    private CrudEntity<?> lookUpReferencedEntity(CrudEntity<?> entity, String property) {
        // the instances that a relationship to several holds are stored in
        // the table of their class
        if (entity.isPicking(property)) {
            var table = GenericQueryManagerFactory.instance(datasource_, entity.pickedClass(property)).getTable();
            CrudEntity<?> found = null;
            for (var candidate : entities_) {
                if (candidate.createManager(datasource_).getTable().equalsIgnoreCase(table)) {
                    if (found != null) {
                        return null;
                    }
                    found = candidate;
                }
            }
            return found;
        }
        var reference = entity.reference(property);
        if (null == reference) {
            return null;
        }
        var table = reference.getDerivedTable();
        var column = reference.getColumn();
        // one that holds the instance itself can leave both out, which
        // makes them the ones that the instance's class is stored by
        if (entity.isInstanceReference(property) && (null == table || null == column)) {
            var manager = GenericQueryManagerFactory.instance(datasource_, entity.referencedClass(property));
            if (null == table) {
                table = manager.getTable();
            }
            if (null == column) {
                column = manager.getIdentifierColumn();
            }
        }
        CrudEntity<?> found = null;
        for (var candidate : entities_) {
            if (candidate.createManager(datasource_).getTable().equalsIgnoreCase(table) &&
                candidate.getIdentifierColumn().equalsIgnoreCase(column)) {
                if (found != null) {
                    return null;
                }
                found = candidate;
            }
        }
        return found;
    }

    CrudRoutes routes(CrudEntity<?> entity) {
        return routes_.get(entity.getSlug());
    }

    static class CrudRoutes {
        Route browse;
        Route add;
        Route edit;
        Route delete;
        Route move;
        Route download;
        final Map<String, Route> actions = new LinkedHashMap<>();
        final Map<String, Route> pages = new LinkedHashMap<>();
    }
}
