/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.crud.exceptions.*;
import rife.engine.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configures how a single bean class is administered.
 * <p>An instance of this class is handed to the lambda of
 * {@link CrudAdmin#entity(Class, CrudEntityBuilder)}, so that you
 * can tailor the administration of that entity without having to subclass
 * anything.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudAdmin
 * @since 1.11.0
 */
public class CrudEntityOptions<T> {
    private String slug_ = null;
    private String label_ = null;
    private final Map<String, String> help_ = new LinkedHashMap<>();
    private final Map<String, List<String>> sections_ = new LinkedHashMap<>();
    private final Map<String, CrudColumnRenderer<T>> columns_ = new LinkedHashMap<>();
    private String labelPlural_ = null;
    private String table_ = null;
    private String role_ = null;
    private int pageSize_ = 20;
    private CrudCondition<T> deletable_ = null;
    private CrudCondition<T> editable_ = null;
    private boolean addable_ = true;
    private boolean movable_ = true;
    private CrudCondition<T> movableCondition_ = null;
    private final Map<String, Map<String, String>> valueLabels_ = new LinkedHashMap<>();
    private final Map<String, CrudChoices> choices_ = new LinkedHashMap<>();
    private final List<CrudAction<T>> actions_ = new ArrayList<>();
    private final List<CrudPageEntry<T>> pages_ = new ArrayList<>();
    private final List<RowLink<T>> rowLinks_ = new ArrayList<>();
    private String sortBy_ = null;
    private boolean sortDescending_ = false;
    private final List<String> searched_ = new ArrayList<>();
    private final List<String> filters_ = new ArrayList<>();
    private final List<String> secondary_ = new ArrayList<>();
    private final List<String> details_ = new ArrayList<>();
    private java.util.function.Function<Context, String> summary_ = null;
    private String emptyText_ = null;
    private final List<CrudPrepareHook<T>> prepares_ = new ArrayList<>();
    private final Map<String, CrudFileStore<T>> fileStores_ = new LinkedHashMap<>();
    private final Map<String, CrudFileView<T>> fileViews_ = new LinkedHashMap<>();
    private final Map<String, String> fileTypes_ = new LinkedHashMap<>();
    private final List<CrudCommitHook<T>> addCommits_ = new ArrayList<>();
    private final List<CrudCommitHook<T>> updateCommits_ = new ArrayList<>();
    private final List<CrudCommitHook<T>> deleteCommits_ = new ArrayList<>();
    private final List<CrudBeforeHook<T>> beforeAdds_ = new ArrayList<>();
    private final List<CrudAfterHook<T>> afterAdds_ = new ArrayList<>();
    private final List<CrudBeforeHook<T>> beforeUpdates_ = new ArrayList<>();
    private final List<CrudAfterHook<T>> afterUpdates_ = new ArrayList<>();
    private final List<CrudBeforeHook<T>> beforeDeletes_ = new ArrayList<>();
    private final List<CrudAfterHook<T>> afterDeletes_ = new ArrayList<>();
    private final List<CrudBeforeMoveHook> beforeMoves_ = new ArrayList<>();
    private final List<CrudAfterMoveHook> afterMoves_ = new ArrayList<>();
    private CrudEntityOptions<T> source_ = null;
    private boolean registered_ = false;

    /**
     * Creates new options with the defaults of every setting.
     *
     * @since 1.11.0
     */
    public CrudEntityOptions() {
    }

    CrudEntityOptions(CrudEntityOptions<T> other) {
        slug_ = other.slug_;
        label_ = other.label_;
        help_.putAll(other.help_);
        other.sections_.forEach((section, properties) -> sections_.put(section, new ArrayList<>(properties)));
        columns_.putAll(other.columns_);
        labelPlural_ = other.labelPlural_;
        table_ = other.table_;
        role_ = other.role_;
        pageSize_ = other.pageSize_;
        deletable_ = other.deletable_;
        editable_ = other.editable_;
        addable_ = other.addable_;
        movable_ = other.movable_;
        movableCondition_ = other.movableCondition_;
        other.valueLabels_.forEach((property, labels) -> valueLabels_.put(property, new LinkedHashMap<>(labels)));
        choices_.putAll(other.choices_);
        // the actions themselves are kept, since an action is allowed to be
        // a class of its own and copying one into a plain action would leave
        // whatever it does behind
        // changing one afterwards is refused by the registration instead
        actions_.addAll(other.actions_);
        pages_.addAll(other.pages_);
        rowLinks_.addAll(other.rowLinks_);
        sortBy_ = other.sortBy_;
        sortDescending_ = other.sortDescending_;
        searched_.addAll(other.searched_);
        filters_.addAll(other.filters_);
        secondary_.addAll(other.secondary_);
        details_.addAll(other.details_);
        summary_ = other.summary_;
        emptyText_ = other.emptyText_;
        prepares_.addAll(other.prepares_);
        fileStores_.putAll(other.fileStores_);
        fileViews_.putAll(other.fileViews_);
        fileTypes_.putAll(other.fileTypes_);
        addCommits_.addAll(other.addCommits_);
        updateCommits_.addAll(other.updateCommits_);
        deleteCommits_.addAll(other.deleteCommits_);
        beforeAdds_.addAll(other.beforeAdds_);
        afterAdds_.addAll(other.afterAdds_);
        beforeUpdates_.addAll(other.beforeUpdates_);
        afterUpdates_.addAll(other.afterUpdates_);
        beforeDeletes_.addAll(other.beforeDeletes_);
        afterDeletes_.addAll(other.afterDeletes_);
        beforeMoves_.addAll(other.beforeMoves_);
        afterMoves_.addAll(other.afterMoves_);
        source_ = other;
    }

    // refuses every further change to these options and to the ones that
    // they were copied from, which is done once a registration has actually
    // succeeded so that a failed one leaves its caller with a configuration
    // that can still be corrected
    void register() {
        registered_ = true;
        for (var action : actions_) {
            action.register();
        }
        if (source_ != null) {
            source_.registered_ = true;
            for (var action : source_.actions_) {
                action.register();
            }
        }
    }

    // refuses a change that comes too late to have any effect
    private void verifyChangeable() {
        if (registered_) {
            throw new ConfigurationRegisteredException("options of this entity");
        }
    }

    /**
     * Sets the URL slug that the routes of this entity are mounted on.
     * <p>This defaults to the uncapitalized simple name of the bean class.
     *
     * @param slug the URL slug of this entity
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> slug(String slug) {
        verifyChangeable();
        if (null == slug) throw new IllegalArgumentException("slug can't be null.");
        // the slug ends up in the URL of every operation of this entity
        if (!CrudEntity.isValidUrlPart(slug)) {
            throw new InvalidSlugException(slug);
        }

        slug_ = slug;
        return this;
    }

    /**
     * Says what a property is for, underneath the field that enters it.
     * <p>The constraints of a property say what a value of it has to be,
     * while this says what it means, which is what somebody filling in a
     * form has to know:
     * <pre>.entity(Article.class, e -&gt; e
     *    .help("slug", "This is what the address of the article ends with."))</pre>
     * <p>Help for a property that no form of the entity enters would never
     * show, so it's refused when the entity is registered.
     *
     * @param property the property to say something about
     * @param text     what to say about it
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> help(String property, String text) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");
        if (null == text) throw new IllegalArgumentException("text can't be null.");

        help_.put(property, text);
        return this;
    }

    String help(String property) {
        return help_.get(property);
    }

    Map<String, String> getHelp() {
        return help_;
    }

    /**
     * Groups properties into a titled section of the form.
     * <p>The fields of a section sit together inside a box that carries the
     * label, in the order that they're listed here, and the sections follow
     * each other in the order that they were declared. The properties that
     * no section claims keep their place at the top of the form:
     * <pre>.entity(Article.class, e -&gt; e
     *    .section("Content", "title", "body")
     *    .section("Publication", "status", "featured"))</pre>
     * <p>A property belongs to a single section, and a section that lists
     * one that another section already claims is refused, like one that no
     * form of the entity enters is when the entity is registered.
     *
     * @param label      the label that the section carries
     * @param properties the properties that make up the section
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> section(String label, String... properties) {
        verifyChangeable();
        if (null == label) throw new IllegalArgumentException("label can't be null.");
        if (label.isBlank()) throw new IllegalArgumentException("label can't be blank.");
        if (null == properties || 0 == properties.length) throw new IllegalArgumentException("properties can't be empty.");
        // two sections with the same label read as one section, while their
        // fields would still be split between two boxes
        if (sections_.containsKey(label)) {
            throw new DuplicateSectionException(label);
        }

        var section = new ArrayList<String>();
        for (var property : properties) {
            if (null == property) throw new IllegalArgumentException("property can't be null.");
            // a property that two sections claim would show its field twice,
            // where a submission only fills in one of them
            for (var declared : sections_.entrySet()) {
                if (declared.getValue().contains(property)) {
                    throw new PropertyInMultipleSectionsException(property, declared.getKey());
                }
            }
            if (section.contains(property)) {
                throw new PropertyInMultipleSectionsException(property, label);
            }
            section.add(property);
        }

        sections_.put(label, section);
        return this;
    }

    Map<String, List<String>> getSections() {
        return sections_;
    }

    /**
     * Renders a column of the browse table differently from how its value
     * would show.
     * <p>The renderer is executed for every cell of its column and returns
     * what that cell shows, so a status can be a badge instead of text:
     * <pre>.entity(Article.class, e -&gt; e
     *    .column("status", (c, article, value) -&gt; CrudCell.badge(value, article.getStatus())))</pre>
     * <p>Only what the cell shows changes, the header and the place of the
     * column stay what the constraints made them. The value shows the same
     * way in the details on the pages that ask before a deletion or an
     * action, and above the edit form. A property that only the
     * {@linkplain #details details} show can have a renderer too. A file
     * always shows as a link that downloads it, so a renderer for it throws
     * an {@link rife.crud.exceptions.UndisplayablePropertyException}.
     *
     * @param property the property whose column is rendered
     * @param renderer the renderer that decides what its cells show
     * @return this options instance
     * @see CrudColumnRenderer
     * @see CrudCell
     * @since 1.11.0
     */
    public CrudEntityOptions<T> column(String property, CrudColumnRenderer<T> renderer) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");
        if (null == renderer) throw new IllegalArgumentException("renderer can't be null.");

        columns_.put(property, renderer);
        return this;
    }

    CrudColumnRenderer<T> column(String property) {
        return columns_.get(property);
    }

    Map<String, CrudColumnRenderer<T>> getColumns() {
        return columns_;
    }

    /**
     * Sets the label that is displayed for this entity.
     * <p>This defaults to the simple name of the bean class.
     *
     * @param label the display label of this entity
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> label(String label) {
        verifyChangeable();
        if (null == label) throw new IllegalArgumentException("label can't be null.");
        if (label.isBlank()) throw new IllegalArgumentException("label can't be blank.");

        label_ = label;
        return this;
    }

    /**
     * Sets the label that is displayed for several instances of this entity.
     * <p>This defaults to the singular label with an {@code s} appended to
     * it, which is what the titles and the messages that talk about more
     * than one instance use.
     *
     * @param labelPlural the plural display label of this entity
     * @return this options instance
     * @see #label(String)
     * @since 1.11.0
     */
    public CrudEntityOptions<T> labelPlural(String labelPlural) {
        verifyChangeable();
        if (null == labelPlural) throw new IllegalArgumentException("labelPlural can't be null.");
        if (labelPlural.isBlank()) throw new IllegalArgumentException("labelPlural can't be blank.");

        labelPlural_ = labelPlural;
        return this;
    }

    /**
     * Sets the database table that the instances of this entity are stored
     * in.
     * <p>This defaults to the table that the query manager derives from the
     * bean class, and it makes it possible to administer the same bean class
     * in several tables.
     *
     * @param table the name of the database table
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> table(String table) {
        verifyChangeable();
        if (null == table) throw new IllegalArgumentException("table can't be null.");
        // the name ends up in the generated queries, where anything else
        // fails at the first request instead of at configuration
        if (!table.matches("[a-zA-Z_][a-zA-Z0-9_]*")) {
            throw new IllegalArgumentException("The table name '" + table + "' isn't usable, use letters, digits and underscores without a leading digit.");
        }

        table_ = table;
        return this;
    }

    /**
     * Sets the authentication role that this entity belongs to.
     * <p>The dashboard and the menu will only show this entity to the users
     * that have this role, and its operations refuse the requests of the
     * others, so that its routes can't be reached by typing their URL
     * either. This relies on an authentication element having established
     * the identity of the request beforehand, which you do by mounting the
     * administration inside a group that is preceded by one.
     *
     * @param role the name of the authentication role
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> role(String role) {
        verifyChangeable();

        role_ = role;
        return this;
    }

    /**
     * Sets the number of instances that are shown on a single browse page.
     * <p>This defaults to {@code 20}.
     *
     * @param pageSize the number of instances per page
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> pageSize(int pageSize) {
        verifyChangeable();
        if (pageSize < 1) throw new IllegalArgumentException("pageSize has to be positive.");
        pageSize_ = pageSize;
        return this;
    }

    /**
     * Sets the condition that decides whether an instance can be deleted.
     * <p>The delete button is only shown for the instances that the
     * condition accepts, and the condition is evaluated again when the
     * deletion is submitted, so that a refused instance can't be deleted
     * through a forged request. That happens once the deletion holds the row
     * of the instance, or its list on an entity that is ordered manually, on
     * the instance as it is stored at that moment.
     *
     * @param deletable the condition that accepts the deletable instances
     * @return this options instance
     * @see CrudCondition
     * @since 1.11.0
     */
    public CrudEntityOptions<T> deletable(CrudCondition<T> deletable) {
        verifyChangeable();

        deletable_ = deletable;
        return this;
    }

    /**
     * Sets the condition that decides whether an instance can be edited.
     * <p>The edit button is only shown for the instances that the condition
     * accepts, and the condition is evaluated again when the edit form is
     * opened and when it's submitted, so that a refused instance can't be
     * changed through a forged request. The submission is evaluated once the
     * update holds the row of the instance, or its list on an entity that is
     * ordered manually, on the instance as it is stored at that moment.
     * <p>A many-to-many link changes the instances at both of its ends, so
     * the condition also decides about the links to an instance from the
     * other side: the checkbox of a refused instance is disabled, and an
     * instance that's linked to a refused one isn't deleted. The same goes
     * for deleting an instance whose {@code manyToOneAssociation()}
     * collection holds a refused one, since that clears its reference.
     *
     * @param editable the condition that accepts the editable instances
     * @return this options instance
     * @see CrudCondition
     * @since 1.11.0
     */
    public CrudEntityOptions<T> editable(CrudCondition<T> editable) {
        verifyChangeable();

        editable_ = editable;
        return this;
    }

    /**
     * Sets whether instances can be added.
     * <p>When they can't, the add button isn't shown and the add route
     * refuses every request.
     *
     * @param addable {@code true} when instances can be added; or
     *                <p>{@code false} when they can't
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> addable(boolean addable) {
        verifyChangeable();

        addable_ = addable;
        return this;
    }

    /**
     * Sets whether the instances of an entity that is ordered manually can
     * be moved.
     * <p>When they can't, the move buttons aren't shown and the move route
     * refuses every request.
     *
     * @param movable {@code true} when instances can be moved; or
     *                <p>{@code false} when they can't
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> movable(boolean movable) {
        verifyChangeable();

        movable_ = movable;
        return this;
    }

    /**
     * Sets the condition that decides whether an instance of an entity that
     * is ordered manually can change places.
     * <p>A move exchanges an instance with its neighbour, so both have to be
     * accepted: an instance that the condition refuses stays where it is,
     * and its neighbours can't be moved past it either. The move buttons
     * that would do that aren't offered, and the condition is evaluated
     * again on both instances once the move holds their list.
     *
     * @param movable the condition that accepts the instances that can change
     *                places
     * @return this options instance
     * @see CrudCondition
     * @since 1.11.0
     */
    public CrudEntityOptions<T> movable(CrudCondition<T> movable) {
        verifyChangeable();

        movableCondition_ = movable;
        return this;
    }

    /**
     * Makes the instances of this entity readable only.
     * <p>Nothing can be added, edited, deleted or moved anymore, while the
     * custom actions of the entity remain available, since they're declared
     * one by one.
     *
     * @return this options instance
     * @see #addable(boolean)
     * @see #editable(CrudCondition)
     * @see #deletable(CrudCondition)
     * @see #movable(boolean)
     * @since 1.11.0
     */
    public CrudEntityOptions<T> readOnly() {
        verifyChangeable();

        addable_ = false;
        movable_ = false;
        editable_ = (c, instance) -> false;
        deletable_ = (c, instance) -> false;
        return this;
    }

    /**
     * Gives the values of a property the labels that the pages show for
     * them.
     * <p>This applies to a property whose values are fixed, which is one
     * that is constrained to a list or that holds an enum. The select of its
     * field offers the labels while it still submits the values, and the
     * table, the details and the hints about simultaneous changes show the
     * labels too. The labels of an enum go by the names of its constants. A
     * value without a label is shown as it is. A search finds a text value
     * by its label, and sorting goes by the values that the database holds.
     *
     * @param property the name of the property
     * @param labels   the labels, by the value that each of them stands for
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> valueLabels(String property, Map<String, String> labels) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");
        if (null == labels) throw new IllegalArgumentException("labels can't be null.");
        for (var entry : labels.entrySet()) {
            if (null == entry.getKey() || null == entry.getValue() || entry.getValue().isBlank()) {
                throw new IllegalArgumentException("The labels of the '" + property + "' property can't hold a null value or a blank label.");
            }
        }

        valueLabels_.put(property, new LinkedHashMap<>(labels));
        return this;
    }

    /**
     * Offers the values that a property can be given in a select, when they
     * come from somewhere else than its constraints:
     * <pre>.choices("sku", c -&gt; products.namesBySku())</pre>
     * <p>The property has to hold text or a whole number, be entered by a
     * form, and not have its values fixed by an enum or an {@code inList}
     * constraint. A relationship that goes by a text column can only be
     * entered this way.
     * <p>The select offers the labels in the order of the map, and the table,
     * the details and the hints about simultaneous changes show them too. A
     * submitted value has to be one of the choices. A stored value that isn't
     * offered anymore is kept until another one is chosen. A search finds a
     * text value by its label, and sorting goes by the values that the
     * database holds.
     *
     * @param property the name of the property
     * @param choices  provides the labels, by the value that each of them
     *                 stands for
     * @return this options instance
     * @see #valueLabels(String, Map)
     * @since 1.11.0
     */
    public CrudEntityOptions<T> choices(String property, CrudChoices choices) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");
        if (null == choices) throw new IllegalArgumentException("choices can't be null.");

        choices_.put(property, choices);
        return this;
    }

    Map<String, CrudChoices> choices() {
        return choices_;
    }

    /**
     * Adds a custom action that is performed on a single instance.
     * <p>The action shows up as a button in the actions column of the browse
     * table, and it's performed through a POST request, just like the
     * operations that this administration provides itself.
     *
     * @param name    the name of the action, which is used in its URL
     * @param label   the label of the action's button
     * @param handler the handler that performs the action
     * @return this options instance
     * @see CrudAction
     * @since 1.11.0
     */
    public CrudEntityOptions<T> action(String name, String label, CrudActionHandler<T> handler) {
        return action(new CrudAction<>(name, label, handler, null, false));
    }

    /**
     * Adds a custom action that is performed on a single instance, with
     * additional configuration.
     *
     * @param name    the name of the action, which is used in its URL
     * @param label   the label of the action's button
     * @param handler the handler that performs the action
     * @param options the builder that configures the action
     * @return this options instance
     * @see CrudAction
     * @since 1.11.0
     */
    public CrudEntityOptions<T> action(String name, String label, CrudActionHandler<T> handler, CrudActionBuilder<T> options) {
        verifyChangeable();
        if (null == options) throw new IllegalArgumentException("options can't be null.");

        var action = new CrudAction<>(name, label, handler, null, false);
        options.build(action);
        return action(action);
    }

    /**
     * Adds a custom action that is performed on a single instance.
     * <p>Providing the action as an instance makes it possible to keep it in
     * its own class, together with the rules that decide when it applies.
     *
     * @param action the action to add
     * @return this options instance
     * @see CrudAction
     * @see #action(String, String, CrudActionHandler)
     * @since 1.11.0
     */
    public CrudEntityOptions<T> action(CrudAction<T> action) {
        verifyChangeable();
        if (null == action) throw new IllegalArgumentException("action can't be null.");
        // two actions with the same name would be mounted on the same URL,
        // where the button of one of them performs the other one
        for (var registered : actions_) {
            if (registered.getName().equals(action.getName())) {
                throw new DuplicateActionNameException(action.getName());
            }
        }

        actions_.add(action);
        return this;
    }

    /**
     * Adds a page of your own to this entity, which a button next to the
     * one that adds an instance opens.
     * <p>The page is shown inside the administration and restricted to the
     * role of the entity, so the handler only decides its title and its
     * content:
     * <pre>.entity(Article.class, e -&gt; e
     *    .page("stats", "Statistics", (c, page) -&gt; page.content(statsHtml())))</pre>
     * <p>It answers both {@code GET} and {@code POST}, so it can show a form
     * of its own that is submitted to it again.
     *
     * @param name    the name of the page, which is used in its URL
     * @param label   the label of its button, and its title by default
     * @param handler the handler that decides what the page shows
     * @return this options instance
     * @see CrudPage
     * @since 1.11.0
     */
    public CrudEntityOptions<T> page(String name, String label, CrudPageHandler<T> handler) {
        return page(new CrudPageEntry<>(name, label, handler, null, false));
    }

    /**
     * Adds a page of your own about a single instance of this entity, which
     * a button on every row opens, and on the edit page of each instance.
     * <p>{@link CrudPage#instance()} provides the instance as it's stored:
     * <pre>.entity(Article.class, e -&gt; e
     *    .rowPage("history", "History", (c, page) -&gt; page
     *        .title("History of " + page.instance().getTitle())
     *        .content(historyHtml(page.instance()))))</pre>
     *
     * @param name    the name of the page, which is used in its URL
     * @param label   the label of its button, and its title by default
     * @param handler the handler that decides what the page shows
     * @return this options instance
     * @see CrudPage
     * @since 1.11.0
     */
    public CrudEntityOptions<T> rowPage(String name, String label, CrudPageHandler<T> handler) {
        return page(new CrudPageEntry<>(name, label, handler, null, true));
    }

    /**
     * Adds a page of your own about a single instance of this entity, which
     * a button opens on the rows that the condition accepts, and on their
     * edit pages.
     * <p>The page refuses the instances that the condition doesn't accept,
     * so that typing its URL doesn't reach them either.
     *
     * @param name        the name of the page, which is used in its URL
     * @param label       the label of its button, and its title by default
     * @param visibleWhen the condition that decides which rows get the page
     * @param handler     the handler that decides what the page shows
     * @return this options instance
     * @see #rowPage(String, String, CrudPageHandler)
     * @since 1.11.0
     */
    public CrudEntityOptions<T> rowPage(String name, String label, CrudCondition<T> visibleWhen, CrudPageHandler<T> handler) {
        if (null == visibleWhen) throw new IllegalArgumentException("visibleWhen can't be null.");
        return page(new CrudPageEntry<>(name, label, handler, visibleWhen, true));
    }

    private CrudEntityOptions<T> page(CrudPageEntry<T> page) {
        verifyChangeable();
        // a page of the entity and a page of a row share their URL, which
        // the identifier of the row only follows
        for (var registered : pages_) {
            if (registered.name().equals(page.name())) {
                throw new DuplicatePageNameException(page.name());
            }
        }
        pages_.add(page);
        return this;
    }

    List<CrudPageEntry<T>> pages() {
        return Collections.unmodifiableList(pages_);
    }

    record RowLink<T>(String label, CrudLink<T> link, boolean newTab) {
    }

    /**
     * Adds a link to every row of the browse table and to the edit page of
     * each instance, which can lead anywhere, also outside the administration.
     * <p>It's a plain link, so it can be opened in a new tab and shows
     * where it leads. A row that the link returns {@code null} for doesn't
     * get it:
     * <pre>.rowLink("View", (c, model) -&gt; model.isPublished() ? "/models/" + encodeUrl(model.getSlug()) : null)</pre>
     * <p>The URL is written as it is returned, on the list and on the edit
     * page, so start it with {@code /} or a scheme, or build it with
     * {@code c.urlFor}, since a relative one leads somewhere else from each
     * page. Encode the values of the instance that you put into it, for instance through
     * {@link rife.tools.StringUtils#encodeUrl}. A URL with a scheme other
     * than {@code http}, {@code https}, {@code mailto} or {@code tel} isn't
     * shown, so a website that users stored themselves can't run script
     * from the list, like with {@code javascript:}.
     *
     * @param label the label of the link
     * @param link  decides where the link of each row leads
     * @return this options instance
     * @see CrudLink
     * @since 1.11.0
     */
    public CrudEntityOptions<T> rowLink(String label, CrudLink<T> link) {
        return rowLink(label, link, false);
    }

    /**
     * Adds a link to every row of the browse table and to the edit page of
     * each instance, like {@link #rowLink(String, CrudLink)}, that opens in
     * a new tab so that the administration stays where it was.
     * <p>The link says so to screen readers.
     *
     * @param label the label of the link
     * @param link  decides where the link of each row leads
     * @return this options instance
     * @see CrudLink
     * @since 1.11.0
     */
    public CrudEntityOptions<T> rowLinkInNewTab(String label, CrudLink<T> link) {
        return rowLink(label, link, true);
    }

    private CrudEntityOptions<T> rowLink(String label, CrudLink<T> link, boolean newTab) {
        verifyChangeable();
        if (null == label) throw new IllegalArgumentException("label can't be null.");
        if (label.isBlank()) throw new IllegalArgumentException("label can't be blank.");
        if (null == link) throw new IllegalArgumentException("link can't be null.");

        rowLinks_.add(new RowLink<>(label, link, newTab));
        return this;
    }

    List<RowLink<T>> rowLinks() {
        return Collections.unmodifiableList(rowLinks_);
    }

    /**
     * Sets the order that the browse table opens in, with the lowest values
     * first:
     * <pre>.sortBy("title")</pre>
     * <p>Clicking the header of a column still sorts by that column. The
     * property has to be stored in the database, but it doesn't have to be
     * listed. Sorting by a file throws an
     * {@link rife.crud.exceptions.UndisplayablePropertyException}. An entity
     * whose instances are ordered manually always opens in that order, so
     * registering one with this set throws a
     * {@link rife.crud.exceptions.SortByOrderedEntityException}. The list
     * opens in one order, so calling this again replaces it. Without this,
     * the list opens in the
     * {@linkplain rife.validation.ConstrainedBean#defaultOrder(String) default order}
     * of the bean, if it has one.
     *
     * @param property the property that the table is sorted by
     * @return this options instance
     * @see #sortByDescending(String)
     * @since 1.11.0
     */
    public CrudEntityOptions<T> sortBy(String property) {
        return sortBy(property, false);
    }

    /**
     * Sets the order that the browse table opens in, with the highest values
     * first, so that the newest instances can come first:
     * <pre>.sortByDescending("posted")</pre>
     * <p>This works like {@link #sortBy(String)}.
     *
     * @param property the property that the table is sorted by
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> sortByDescending(String property) {
        return sortBy(property, true);
    }

    private CrudEntityOptions<T> sortBy(String property, boolean descending) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");

        sortBy_ = property;
        sortDescending_ = descending;
        return this;
    }

    String sortBy() {
        return sortBy_;
    }

    boolean isSortDescending() {
        return sortDescending_;
    }

    /**
     * Makes the search of the browse table look through text properties
     * that it doesn't show, as well as through the text columns that it
     * does show:
     * <pre>.searchAlso("body")</pre>
     * <p>The properties have to hold text that is stored in the database. A
     * text column that the table shows is always searched.
     *
     * @param properties the properties that are searched as well
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> searchAlso(String... properties) {
        verifyChangeable();
        if (null == properties || 0 == properties.length) throw new IllegalArgumentException("properties can't be empty.");
        for (var property : properties) {
            if (null == property) throw new IllegalArgumentException("property can't be null.");
            if (!searched_.contains(property)) {
                searched_.add(property);
            }
        }
        return this;
    }

    List<String> searched() {
        return Collections.unmodifiableList(searched_);
    }

    /**
     * Offers filters on the browse table, with a link for each value of a
     * property, so that the table can show only the hidden instances, for
     * example:
     * <pre>.filterBy("status", "featured")</pre>
     * <p>Each property has to be a boolean, an enum, have an
     * {@code inList} constraint, or refer to an instance of another entity of
     * this administration, and be stored in the database, but it
     * doesn't have to be listed. Its values
     * read as their labels, and a reference offers the names of the
     * instances in a select. A filter works together with the search, the
     * sorting and the other filters.
     *
     * @param properties the properties that the table can be filtered on
     * @return this options instance
     * @see #valueLabels
     * @since 1.11.0
     */
    public CrudEntityOptions<T> filterBy(String... properties) {
        verifyChangeable();
        if (null == properties || 0 == properties.length) throw new IllegalArgumentException("properties can't be empty.");
        for (var property : properties) {
            if (null == property) throw new IllegalArgumentException("property can't be null.");
            if (!filters_.contains(property)) {
                filters_.add(property);
            }
        }
        return this;
    }

    List<String> filters() {
        return Collections.unmodifiableList(filters_);
    }

    /**
     * Marks columns of the browse table as less important, so that they
     * make room for the others at the widths between a phone and a large
     * screen.
     * <p>These columns are hidden while the window is between the width of
     * a phone, {@code 34rem}, and {@code 64rem}, and the details of an
     * instance and the cards on a phone still show them. The properties have
     * to be listed.
     *
     * @param properties the columns that are less important
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> secondaryColumns(String... properties) {
        verifyChangeable();
        if (null == properties || 0 == properties.length) throw new IllegalArgumentException("properties can't be empty.");
        for (var property : properties) {
            if (null == property) throw new IllegalArgumentException("property can't be null.");
            if (!secondary_.contains(property)) {
                secondary_.add(property);
            }
        }
        return this;
    }

    List<String> secondaryColumns() {
        return Collections.unmodifiableList(secondary_);
    }

    /**
     * Shows more properties in the details of an instance, above the edit
     * form and on the pages that ask before a deletion or an action, after
     * the ones that the browse table lists:
     * <pre>.details("ipAddress", "userAgent")</pre>
     * <p>The details above the edit form leave out the properties that the
     * form enters itself. A long text shows its first lines, with a button
     * that opens all of it over the page.
     * <p>A property that the administration can't show, like a list, throws
     * an {@link rife.crud.exceptions.UndisplayablePropertyException}, and so
     * does a file, which is listed to show it.
     *
     * @param properties the properties that the details show as well
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> details(String... properties) {
        verifyChangeable();
        if (null == properties || 0 == properties.length) throw new IllegalArgumentException("properties can't be empty.");
        for (var property : properties) {
            if (null == property) throw new IllegalArgumentException("property can't be null.");
            if (!details_.contains(property)) {
                details_.add(property);
            }
        }
        return this;
    }

    List<String> details() {
        return Collections.unmodifiableList(details_);
    }

    /**
     * Adds a line to the card of this entity on the overview, under its
     * number of instances.
     * <p>The line is written for each request, so it can say what needs
     * attention right now:
     * <pre>.summary(c -&gt; hiddenCount() + " hidden")</pre>
     *
     * @param summary the function that writes the line for a request,
     *                which can return {@code null} for no line
     * @return this options instance
     * @see CrudAdmin#dashboard(java.util.function.Function)
     * @since 1.11.0
     */
    public CrudEntityOptions<T> summary(java.util.function.Function<Context, String> summary) {
        verifyChangeable();
        if (null == summary) throw new IllegalArgumentException("summary can't be null.");

        summary_ = summary;
        return this;
    }

    java.util.function.Function<Context, String> summary() {
        return summary_;
    }

    /**
     * Sets what the list of this entity says while it has no instances,
     * instead of "Nothing here yet.", for instance what will be there and
     * how it gets there:
     * <pre>.empty("When a visitor reports a model, it shows here.")</pre>
     *
     * @param text the text, which is shown as it is written
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> empty(String text) {
        verifyChangeable();
        if (null == text) throw new IllegalArgumentException("text can't be null.");
        if (text.isBlank()) throw new IllegalArgumentException("text can't be blank.");

        emptyText_ = text;
        return this;
    }

    String emptyText() {
        return emptyText_;
    }

    /**
     * Keeps the files of a property somewhere else than in a column of the
     * instance, like on disk.
     * <p>A property with a {@code file} constraint is entered through a
     * file field. Without a file store, it holds the content of the file in
     * a {@code byte[]}, which is stored in its own column. With one, the
     * property holds what the row keeps of the file, like its type or where
     * it was stored, and the file store checks, stores, downloads and
     * removes the file itself. The browser says which type a file has, so
     * only keep a type that's safe to serve again:
     * <pre>.fileStore("recording", new CrudFileStore&lt;&gt;() {
     *     public String check(Context c, Preset preset, UploadedFile file) {
     *         var type = file.getContentType();
     *         if (!"audio/mpeg".equals(type) &amp;&amp; !"audio/wav".equals(type)) return "A recording has to be an MP3 or a WAV file.";
     *         if (file.getFile().length() &gt; 8 * 1024 * 1024) return "A recording can be 8 MB at most.";
     *         preset.setRecording(type);
     *         return null;
     *     }
     *     public void store(Context c, Preset preset, UploadedFile file) throws IOException {
     *         demos.write(preset.getId(), file.getFile());
     *     }
     *     public void download(Context c, Preset preset) {
     *         c.redirect("/presets/" + preset.getSlug() + "/demo");
     *     }
     *     public void remove(Context c, Preset preset) throws IOException {
     *         demos.delete(preset.getId());
     *     }
     * })</pre>
     * <p>The property has to be saved in the database and of a type that can
     * be {@code null}, since it says whether a file is stored. See {@link CrudFileStore} for when each
     * method runs.
     *
     * @param property the property with a {@code file} constraint
     * @param store    keeps the files of the property
     * @return this options instance
     * @see CrudFileStore
     * @since 1.11.0
     */
    public CrudEntityOptions<T> fileStore(String property, CrudFileStore<T> store) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");
        if (null == store) throw new IllegalArgumentException("store can't be null.");

        fileStores_.put(property, store);
        return this;
    }

    Map<String, CrudFileStore<T>> fileStores() {
        return Collections.unmodifiableMap(fileStores_);
    }

    /**
     * Decides what the edit form shows of a file that's stored, like an
     * image or a player for a recording, instead of the text that says
     * which file is stored.
     * <p>This works for a file in a {@code byte[]} and for one that a
     * {@link #fileStore file store} keeps. The form still adds the Download
     * link and the Remove checkbox. See {@link CrudFileView} for a view that
     * shows or plays the file itself. A template keeps the markup out of the
     * code:
     * <pre>.showFile("recording", (c, preset, downloadUrl) -&gt; {
     *     var t = c.template("admin.recording");
     *     t.setValueEncoded("src", downloadUrl);
     *     return CrudCell.html(t);
     * })</pre>
     *
     * @param property the property with a {@code file} constraint
     * @param view     decides what the form shows of the file
     * @return this options instance
     * @see CrudFileView
     * @since 1.11.0
     */
    public CrudEntityOptions<T> showFile(String property, CrudFileView<T> view) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");
        if (null == view) throw new IllegalArgumentException("view can't be null.");

        fileViews_.put(property, view);
        return this;
    }

    Map<String, CrudFileView<T>> fileViews() {
        return Collections.unmodifiableMap(fileViews_);
    }

    /**
     * Sets the types of file that the file picker of a property offers.
     * <p>Each type is a media type like {@code audio/mpeg}, a group of
     * them like {@code audio/*}, or an extension like {@code .wav}, which
     * the form gives to the browser as the {@code accept} attribute of the
     * file field. The browser only uses them to limit what can be picked,
     * and anyone can still send another file, so a
     * {@link #fileStore file store} still checks what it receives:
     * <pre>.fileTypes("recording", "audio/*")</pre>
     *
     * @param property the property with a {@code file} constraint
     * @param types    the types that the file picker offers
     * @return this options instance
     * @since 1.11.0
     */
    public CrudEntityOptions<T> fileTypes(String property, String... types) {
        verifyChangeable();
        if (null == property) throw new IllegalArgumentException("property can't be null.");
        if (null == types || 0 == types.length) throw new IllegalArgumentException("types can't be empty.");
        for (var type : types) {
            if (null == type || type.isBlank()) throw new IllegalArgumentException("a type can't be blank.");
        }

        fileTypes_.put(property, String.join(",", types));
        return this;
    }

    Map<String, String> fileTypes() {
        return Collections.unmodifiableMap(fileTypes_);
    }

    /**
     * Adds a hook that prepares an instance after the form of an addition
     * or an update was read into it, and before it's validated.
     * <p>Values that are worked out from what was entered go here, so that
     * they're validated and stored with the rest. The hook runs before the
     * validation, so a value can still be missing:
     * <pre>.prepare((c, model) -&gt; model.setSearchText(Objects.toString(model.getName(), "") + " " + Objects.toString(model.getTags(), "")))</pre>
     * <p>On an addition the identifier of the instance is {@code -1}, so a
     * hook can tell an addition from an update:
     * <pre>.prepare((c, model) -&gt; {
     *    if (model.getId() &lt; 0) model.setCreated(new Date());
     *    model.setUpdated(new Date());
     *})</pre>
     * <p>Hooks can be added several times and run in the order they were
     * added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudPrepareHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> prepare(CrudPrepareHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        prepares_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right before an instance is added.
     * <p>The hook runs after the submission was validated, and it can refuse
     * the addition by returning the message that the add form redisplays.
     * Hooks can be added several times and run in the order they were added,
     * where the first refusal wins.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudBeforeHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> beforeAdd(CrudBeforeHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        beforeAdds_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right after an instance was added.
     * <p>The hook runs inside the transaction of the addition, after the
     * administration verified what actually reached the database, so
     * throwing from it takes the addition back. Hooks can be added several
     * times and run in the order they were added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudAfterHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> afterAdd(CrudAfterHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        afterAdds_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right before an instance is updated.
     * <p>The hook runs after the submission was validated, and it can refuse
     * the update by returning the message that the edit form redisplays.
     * It runs inside the transaction of the update, on an instance that
     * holds what was submitted for the fields of the form and what is stored
     * right then for the properties that the form doesn't enter.
     * Hooks can be added several times and run in the order they were added,
     * where the first refusal wins.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudBeforeHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> beforeUpdate(CrudBeforeHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        beforeUpdates_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right after an instance was updated.
     * <p>The hook runs inside the transaction of the update, after the
     * administration verified what actually reached the database, so
     * throwing from it takes the update back. Hooks can be added several
     * times and run in the order they were added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudAfterHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> afterUpdate(CrudAfterHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        afterUpdates_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right before an instance is deleted.
     * <p>The hook can refuse the deletion by returning the message that the
     * browse page displays instead of performing it. Hooks can be added
     * several times and run in the order they were added, where the first
     * refusal wins.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudBeforeHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> beforeDelete(CrudBeforeHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        beforeDeletes_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right after an instance was deleted.
     * <p>The hook runs inside the transaction of the deletion, so throwing
     * from it takes the deletion back. Hooks can be added several times and
     * run in the order they were added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudAfterHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> afterDelete(CrudAfterHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        afterDeletes_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed once the transaction of an addition has
     * committed.
     * <p>Work outside the database that must only happen when the addition is
     * certain goes here. A hook that throws is logged, the hooks after it
     * still run, and the user is told that the addition succeeded but that the
     * work after it failed. Hooks can be added several times and run in the
     * order they were added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudCommitHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> afterAddCommit(CrudCommitHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        addCommits_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed once the transaction of an update has
     * committed.
     * <p>Work outside the database that must only happen when the update is
     * certain goes here. A hook that throws is logged, the hooks after it
     * still run, and the user is told that the update succeeded but that the
     * work after it failed. Hooks can be added several times and run in the
     * order they were added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudCommitHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> afterUpdateCommit(CrudCommitHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        updateCommits_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed once the transaction of a deletion has
     * committed.
     * <p>Work outside the database that must only happen when the deletion is
     * certain goes here. A hook that throws is logged, the hooks after it
     * still run, and the user is told that the deletion succeeded but that the
     * work after it failed. Hooks can be added several times and run in the
     * order they were added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudCommitHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> afterDeleteCommit(CrudCommitHook<T> hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        deleteCommits_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right before an instance is moved.
     * <p>The hook can refuse the move by returning the message that the
     * browse page displays instead of performing it. Hooks can be added
     * several times and run in the order they were added, where the first
     * refusal wins.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudBeforeMoveHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> beforeMove(CrudBeforeMoveHook hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        beforeMoves_.add(hook);
        return this;
    }

    /**
     * Adds a hook that is executed right after an instance was moved.
     * <p>The hook runs while the list that the instance moved in is still
     * being held, so throwing from it takes the move back. Hooks can be
     * added several times and run in the order they were added.
     *
     * @param hook the hook to add
     * @return this options instance
     * @see CrudAfterMoveHook
     * @since 1.11.0
     */
    public CrudEntityOptions<T> afterMove(CrudAfterMoveHook hook) {
        verifyChangeable();
        if (null == hook) throw new IllegalArgumentException("hook can't be null.");

        afterMoves_.add(hook);
        return this;
    }

    String slug() {
        return slug_;
    }

    String label() {
        return label_;
    }

    String labelPlural() {
        return labelPlural_;
    }

    String table() {
        return table_;
    }

    /**
     * Retrieves the authentication role that this entity belongs to.
     *
     * @return the name of the authentication role; or
     * <p>{@code null} when this entity isn't restricted to a role
     * @since 1.11.0
     */
    public String getRole() {
        return role_;
    }

    /**
     * Retrieves the number of instances that are shown on a single browse
     * page.
     *
     * @return the number of instances per page
     * @since 1.11.0
     */
    public int getPageSize() {
        return pageSize_;
    }

    /**
     * Indicates whether an instance can be deleted.
     *
     * @param context  the context of the current request
     * @param instance the instance to evaluate
     * @return {@code true} when the instance can be deleted; or
     * <p>{@code false} when it can't
     * @since 1.11.0
     */
    public boolean isDeletable(Context context, T instance) {
        return deletable_ == null || deletable_.accepts(context, instance);
    }

    /**
     * Indicates whether an instance can be edited.
     *
     * @param context  the context of the current request
     * @param instance the instance to evaluate
     * @return {@code true} when the instance can be edited; or
     * <p>{@code false} when it can't
     * @since 1.11.0
     */
    public boolean isEditable(Context context, T instance) {
        return editable_ == null || editable_.accepts(context, instance);
    }

    boolean hasEditableCondition() {
        return editable_ != null;
    }

    /**
     * Indicates whether instances can be added.
     *
     * @return {@code true} when instances can be added; or
     * <p>{@code false} when they can't
     * @since 1.11.0
     */
    public boolean isAddable() {
        return addable_;
    }

    /**
     * Indicates whether the instances of an entity that is ordered manually
     * can be moved.
     *
     * @return {@code true} when instances can be moved; or
     * <p>{@code false} when they can't
     * @since 1.11.0
     */
    public boolean isMovable() {
        return movable_;
    }

    /**
     * Indicates whether an instance of an entity that is ordered manually
     * can change places.
     *
     * @param context  the context of the current request
     * @param instance the instance to evaluate
     * @return {@code true} when the instance can change places; or
     * <p>{@code false} when it can't
     * @since 1.11.0
     */
    public boolean isMovable(Context context, T instance) {
        return movable_ && (movableCondition_ == null || movableCondition_.accepts(context, instance));
    }

    boolean hasMovableCondition() {
        return movableCondition_ != null;
    }

    /**
     * Retrieves the labels of the values of a property.
     *
     * @param property the name of the property
     * @return the labels, by the value that each of them stands for; or
     * <p>an empty map when the values of the property have no labels
     * @see #valueLabels(String, Map)
     * @since 1.11.0
     */
    public Map<String, String> getValueLabels(String property) {
        var labels = valueLabels_.get(property);
        return labels == null ? Map.of() : Collections.unmodifiableMap(labels);
    }

    Map<String, Map<String, String>> valueLabels() {
        return valueLabels_;
    }

    /**
     * Retrieves the custom actions of this entity.
     *
     * @return the custom actions
     * @since 1.11.0
     */
    public List<CrudAction<T>> getActions() {
        return Collections.unmodifiableList(actions_);
    }

    /**
     * Retrieves the hooks that are executed once an addition has committed.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudCommitHook<T>> getAfterAddCommitHooks() {
        return Collections.unmodifiableList(addCommits_);
    }

    /**
     * Retrieves the hooks that are executed once an update has committed.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudCommitHook<T>> getAfterUpdateCommitHooks() {
        return Collections.unmodifiableList(updateCommits_);
    }

    /**
     * Retrieves the hooks that are executed once a deletion has committed.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudCommitHook<T>> getAfterDeleteCommitHooks() {
        return Collections.unmodifiableList(deleteCommits_);
    }

    /**
     * Retrieves the hooks that prepare an instance before it's validated.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudPrepareHook<T>> getPrepareHooks() {
        return Collections.unmodifiableList(prepares_);
    }

    /**
     * Retrieves the hooks that are executed right before an instance is
     * added.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudBeforeHook<T>> getBeforeAddHooks() {
        return Collections.unmodifiableList(beforeAdds_);
    }

    /**
     * Retrieves the hooks that are executed right after an instance was
     * added.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudAfterHook<T>> getAfterAddHooks() {
        return Collections.unmodifiableList(afterAdds_);
    }

    /**
     * Retrieves the hooks that are executed right before an instance is
     * updated.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudBeforeHook<T>> getBeforeUpdateHooks() {
        return Collections.unmodifiableList(beforeUpdates_);
    }

    /**
     * Retrieves the hooks that are executed right after an instance was
     * updated.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudAfterHook<T>> getAfterUpdateHooks() {
        return Collections.unmodifiableList(afterUpdates_);
    }

    /**
     * Retrieves the hooks that are executed right before an instance is
     * deleted.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudBeforeHook<T>> getBeforeDeleteHooks() {
        return Collections.unmodifiableList(beforeDeletes_);
    }

    /**
     * Retrieves the hooks that are executed right after an instance was
     * deleted.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudAfterHook<T>> getAfterDeleteHooks() {
        return Collections.unmodifiableList(afterDeletes_);
    }

    /**
     * Retrieves the hooks that are executed right before an instance is
     * moved.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudBeforeMoveHook> getBeforeMoveHooks() {
        return Collections.unmodifiableList(beforeMoves_);
    }

    /**
     * Retrieves the hooks that are executed right after an instance was
     * moved.
     *
     * @return the hooks, in the order that they were added
     * @since 1.11.0
     */
    public List<CrudAfterMoveHook> getAfterMoveHooks() {
        return Collections.unmodifiableList(afterMoves_);
    }
}
