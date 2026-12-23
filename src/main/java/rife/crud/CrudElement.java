/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.cmf.dam.OrdinalSequence;
import rife.crud.exceptions.*;
import rife.database.DbQueryManager;
import rife.database.exceptions.DatabaseException;
import rife.database.exceptions.RollbackException;
import rife.database.TransactionUserWithoutResult;
import rife.database.queries.Update;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.Context;
import rife.engine.UploadedFile;
import rife.engine.Element;
import rife.template.Template;
import rife.tools.BeanUtils;
import rife.tools.Convert;
import rife.tools.InnerClassException;
import rife.tools.exceptions.BeanUtilsException;
import rife.tools.exceptions.ControlFlowRuntimeException;
import rife.validation.Validated;
import rife.validation.ValidationError;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Provides what the operations of an administration have in common.
 * <p>Every operation renders its content into the same page shell, so that
 * the navigation, the flash messages and the styling are identical
 * throughout the administration.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public abstract class CrudElement<T> implements Element {
    static final String FLASH_ATTRIBUTE = "rife.crud.flash";
    static final String REFUSAL_ATTRIBUTE = "rife.crud.refusal";
    static final String IDENTITY_ATTRIBUTE = "rife.crud.identity";
    static final String FLASH_SHOWN_ATTRIBUTE = "rife.crud.flash.shown";
    static final String FLASH_GOOD = "good";
    static final String FLASH_WARN = "warn";
    static final String FLASH_ERROR = "error";

    // the values of the page that every operation fills in, which are the
    // only ones that more than one of them has to agree about
    static final String CONTENT_VALUE = "crud:content";
    static final String FORM_TITLE_VALUE = "crud:formTitle";
    static final String FORM_URL_VALUE = "crud:formUrl";
    static final String CANCEL_URL_VALUE = "crud:cancelUrl";
    static final String SUBMIT_LABEL_VALUE = "crud:submitLabel";

    protected final CrudAdmin admin_;
    protected final CrudEntity<T> entity_;

    protected CrudElement(CrudAdmin admin, CrudEntity<T> entity) {
        admin_ = admin;
        entity_ = entity;
    }

    /**
     * Refuses the request when the entity is restricted to a role that the
     * user doesn't have, and performs the operation otherwise.
     *
     * @param c the context of the current request
     * @see #perform(Context)
     * @since 1.11.0
     */
    public final void process(Context c)
    throws Exception {
        try {
            if (entity_ != null && !isVisible(c, entity_)) {
                forbidden(c);
                return;
            }
            perform(c);
        } finally {
            // the engine only removes an uploaded file when the server stops
            for (var files : c.files().values()) {
                for (var file : files) {
                    if (file != null) {
                        file.close();
                    }
                }
            }
        }
    }

    /**
     * Performs the operation that this element provides.
     *
     * @param c the context of the current request
     * @throws Exception when the operation couldn't be performed
     * @since 1.11.0
     */
    protected abstract void perform(Context c)
    throws Exception;

    private void forbidden(Context c) {
        c.setStatus(403);
        var t = page(c);
        pageTitle(c, t, text(c, "crud.forbidden.title"));
        t.setValueEncoded("crud:forbiddenText", entitiesText(c, "crud.forbidden.text"));
        t.setBlock(CONTENT_VALUE, "crud:forbidden");
        c.print(t);
    }

    // a text of the administration in the language of the request
    String text(Context c, String key, Object... values) {
        return admin_.textsFor(c).get(key, values);
    }

    /**
     * Creates the page template of this administration and fills in
     * everything that every page shows.
     *
     * @param c the context of the current request
     * @return the page template
     * @since 1.11.0
     */
    protected Template page(Context c) {
        var t = admin_.textsFor(c).apply(c.template("crud.page"));
        t.setValueEncoded("crud:title", admin_.title(c));
        t.setValueEncoded("crud:pageTitle", admin_.title(c));

        if (admin_.environment() != null) {
            t.setValueEncoded("crud:environmentName", admin_.environment());
            t.setBlock("crud:environment", "crud:environment:present");
        }

        // the url of it holds the host that the request carried, which is
        // nothing that this page decided
        t.setValueEncoded("crud:styleUrl", c.urlFor(admin_.styleRoute()));
        // what an application adds is written as it stands, since it's the
        // application's own and not anything that arrived with a request
        t.setValue("crud:head", admin_.head(c));
        // the slug lets the styles of an application reach one entity without
        // reaching the others, while the kind of page says which of them is
        // being looked at, since an addition and a change are the same form
        var slug = entitySlug();
        t.setValueEncoded("crud:entityClass", slug == null ? "" : " crud-entity-" + slug);
        t.setValueEncoded("crud:pageClass", " crud-page-" + pageKind());

        var dashboard_url = c.urlFor(admin_.getDashboardRoute()).toString();
        t.setValueEncoded("crud:dashboardUrl", dashboard_url);

        // the entities and the pages, by the name that a group of the menu
        // knows them by, in the order that they were added
        var entries = new LinkedHashMap<String, String>();
        for (var registered : admin_.getEntities()) {
            if (isVisible(c, registered)) {
                entries.put(registered.getSlug(), menuItem(t, registered.getLabelPlural(),
                    c.urlFor(admin_.routes(registered).browse).toString(), registered.getSlug().equals(entitySlug())));
            }
        }
        for (var page : admin_.pages()) {
            entries.put(page.name(), menuItem(t, page.label(),
                c.urlFor(admin_.pageRoute(page.name())).toString(), page.name().equals(currentPageName())));
        }

        var menu = new StringBuilder(menuItem(t, text(c, "crud.overview"), dashboard_url, "dashboard".equals(pageKind())));
        var groups = admin_.menuGroups();
        var grouped = new HashSet<String>();
        groups.values().forEach(grouped::addAll);
        for (var entry : entries.entrySet()) {
            if (!grouped.contains(entry.getKey())) {
                menu.append(entry.getValue());
            }
        }
        var index = 0;
        for (var group : groups.entrySet()) {
            index++;
            var items = new StringBuilder();
            for (var name : group.getValue()) {
                if (entries.containsKey(name)) {
                    items.append(entries.get(name));
                }
            }
            // a group with nothing that the user can see is left out
            if (items.isEmpty()) {
                continue;
            }
            t.setValueEncoded("crud:menuGroupLabel", group.getKey());
            t.setValue("crud:menuGroupIndex", index);
            t.setValue("crud:menuGroupItems", items.toString());
            menu.append(t.getBlock("crud:menuGroup"));
        }
        t.setValue("crud:menu", menu.toString());

        // the links lead out of the administration, like a way to log out,
        // so they're kept apart from what it administers
        // appended rather than rendered to text, since the form of a link
        // that only takes a post gets its token when the page is printed
        if (!admin_.links().isEmpty()) {
            for (var link : admin_.links().entrySet()) {
                t.setValueEncoded("crud:menuLabel", link.getKey());
                t.setValueEncoded("crud:menuUrl", link.getValue().apply(c));
                t.appendBlock("crud:linkItems", admin_.isPostLink(link.getKey()) ? "crud:linkItem:post" : "crud:linkItem");
            }
            t.setBlock("crud:links", "crud:links:present");
        }

        var flash = c.attribute(FLASH_SHOWN_ATTRIBUTE);
        if (null == flash) {
            var session = c.session(false);
            flash = session == null ? null : session.attribute(FLASH_ATTRIBUTE);
            if (flash != null) {
                // taking it out of the session makes it show only once, so
                // it's kept with the request in case this page is rendered
                // more than once while handling it
                session.removeAttribute(FLASH_ATTRIBUTE);
                c.setAttribute(FLASH_SHOWN_ATTRIBUTE, flash);
            }
        }
        if (flash != null) {
            var stored = String.valueOf(flash);
            var separator = stored.indexOf(':');
            var kind = stored.substring(0, separator);
            t.setValueEncoded("crud:flashKind", kind);
            // what went wrong interrupts, while what went well waits its turn
            t.setValueEncoded("crud:flashRole", FLASH_GOOD.equals(kind) ? "status" : "alert");
            t.setValueEncoded("crud:flashMessage", stored.substring(separator + 1));
            t.setBlock("crud:flash", "crud:flash:present");
        }

        return t;
    }

    /**
     * Names the page in the title of the browser, together with the title of
     * the administration, the way the {@code crud.pageTitle} text puts them.
     *
     * @param c       the context of the current request
     * @param t       the page template
     * @param heading what the page shows
     * @since 1.11.0
     */
    protected void pageTitle(Context c, Template t, String heading) {
        if (!t.hasValueId("crud:title") || !t.isValueSet("crud:title")) {
            t.setValueEncoded("crud:pageTitle", heading);
            return;
        }
        // the title of the administration is already encoded in the page
        var marker = "\u0000";
        var text = text(c, "crud.pageTitle", heading, marker);
        var at = text.indexOf(marker);
        var encoder = t.getEncoder();
        if (at < 0) {
            t.setValue("crud:pageTitle", encoder.encode(text));
        } else {
            t.setValue("crud:pageTitle", encoder.encode(text.substring(0, at)) + t.getValue("crud:title") + encoder.encode(text.substring(at + marker.length())));
        }
    }

    /**
     * Stores a message that is shown on the next page that is rendered, to
     * say that an operation succeeded.
     *
     * @param c       the context of the current request
     * @param message the message to show
     * @since 1.11.0
     */
    protected void flash(Context c, String message) {
        flash(c, FLASH_GOOD, message);
    }

    /**
     * Stores a message that is shown on the next page that is rendered, to
     * say that an operation didn't happen.
     *
     * @param c       the context of the current request
     * @param message the message to show
     * @since 1.11.0
     */
    protected void warn(Context c, String message) {
        flash(c, FLASH_WARN, message);
    }

    // the kind is kept with the message as text, so that the session holds
    // nothing that it might not be able to store
    void flash(Context c, String kind, String message) {
        c.session().setAttribute(FLASH_ATTRIBUTE, kind + ":" + message);
    }

    // the classes of a column, by property and by the kind of value it holds
    String columnClass(String property) {
        return "crud-col-" + property + " crud-type-" + (null == referenced(property) && !entity_.getOptions().choices().containsKey(property) ? entity_.valueKind(property) : "reference");
    }

    // what a page shows for the value of a property, as markup, with the text
    // that it reads as, which is null for markup that a renderer wrote
    record Shown(String markup, String text) {
    }

    private String menuItem(Template t, String label, String url, boolean current) {
        t.setValueEncoded("crud:menuLabel", label);
        t.setValueEncoded("crud:menuUrl", url);
        if (current) {
            t.setBlock("crud:menuCurrent", "crud:menuCurrent:present");
        } else {
            t.blankValue("crud:menuCurrent");
        }
        return t.getBlock("crud:menuItem");
    }

    // a value reads the same in the table, in the details of a confirmation
    // and above the edit form
    Shown shown(Context c, Template t, T instance, String property) {
        if (entity_.isFile(property)) {
            return shownFile(c, t, instance, property, entity_.rawValue(instance, property) != null, null);
        }
        var value = entity_.formattedValue(instance, property, admin_.textsFor(c));
        var picked = entity_.isPicking(property) ? pickedInstances(c, instance, property) : null;
        var more = 0;
        if (picked != null && picked.size() > RELATED_SHOWN) {
            more = picked.size() - RELATED_SHOWN;
            picked = picked.subList(0, RELATED_SHOWN);
        }
        var referenced = null == picked ? referencedInstance(c, instance, property) : null;
        var displayed = picked != null ? andMore(c, namesOf(c, picked), more) : null == referenced || givenLabel(c, entity_, instance, property) != null ? displayed(c, entity_, instance, property) : referenced.name();
        var renderer = entity_.getOptions().column(property);
        var cell = renderer == null ? null : renderer.render(c, instance, displayed);
        if (null == cell) {
            if (picked != null) {
                var markup = new StringBuilder();
                for (var item : picked) {
                    if (!markup.isEmpty()) {
                        markup.append(t.getEncoder().encode(text(c, "crud.list.separator")));
                    }
                    t.setValueEncoded("crud:shownText", item.name());
                    if (item.editUrl() != null) {
                        t.setValueEncoded("crud:referenceUrl", item.editUrl());
                        markup.append(t.getBlock("crud:shown:reference"));
                    } else {
                        markup.append(t.getBlock("crud:shown:text"));
                    }
                }
                return new Shown(andMore(c, markup.toString(), more, t.getEncoder()), displayed);
            }
            t.setValueEncoded("crud:shownText", displayed);
            if (referenced != null && referenced.editUrl() != null) {
                t.setValueEncoded("crud:referenceUrl", referenced.editUrl());
                return new Shown(t.getBlock("crud:shown:reference"), displayed);
            }
            if ("bool".equals(entity_.valueKind(property)) && !displayed.equals(value)) {
                t.setValue("crud:boolClass", "true".equals(value) ? "yes" : "no");
                return new Shown(t.getBlock("crud:shown:bool"), displayed);
            }
            return new Shown(t.getBlock("crud:shown:text"), displayed);
        }
        return shownCell(c, t, cell);
    }

    Shown shownCell(Context c, Template t, CrudCell cell) {
        return switch (cell.kind()) {
            case TEXT -> {
                t.setValueEncoded("crud:shownText", cell.content());
                yield new Shown(t.getBlock("crud:shown:text"), cell.content());
            }
            case BADGE -> {
                t.setValueEncoded("crud:shownText", cell.content());
                if (cell.style() != null) {
                    t.setValueEncoded("crud:badgeStyleName", cell.style());
                    t.setBlock("crud:badgeStyle", "crud:badgeStyle:present");
                } else {
                    t.blankValue("crud:badgeStyle");
                }
                yield new Shown(t.getBlock("crud:shown:badge"), cell.content());
            }
            // markup renders as it is, encoding it is the renderer's
            // responsibility
            case HTML -> {
                t.setValue("crud:shownHtml", cell.content());
                yield new Shown(t.getBlock("crud:shown:html"), cell.text());
            }
            case TEMPLATE -> {
                t.setValue("crud:shownHtml", c.processTemplate(cell.template()).getContent());
                yield new Shown(t.getBlock("crud:shown:html"), cell.text());
            }
        };
    }

    // a stored file shows a link that downloads it, which the list offers
    // without reading the file, so it's told whether there is one; in a
    // row, the link names the row as well, since every row has one
    Shown shownFile(Context c, Template t, T instance, String property, boolean stored, String rowName) {
        if (!stored) {
            t.setValueEncoded("crud:shownText", "");
            return new Shown(t.getBlock("crud:shown:text"), "");
        }
        t.setValueEncoded("crud:downloadUrl", c.urlFor(admin_.routes(entity_).download).pathInfo(property + "/" + entity_.identifierValue(instance)));
        var label = entity_.getPropertyLabel(property);
        t.setValueEncoded("crud:shownText", null == rowName ?
            text(c, "crud.file.downloadLabel", label) :
            text(c, "crud.file.downloadRowLabel", label, rowName));
        return new Shown(t.getBlock("crud:shown:file"), text(c, "crud.file.download"));
    }

    // the text that a value shows, without its markup, or null when a
    // renderer writes markup without saying what it reads as
    String shownText(Context c, T instance, String property) {
        return shownText(c, entity_, instance, property);
    }

    <R> String shownText(Context c, CrudEntity<R> entity, R instance, String property) {
        var displayed = displayed(c, entity, instance, property);
        var renderer = entity.getOptions().column(property);
        var cell = renderer == null ? null : renderer.render(c, instance, displayed);
        if (null == cell) {
            return displayed;
        }
        return cell.kind() == CrudCell.Kind.HTML || cell.kind() == CrudCell.Kind.TEMPLATE ? cell.text() : cell.content();
    }

    // the row is named by the first text that it shows, as it shows it,
    // since a number, an answer or a date doesn't say which row it is; the
    // identifier is always a number
    // trimming also drops the control characters, like the one that an
    // unset char holds
    String nameOf(Context c, T instance) {
        var property = namingProperty(c, instance);
        return null == property ? null : shownText(c, instance, property);
    }

    // the column whose text names an instance
    String namingProperty(Context c, T instance) {
        return namingProperty(c, entity_, instance);
    }

    <R> String namingProperty(Context c, CrudEntity<R> entity, R instance) {
        for (var property : entity.getListedProperties()) {
            if ("text".equals(entity.valueKind(property))) {
                var text = shownText(c, entity, instance, property);
                if (text != null && !text.trim().isEmpty()) {
                    return property;
                }
            }
        }
        return null;
    }

    // names an instance for a message that is read on another page, where
    // the row that it was about isn't in front of the reader anymore
    String named(Context c, T instance) {
        var name = nameOf(c, instance);
        return null == name ?
            identified(c, entity_, String.valueOf(entity_.identifierValue(instance))) :
            text(c, "crud.named", entity_.getLabel(), name, lowered(c, "crud.named", entity_.getLabel()));
    }

    // the entity that a property of this one refers to, see CrudAdmin
    CrudEntity<?> referenced(String property) {
        return admin_.referencedEntity(entity_, property);
    }

    // a column that refers to other instances shows their names while it
    // stores their identifiers, so sorting on it would look arbitrary
    boolean sortable(String property) {
        return entity_.isSortable(property) && null == referenced(property);
    }

    // another instance as a page shows it, by its name, with the address of
    // its edit page when the user can edit it there
    record Referenced(String name, String editUrl) {
    }

    // an option that picks another instance, which is locked when the user
    // can't edit that instance, since a link between two instances changes
    // both of them
    record Choice(String value, String label, boolean locked) {
    }

    private static final String REFERENCES_ATTRIBUTE = "rife.crud.references";

    // the instance that a property refers to, or null when the property
    // doesn't refer to an entity of this administration or holds nothing;
    // a page that lists many rows refers to the same instances again and
    // again, so they're read once per request
    Referenced referencedInstance(Context c, T instance, String property) {
        var related = referenced(property);
        if (null == related) {
            return null;
        }
        var number = entity_.referenceValue(instance, property);
        if (null == number) {
            return null;
        }
        @SuppressWarnings("unchecked")
        var cache = (java.util.Map<String, Referenced>) c.attribute(REFERENCES_ATTRIBUTE);
        if (null == cache) {
            cache = new java.util.HashMap<>();
            c.setAttribute(REFERENCES_ATTRIBUTE, cache);
        }
        var key = related.getSlug() + "\n" + number.longValue();
        var result = cache.get(key);
        if (null == result) {
            result = describe(c, related, number.longValue());
            cache.put(key, result);
        }
        return result;
    }

    // a deletion takes the links of an instance along, which changes the
    // instances at their other ends, so it's refused while one of those
    // can't be changed by the user
    String lockedLinksRefusal(Context c, T instance) {
        var locked = lockedNames(c, instance, false);
        if (locked.isEmpty()) {
            return null;
        }
        // a row of an entity that the user can't see is counted, not named
        var names = new ArrayList<String>();
        for (var name : locked) {
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        if (names.isEmpty()) {
            return text(c, "crud.delete.lockedCount", named(c, instance), locked.size());
        }
        var linked = String.join(text(c, "crud.list.separator"), names.subList(0, Math.min(names.size(), RELATED_SHOWN)));
        var more = locked.size() - Math.min(names.size(), RELATED_SHOWN);
        return text(c, "crud.delete.locked", named(c, instance), andMore(c, linked, more));
    }

    boolean hasLockedLinks(Context c, T instance) {
        return !lockedNames(c, instance, true).isEmpty();
    }

    // a deletion changes the rows of the links of a relationship to several,
    // and clears the references of the rows that a collection declared with
    // manyToOneAssociation() holds, both decided by the table they are in
    private List<String> lockedNames(Context c, T instance, boolean first) {
        var names = new java.util.LinkedHashMap<String, String>();
        for (var property : entity_.pickingProperties()) {
            var table = admin_.tableOf(entity_.pickedClass(property));
            var showing = showing(c, table);
            if (null == showing) {
                continue;
            }
            for (var held : entity_.pickedHeld(instance, property)) {
                if (addLocked(c, names, table, showing, held) && first) {
                    return new ArrayList<>(names.values());
                }
            }
        }
        for (var cleared : clearedReferences()) {
            var showing = showing(c, cleared.table());
            if (null == showing) {
                continue;
            }
            // the list only needs to know whether one is locked, which
            // stops at the first without loading the others
            if (!pointing(showing.get(0), cleared.column(), entity_.identifierValue(instance), first,
                held -> !(addLocked(c, names, cleared.table(), showing, held) && first))) {
                return new ArrayList<>(names.values());
            }
        }
        return new ArrayList<>(names.values());
    }

    // the entities that show the rows of a table, or null when none does or
    // when the user may edit every row through one of them
    private List<CrudEntity<?>> showing(Context c, String table) {
        var result = admin_.entitiesOfTable(table);
        for (var entity : result) {
            if (isVisible(c, entity) && !entity.getOptions().hasEditableCondition()) {
                return null;
            }
        }
        return result.isEmpty() ? null : result;
    }

    private boolean addLocked(Context c, java.util.Map<String, String> names, String table, List<CrudEntity<?>> showing, Object held) {
        var key = table.toLowerCase() + "#" + heldIdentifier(held);
        var name = lockedName(c, key, showing, held);
        if (null == name) {
            return false;
        }
        names.put(key, name.isEmpty() ? name : text(c, "crud.quoted", name));
        return true;
    }

    // false when next asked to stop; looking for the first locked row
    // starts with one row, since that often decides
    private <R> boolean pointing(CrudEntity<R> entity, String column, int identifier, boolean first, java.util.function.Predicate<Object> next) {
        var manager = entity.createManager(admin_.datasource());
        var size = first ? 1 : POINTING_BATCH;
        for (var offset = 0; ; offset += size, size = Math.min(size * 4, POINTING_BATCH)) {
            var batch = manager.restore(entity.restoreQueryWithoutFiles(manager).where(column, "=", identifier)
                .orderBy(manager.getIdentifierColumn()).limit(size).offset(offset));
            for (var held : batch) {
                if (!next.test(held)) {
                    return false;
                }
            }
            if (batch.size() < size) {
                return true;
            }
        }
    }

    private static final int POINTING_BATCH = 100;

    private record Cleared(String table, String column) {
    }

    private List<Cleared> cleared_ = null;

    // the tables and columns of the references that a deletion clears, as
    // core's delete finds them from the collections of the deleted bean
    private List<Cleared> clearedReferences() {
        if (cleared_ != null) {
            return cleared_;
        }
        var result = new ArrayList<Cleared>();
        var associations = entity_.associationProperties();
        if (!associations.isEmpty()) {
            var declarations = rife.database.querymanagers.generic.GenericQueryManagerRelationalUtils.obtainManyToOneAssociationDeclarations(
                entity_.createManager(admin_.datasource()), rife.validation.ConstrainedUtils.getConstrainedInstance(entity_.getBeanClass()));
            for (var property : associations) {
                var declaration = declarations.get(property);
                if (null == declaration) {
                    continue;
                }
                var main_class = declaration.getMainType();
                var table = admin_.tableOf(main_class);
                var column = rife.database.querymanagers.generic.GenericQueryManagerRelationalUtils.generateManyToOneJoinColumnName(
                    rife.validation.ConstrainedUtils.getConstrainedInstance(main_class), declaration.getMainProperty(), declaration.getMainDeclaration());
                result.add(new Cleared(table, column));
            }
        }
        cleared_ = List.copyOf(result);
        return cleared_;
    }

    // the pages and links of an instance, as buttons in crud:rowActions,
    // returning how many there are
    int appendRowPages(Context c, rife.template.Template t, T instance, int id, java.util.Map<String, String[]> state, String rowName) {
        var routes = admin_.routes(entity_);
        var count = 0;
        for (var page : entity_.getOptions().pages()) {
            if (!page.row() || !page.isVisible(c, instance)) {
                continue;
            }
            t.setValueEncoded("crud:rowPageUrl", c.urlFor(routes.pages.get(page.name())).pathInfo(String.valueOf(id)).params(state));
            t.setValueEncoded("crud:rowPageLabel", page.label());
            t.setValueEncoded("crud:rowActionLabel", text(c, "crud.browse.rowActionLabel", page.label(), rowName));
            t.appendBlock("crud:rowActions", "crud:rowPage");
            count++;
        }
        for (var link : entity_.getOptions().rowLinks()) {
            var url = link.link().url(c, instance);
            if (null == url || !CrudBrowse.isSafeLink(url)) {
                continue;
            }
            t.setValueEncoded("crud:rowPageUrl", url);
            t.setValueEncoded("crud:rowPageLabel", link.label());
            t.setValueEncoded("crud:rowActionLabel", text(c, link.newTab() ? "crud.browse.newTabLabel" : "crud.browse.rowActionLabel", link.label(), rowName));
            t.appendBlock("crud:rowActions", link.newTab() ? "crud:rowLink:newTab" : "crud:rowPage");
            count++;
        }
        return count;
    }

    private static final String LOCKED_ATTRIBUTE = "rife.crud.locked";

    // the name of a linked instance that the user can't change, or null,
    // which every row of a page asks about the instances it links to
    // a row is locked when none of the entities that show it lets the user
    // edit it, and is named through the first of them that the user can see,
    // or empty when there's none
    private String lockedName(Context c, String key, List<CrudEntity<?>> showing, Object held) {
        @SuppressWarnings("unchecked")
        var cache = (java.util.Map<String, java.util.Optional<String>>) c.attribute(LOCKED_ATTRIBUTE);
        if (null == cache) {
            cache = new java.util.HashMap<>();
            c.setAttribute(LOCKED_ATTRIBUTE, cache);
        }
        return cache.computeIfAbsent(key, k -> {
            String name = null;
            var found = false;
            for (var entity : showing) {
                var verdict = lockedIn(c, entity, held);
                if (null == verdict) {
                    continue;
                }
                if (verdict.isEmpty()) {
                    return java.util.Optional.empty();
                }
                found = true;
                if (null == name && isVisible(c, entity)) {
                    name = verdict.get();
                }
            }
            return found ? java.util.Optional.of(null == name ? "" : name) : java.util.Optional.<String>empty();
        }).orElse(null);
    }

    // null when the entity doesn't have the row, empty when the user may
    // edit it, otherwise its name
    private <R> java.util.Optional<String> lockedIn(Context c, CrudEntity<R> entity, Object held) {
        var identifier = heldIdentifier(held);
        var instance = asRelated(entity, held);
        if (null == instance && identifier >= Integer.MIN_VALUE && identifier <= Integer.MAX_VALUE) {
            instance = entity.restoreWithoutFiles(entity.createManager(admin_.datasource()), (int) identifier);
        }
        if (null == instance) {
            return null;
        }
        if (isVisible(c, entity) && entity.getOptions().isEditable(c, instance)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(nameOf(c, entity, instance));
    }

    // the instances that a relationship to several holds, by their names and
    // in the order of those names, or by their identifiers when their
    // entity isn't in the administration
    List<Referenced> pickedInstances(Context c, T instance, String property) {
        var related = referenced(property);
        var result = new ArrayList<Referenced>();
        if (null == related) {
            for (var identifier : entity_.pickedIdentifiers(instance, property)) {
                result.add(new Referenced(String.valueOf(identifier), null));
            }
            return result;
        }
        @SuppressWarnings("unchecked")
        var cache = (java.util.Map<String, Referenced>) c.attribute(REFERENCES_ATTRIBUTE);
        if (null == cache) {
            cache = new java.util.HashMap<>();
            c.setAttribute(REFERENCES_ATTRIBUTE, cache);
        }
        for (var held : entity_.pickedHeld(instance, property)) {
            result.add(cache.computeIfAbsent(related.getSlug() + "\n" + heldIdentifier(held), key -> describeHeld(c, related, held)));
        }
        var collator = java.text.Collator.getInstance(rife.tools.Localization.getLocale());
        result.sort((one, other) -> collator.compare(one.name(), other.name()));
        return result;
    }

    private static long heldIdentifier(Object held) {
        return ((Number) CrudEntity.identifierOf(held)).longValue();
    }

    // the entity is matched to a relationship by its table, so another bean
    // class on that table is read through the entity itself instead
    private static <R> R asRelated(CrudEntity<R> related, Object held) {
        return related.getBeanClass().isInstance(held) ? related.getBeanClass().cast(held) : null;
    }

    private <R> Referenced describeHeld(Context c, CrudEntity<R> related, Object held) {
        var instance = asRelated(related, held);
        if (null == instance) {
            return describe(c, related, heldIdentifier(held));
        }
        String url = null;
        if (isVisible(c, related) && related.getOptions().isEditable(c, instance)) {
            url = c.urlFor(admin_.routes(related).edit).pathInfo(String.valueOf(related.identifierValue(instance))).toString();
        }
        return new Referenced(nameOf(c, related, instance), url);
    }

    // the names of the first of them, then how many more there are
    String cappedNamesOf(Context c, List<Referenced> picked) {
        if (picked.size() <= RELATED_SHOWN) {
            return namesOf(c, picked);
        }
        return andMore(c, namesOf(c, picked.subList(0, RELATED_SHOWN)), picked.size() - RELATED_SHOWN);
    }

    private String andMore(Context c, String names, int more) {
        return andMore(c, names, more, text -> text);
    }

    // the names are markup already, so only the text around them is encoded
    private String andMore(Context c, String markup, int more, rife.template.TemplateEncoder encoder) {
        return andMore(c, markup, more, encoder::encode);
    }

    private String andMore(Context c, String names, int more, java.util.function.UnaryOperator<String> encode) {
        if (more <= 0) {
            return names;
        }
        var marker = "\u0000";
        var text = text(c, "crud.list.andMore", marker, more);
        var at = text.indexOf(marker);
        // a text that leaves the names out is shown after them
        if (at < 0) {
            return names + encode.apply(text(c, "crud.list.separator") + text);
        }
        return encode.apply(text.substring(0, at)) + names + encode.apply(text.substring(at + marker.length()));
    }

    private String namesOf(Context c, List<Referenced> picked) {
        var names = new ArrayList<String>();
        for (var item : picked) {
            names.add(item.name());
        }
        return String.join(text(c, "crud.list.separator"), names);
    }

    private <R> Referenced describe(Context c, CrudEntity<R> related, long identifier) {
        R found = null;
        if (identifier >= Integer.MIN_VALUE && identifier <= Integer.MAX_VALUE) {
            found = related.restoreWithoutFiles(related.createManager(admin_.datasource()), (int) identifier);
        }
        // a row that's gone still shows what's stored, as it did before
        if (null == found) {
            return new Referenced(String.valueOf(identifier), null);
        }
        String url = null;
        if (isVisible(c, related) && related.getOptions().isEditable(c, found)) {
            url = c.urlFor(admin_.routes(related).edit).pathInfo(String.valueOf(identifier)).toString();
        }
        return new Referenced(nameOf(c, related, found), url);
    }

    private static final String GIVEN_CHOICES_ATTRIBUTE = "rife.crud.givenChoices";

    // the values that the options provide for a property, by their labels,
    // or null when they don't
    java.util.Map<String, String> givenChoices(Context c, CrudEntity<?> entity, String property) {
        var choices = entity.getOptions().choices().get(property);
        if (null == choices) {
            return null;
        }
        @SuppressWarnings("unchecked")
        var cache = (java.util.Map<String, java.util.Map<String, String>>) c.attribute(GIVEN_CHOICES_ATTRIBUTE);
        if (null == cache) {
            cache = new java.util.HashMap<>();
            c.setAttribute(GIVEN_CHOICES_ATTRIBUTE, cache);
        }
        var key = entity.getSlug() + "\n" + property;
        var result = cache.get(key);
        if (null == result) {
            result = new LinkedHashMap<>();
            var given = choices.choices(c);
            if (given != null) {
                for (var choice : given.entrySet()) {
                    if (null == choice.getKey()) {
                        throw new IllegalArgumentException("The choices of the '" + property + "' property can't have a null value.");
                    }
                    result.put(choice.getKey(), null == choice.getValue() || choice.getValue().isBlank() ? choice.getKey() : choice.getValue());
                }
            }
            cache.put(key, result);
        }
        return result;
    }

    // the label of the choice that an instance holds, or null
    <R> String givenLabel(Context c, CrudEntity<R> entity, R instance, String property) {
        var given = givenChoices(c, entity, property);
        var value = null == given ? null : entity.rawValue(instance, property);
        return null == value ? null : given.get(String.valueOf(value));
    }

    private <R> String displayed(Context c, CrudEntity<R> entity, R instance, String property) {
        var label = givenLabel(c, entity, instance, property);
        return label != null ? label : entity.displayedValue(instance, property, admin_.textsFor(c));
    }

    // the instances that a property can refer to, by their names, in the
    // order of those names, or the values that the options provide
    List<Choice> choices(Context c, String property) {
        var given = givenChoices(c, entity_, property);
        if (given != null) {
            var result = new ArrayList<Choice>();
            given.forEach((value, label) -> result.add(new Choice(value, label, false)));
            return result;
        }
        return referredChoices(c, property);
    }

    List<Choice> referredChoices(Context c, String property) {
        var related = referenced(property);
        if (null == related) {
            return null;
        }
        // two properties that refer to the same entity offer the same list
        @SuppressWarnings("unchecked")
        var cache = (java.util.Map<String, List<Choice>>) c.attribute(CHOICES_ATTRIBUTE);
        if (null == cache) {
            cache = new java.util.HashMap<>();
            c.setAttribute(CHOICES_ATTRIBUTE, cache);
        }
        return cache.computeIfAbsent(related.getSlug(), slug -> choicesOf(c, related));
    }

    private static final String CHOICES_ATTRIBUTE = "rife.crud.choices";

    private <R> List<Choice> choicesOf(Context c, CrudEntity<R> related) {
        var collator = java.text.Collator.getInstance(rife.tools.Localization.getLocale());
        var result = new ArrayList<Choice>();
        var manager = related.createManager(admin_.datasource());
        for (var instance : manager.restore(related.restoreQueryWithoutFiles(manager))) {
            var locked = !isVisible(c, related) || !related.getOptions().isEditable(c, instance);
            result.add(new Choice(String.valueOf(related.identifierValue(instance)), nameOf(c, related, instance), locked));
        }
        result.sort((one, other) -> collator.compare(one.label(), other.label()));
        return result;
    }

    // names an instance of any entity of this administration the way its
    // own pages name it, or by its label and identifier when nothing names it
    <R> String nameOf(Context c, CrudEntity<R> entity, R instance) {
        var property = namingProperty(c, entity, instance);
        return null == property ? identified(c, entity, String.valueOf(entity.identifierValue(instance))) : shownText(c, entity, instance, property);
    }

    // how many of the instances that point back are named on a page
    static final int RELATED_SHOWN = 20;

    // the instances that point at one, under what they point with, with how
    // many more there are than the ones that are named, and the addresses of
    // all of them and of the form that adds one, when there's one to offer
    record Related(String title, List<Referenced> items, long rest, String allUrl, String addUrl, String addText) {
    }

    // the links lead away from the page, which only the edit page offers
    private List<Related> pointingBack(Context c, T instance, boolean linked) {
        var identifier = entity_.identifierValue(instance);
        var result = new ArrayList<Related>();
        var covered = new java.util.HashSet<String>();
        for (var other : admin_.getEntities()) {
            for (var property : other.referenceProperties()) {
                if (admin_.referencedEntity(other, property) != entity_) {
                    continue;
                }
                covered.add(other.getBeanClass().getName() + "#" + property);
                if (isVisible(c, other)) {
                    var related = pointingBack(c, other, property, identifier, linked);
                    if (related != null) {
                        result.add(related);
                    }
                }
            }
        }
        // a collection of the instances that point back is already listed
        // when their entity is in the administration, while the others are
        // listed by their identifiers, without loading the whole collection
        var associations = entity_.associationProperties();
        if (!associations.isEmpty()) {
            var declarations = rife.database.querymanagers.generic.GenericQueryManagerRelationalUtils.obtainManyToOneAssociationDeclarations(
                entity_.createManager(admin_.datasource()), rife.validation.ConstrainedUtils.getConstrainedInstance(entity_.getBeanClass()));
            for (var property : associations) {
                var declaration = declarations.get(property);
                if (covered.contains(declaration.getMainType().getName() + "#" + declaration.getMainProperty())) {
                    continue;
                }
                var related = associated(declaration, entity_.getPropertyLabel(property), identifier);
                if (related != null) {
                    result.add(related);
                }
            }
        }
        return result;
    }

    private <R> Related associated(rife.database.querymanagers.generic.ManyToOneAssociationDeclaration declaration, String title, int identifier) {
        @SuppressWarnings("unchecked")
        var main_class = (Class<R>) declaration.getMainType();
        var manager = GenericQueryManagerFactory.instance(admin_.datasource(), main_class);
        var column = rife.database.querymanagers.generic.GenericQueryManagerRelationalUtils.generateManyToOneJoinColumnName(
            rife.validation.ConstrainedUtils.getConstrainedInstance(main_class), declaration.getMainProperty(), declaration.getMainDeclaration());
        var count = manager.count(manager.getCountQuery().where(column, "=", identifier));
        if (0 == count) {
            return null;
        }
        var items = new ArrayList<Referenced>();
        for (var found : manager.restore(CrudEntity.restoreQueryWithoutFiles(manager, main_class).where(column, "=", identifier).orderBy(manager.getIdentifierColumn()).limit(RELATED_SHOWN))) {
            items.add(new Referenced(String.valueOf(CrudEntity.identifierOf(found)), null));
        }
        return new Related(title, items, count - items.size(), null, null, null);
    }

    private <R> Related pointingBack(Context c, CrudEntity<R> other, String property, int identifier, boolean linked) {
        var manager = other.createManager(admin_.datasource());
        var column = other.referenceColumn(property, manager);
        var count = manager.count(manager.getCountQuery().where(column, "=", identifier));
        var filter = java.util.Map.of(FILTER_PREFIX + property, new String[]{String.valueOf(identifier)});
        String add_url = null;
        if (linked && other.getOptions().isAddable() && other.getAddableProperties().contains(property)) {
            add_url = c.urlFor(admin_.routes(other).add).params(filter).toString();
        }
        if (0 == count && null == add_url) {
            return null;
        }
        var query = other.restoreQueryWithoutFiles(manager).where(column, "=", identifier).limit(RELATED_SHOWN);
        // in the order of their names, when the names are text that's stored
        for (var listed : other.getListedProperties()) {
            if ("text".equals(other.valueKind(listed)) && other.getSearchableProperties().contains(listed)) {
                query.orderBy(other.getColumnName(listed));
                break;
            }
        }
        query.orderBy(other.getIdentifierColumn());
        var items = new ArrayList<Referenced>();
        for (var found : manager.restore(query)) {
            String url = null;
            if (other.getOptions().isEditable(c, found)) {
                url = c.urlFor(admin_.routes(other).edit).pathInfo(String.valueOf(other.identifierValue(found))).toString();
            }
            items.add(new Referenced(nameOf(c, other, found), url));
        }
        return new Related(text(c, "crud.related.title", other.getLabelPlural(), other.getPropertyLabel(property),
            lowered(c, "crud.related.title", other.getLabelPlural()), lowered(c, "crud.related.title", other.getPropertyLabel(property))), items, count - items.size(),
            linked && count > 0 ? c.urlFor(admin_.routes(other).browse).params(filter).toString() : null, add_url,
            text(c, "crud.browse.add", other.getLabel(), lowered(c, "crud.browse.add", other.getLabel())));
    }

    // lists them below what a page shows of an instance
    void appendPointingBack(Context c, Template t, T instance, boolean linked) {
        for (var related : pointingBack(c, instance, linked)) {
            var items = new StringBuilder();
            for (var item : related.items()) {
                t.setValueEncoded("crud:shownText", item.name());
                if (item.editUrl() != null) {
                    t.setValueEncoded("crud:referenceUrl", item.editUrl());
                    t.setValue("crud:relatedName", t.getBlock("crud:shown:reference"));
                } else {
                    t.setValue("crud:relatedName", t.getBlock("crud:shown:text"));
                }
                items.append(t.getBlock("crud:relatedItem"));
            }
            t.setValueEncoded("crud:relatedTitle", related.title());
            t.setValue("crud:relatedItems", items.toString());
            if (items.isEmpty()) {
                t.setBlock("crud:relatedBody", "crud:relatedNone");
            } else {
                t.setBlock("crud:relatedBody", "crud:relatedSome");
            }
            t.blankValue("crud:relatedLinks");
            if (related.allUrl() != null) {
                t.setValueEncoded("crud:relatedAllUrl", related.allUrl());
                t.setValueEncoded("crud:relatedAllLabel", text(c, "crud.details.showAllLabel", related.title()));
                t.appendBlock("crud:relatedLinks", "crud:relatedAll");
            }
            if (related.addUrl() != null) {
                t.setValueEncoded("crud:relatedAddUrl", related.addUrl());
                t.setValueEncoded("crud:relatedAddText", related.addText());
                t.appendBlock("crud:relatedLinks", "crud:relatedAdd");
            }
            if (related.rest() > 0) {
                t.setValueEncoded("crud:relatedMoreText", text(c, "crud.related.more", related.rest()));
                t.setBlock("crud:relatedMore", "crud:relatedMore:present");
            } else {
                t.blankValue("crud:relatedMore");
            }
            t.appendBlock("crud:related", "crud:relatedList");
        }
    }

    // a reference that holds the other instance is submitted as its
    // identifier, which is looked up instead of converted; one that names
    // no instance is reported the way a value that can't be converted is
    void fillFromForm(Context c, T instance, List<String> properties, boolean stored) {
        var plain = new ArrayList<String>();
        for (var property : properties) {
            if (!entity_.isInstanceReference(property) && !entity_.isPicking(property) && !entity_.hasFileStore(property)) {
                plain.add(property);
            }
        }
        fillPlainDays(c, instance, plain);
        var before = new java.util.HashMap<String, Object>();
        for (var property : plain) {
            if (entity_.getOptions().choices().containsKey(property) && c.parameter(property) != null) {
                before.put(property, stored ? entity_.rawValue(instance, property) : null);
            }
        }
        c.parametersBean(instance, null, plain);
        checkChosen(c, instance, before);
        fillPicked(c, instance, properties);
        for (var property : properties) {
            if (!entity_.isInstanceReference(property) || null == c.parameter(property)) {
                continue;
            }
            var submitted = c.parameter(property);
            Object referenced = null;
            if (submitted != null && !submitted.isEmpty()) {
                try {
                    referenced = restoreLinked(entity_.referencedClass(property), Integer.parseInt(submitted));
                } catch (NumberFormatException e) {
                    referenced = null;
                }
                if (null == referenced) {
                    if (instance instanceof rife.validation.Validated validated) {
                        validated.addValidationError(new rife.validation.ValidationError.INVALID(entity_.subjectOfProperty(property)));
                    }
                    continue;
                }
            }
            try {
                BeanUtils.setPropertyValue(instance, property, referenced);
            } catch (BeanUtilsException e) {
                throw new PropertyAccessException(entity_.getBeanClass(), property, e);
            }
            if (null == referenced) {
                keepCleared(instance, property);
            }
        }
        // last, so that a file store sees the instance as it was submitted
        fillFiles(c, instance, properties);
    }

    // only a value that's offered can be chosen, apart from the one that's
    // stored already
    private void checkChosen(Context c, T instance, java.util.Map<String, Object> before) {
        for (var entry : before.entrySet()) {
            var property = entry.getKey();
            var submitted = c.parameter(property);
            if (givenChoices(c, entity_, property).containsKey(submitted) ||
                (!submitted.isEmpty() && entry.getValue() != null && submitted.equals(String.valueOf(entry.getValue())))) {
                continue;
            }
            if (submitted.isEmpty() && !propertyType(property).isPrimitive()) {
                try {
                    BeanUtils.setPropertyValue(instance, property, null);
                } catch (BeanUtilsException e) {
                    throw new PropertyAccessException(entity_.getBeanClass(), property, e);
                }
                continue;
            }
            if (instance instanceof Validated validated) {
                validated.addValidationError(new ValidationError.INVALID(entity_.subjectOfProperty(property)));
            }
        }
    }

    // a day without a format is submitted the way the date control writes it,
    // which isn't how RIFE reads one; anything else is left to be read and
    // reported like the other properties
    private void fillPlainDays(Context c, T instance, List<String> properties) {
        for (var it = properties.iterator(); it.hasNext(); ) {
            var property = it.next();
            if (!entity_.isPlainDay(property) || null == c.parameter(property)) {
                continue;
            }
            try {
                BeanUtils.setPropertyValue(instance, property, java.time.LocalDate.parse(c.parameter(property)));
                it.remove();
            } catch (java.time.format.DateTimeParseException e) {
                // read below
            } catch (BeanUtilsException e) {
                throw new PropertyAccessException(entity_.getBeanClass(), property, e);
            }
        }
    }

    // a file that's chosen replaces the one that's stored, while choosing
    // none keeps it, unless removing it was asked for; a file that a file
    // store accepts is only stored once the row is written
    private void fillFiles(Context c, T instance, List<String> properties) {
        for (var property : properties) {
            if (!entity_.isFile(property)) {
                continue;
            }
            var chosen = chosenFile(c, property);
            if (entity_.hasFileStore(property) && chosen != null) {
                if (chosen.wasSizeExceeded()) {
                    refuseFile(instance, new FileTooLarge(entity_.subjectOfProperty(property)));
                    continue;
                }
                var unentered = new java.util.HashMap<String, Object>();
                for (var other : entity_.uneditedSavedProperties()) {
                    unentered.put(other, entity_.rawValue(instance, other));
                }
                var refusal = entity_.getOptions().fileStores().get(property).check(c, instance, chosen);
                for (var other : unentered.entrySet()) {
                    if (!java.util.Objects.deepEquals(other.getValue(), entity_.rawValue(instance, other.getKey()))) {
                        checkedProperties(c).add(other.getKey());
                    }
                }
                if (refusal != null) {
                    refuseFile(instance, new FileRefused(entity_.subjectOfProperty(property), refusal));
                    continue;
                }
                acceptedFiles(c).put(property, chosen);
            } else if (null == chosen && isRemoved(c, property)) {
                try {
                    BeanUtils.setPropertyValue(instance, property, null);
                } catch (BeanUtilsException e) {
                    throw new PropertyAccessException(entity_.getBeanClass(), property, e);
                }
            }
        }
    }

    // an administered bean is always validated
    private void refuseFile(T instance, ValidationError error) {
        if (instance instanceof Validated validated) {
            validated.addValidationError(error);
        }
    }

    // a file that the engine cut off since it's larger than what can be
    // uploaded, told apart from text that's longer than its property allows
    static final class FileTooLarge extends ValidationError.WRONG_LENGTH {
        FileTooLarge(String subject) {
            super(subject);
        }
    }

    // a file that a file store refused, with what it said about it
    static final class FileRefused extends ValidationError {
        private final String message_;

        FileRefused(String subject, String message) {
            super("crudFileRefused", subject);
            message_ = message;
        }

        String message() {
            return message_;
        }
    }

    private static final String ACCEPTED_FILES_ATTRIBUTE = "rife.crud.acceptedFiles";
    private static final String CHECKED_PROPERTIES_ATTRIBUTE = "rife.crud.checkedProperties";

    // the properties that no form enters and that a file store's check set,
    // which an edit keeps instead of putting them back as they're stored
    @SuppressWarnings("unchecked")
    static java.util.Set<String> checkedProperties(Context c) {
        var checked = (java.util.Set<String>) c.attribute(CHECKED_PROPERTIES_ATTRIBUTE);
        if (null == checked) {
            checked = new java.util.HashSet<>();
            c.setAttribute(CHECKED_PROPERTIES_ATTRIBUTE, checked);
        }
        return checked;
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, UploadedFile> acceptedFiles(Context c) {
        var files = (java.util.Map<String, UploadedFile>) c.attribute(ACCEPTED_FILES_ATTRIBUTE);
        if (null == files) {
            files = new LinkedHashMap<>();
            c.setAttribute(ACCEPTED_FILES_ATTRIBUTE, files);
        }
        return files;
    }

    private static final String WRITTEN_ROW_ATTRIBUTE = "rife.crud.writtenRow";

    // stores the files that the file stores accepted, last inside the
    // transaction that wrote the row, so that one that can't be stored
    // takes the row back too; the row decides, since a hook can have
    // changed the instance without saving it, and a file that the row
    // doesn't keep would be out of reach, so it isn't stored
    void storeFiles(Context c, T instance, int id) {
        if (null == c || entity_.getOptions().fileStores().isEmpty()) {
            return;
        }
        var row = entity_.createManager(admin_.datasource()).restore(id);
        if (null == row) {
            row = instance;
        }
        c.setAttribute(WRITTEN_ROW_ATTRIBUTE, row);
        for (var accepted : acceptedFiles(c).entrySet()) {
            if (null == entity_.rawValue(row, accepted.getKey())) {
                continue;
            }
            try {
                entity_.getOptions().fileStores().get(accepted.getKey()).store(c, row, accepted.getValue());
            } catch (Throwable e) {
                if (e instanceof ControlFlowRuntimeException || e instanceof Error) {
                    throw afterHookFailure("fileStore", e);
                }
                if (isTransactionConflict(e)) {
                    throw e instanceof DatabaseException database ? database : new DatabaseException(e);
                }
                Logger.getLogger("rife.crud").log(Level.SEVERE, "The file store of " + entity_.getBeanClass().getName() + " couldn't store the file of '" + accepted.getKey() + "'.", e);
                c.setAttribute(FILE_NOT_STORED, accepted.getKey());
                throw new RollbackException();
            }
        }
    }

    private static final String FILE_NOT_STORED = "rife.crud.fileNotStored";

    // a file that couldn't be stored rolls the transaction back, since an
    // exception would leave a transaction that the application opened
    // around the request to be committed with the row
    <R> R storingFiles(Context c, java.util.function.Supplier<R> write) {
        R result = null;
        try {
            result = write.get();
        } catch (RollbackException e) {
            if (null == c || null == c.attribute(FILE_NOT_STORED)) {
                throw e;
            }
        }
        if (c != null && c.attribute(FILE_NOT_STORED) instanceof String property) {
            throw new FileNotStoredException(property);
        }
        return result;
    }

    // says which file couldn't be stored, once the transaction was rolled back
    static final class FileNotStoredException extends RuntimeException {
        private final String property_;

        FileNotStoredException(String property) {
            property_ = property;
        }

        String property() {
            return property_;
        }
    }

    String fileNotStoredMessage(Context c, FileNotStoredException e, String key) {
        return text(c, key, entity_.getPropertyLabel(e.property()), entity_.getLabel(), lowered(c, key, entity_.getLabel()));
    }

    // a text about the entity, with its label and the label in lowercase
    // for inside a sentence, in the language of the text
    String entityText(Context c, String key) {
        return text(c, key, entity_.getLabel(), lowered(c, key, entity_.getLabel()));
    }

    // a text about all of them, with the plural label and the same in lowercase
    String entitiesText(Context c, String key) {
        return text(c, key, entity_.getLabelPlural(), lowered(c, key, entity_.getLabelPlural()));
    }

    // an instance named by its identifier
    String identified(Context c, CrudEntity<?> entity, String identifier) {
        return text(c, "crud.named.identifier", entity.getLabel(), identifier, lowered(c, "crud.named.identifier", entity.getLabel()));
    }

    private String lowered(Context c, String key, String label) {
        return label.toLowerCase(admin_.textsFor(c).localeOf(key));
    }

    // the row as the transaction that stored the files left it
    @SuppressWarnings("unchecked")
    T writtenRow(Context c, T instance) {
        var row = null == c ? null : c.attribute(WRITTEN_ROW_ATTRIBUTE);
        return null == row ? instance : (T) row;
    }

    // the files of a file store that the row doesn't keep anymore, whether
    // the form removed them or a check or a hook cleared the property,
    // which are removed from the store once that's certain
    private List<String> removedFiles(T previous, T written) {
        var removed = new ArrayList<String>();
        if (null == previous) {
            return removed;
        }
        for (var property : entity_.getOptions().fileStores().keySet()) {
            if (entity_.rawValue(previous, property) != null && null == entity_.rawValue(written, property)) {
                removed.add(property);
            }
        }
        return removed;
    }

    // every file that a file store keeps for an instance that was deleted
    private List<String> storedFiles(T instance) {
        var stored = new ArrayList<String>();
        for (var property : entity_.getOptions().fileStores().keySet()) {
            if (entity_.rawValue(instance, property) != null) {
                stored.add(property);
            }
        }
        return stored;
    }

    private interface FileStoreCall {
        void perform()
        throws Exception;
    }

    // the operation can't be taken back anymore, so a call that fails is
    // logged and the other files are still handled
    private boolean fileStoreFailed(String property, String failure, FileStoreCall call) {
        try {
            call.perform();
            return false;
        } catch (Exception e) {
            if (e instanceof ControlFlowRuntimeException && e instanceof RuntimeException control) {
                throw control;
            }
            var cause = e instanceof InnerClassException inner ? inner.getCause() : e;
            Logger.getLogger("rife.crud").log(Level.SEVERE, "The file store of " + entity_.getBeanClass().getName() + " couldn't " + failure + " of '" + property + "'.", cause);
            return true;
        }
    }

    // the files of an instance that was deleted
    boolean removeFiles(Context c, T deleted) {
        var failed = false;
        for (var property : storedFiles(deleted)) {
            failed |= fileStoreFailed(property, "remove the file", () ->
                entity_.getOptions().fileStores().get(property).remove(c, deleted));
        }
        return failed;
    }

    // the files that an edit removed; another edit can have stored a file
    // since this one committed, which a store that reuses the name would
    // remove instead, so the row is held while that's decided and done
    boolean removeFiles(Context c, T previous, T written, int id) {
        var failed = false;
        for (var property : removedFiles(previous, written)) {
            failed |= fileStoreFailed(property, "let go of the removed file", () -> inTransaction(() -> {
                var manager = entity_.createManager(admin_.datasource());
                lockRow(manager, id);
                var current = manager.restore(id);
                var store = entity_.getOptions().fileStores().get(property);
                try {
                    if (null == current || null == entity_.rawValue(current, property)) {
                        store.remove(c, previous);
                    } else if (isFileReplaced(previous, current, property)) {
                        store.replaced(c, previous, current);
                    }
                } catch (RollbackException e) {
                    // the transaction would end quietly, without a failure
                    throw new InnerClassException(e);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new InnerClassException(e);
                }
            }));
        }
        return failed;
    }

    // a file that the row keeps under the same value was written over the
    // previous one, so there's nothing to let go of
    private boolean isFileReplaced(T previous, T current, String property) {
        var before = entity_.rawValue(previous, property);
        var after = entity_.rawValue(current, property);
        return before != null && after != null && !java.util.Objects.deepEquals(before, after);
    }

    // the files of a file store that an edit stored in the place of
    // another one
    boolean replaceFiles(Context c, T previous, T written) {
        var failed = false;
        if (null == c || null == previous) {
            return false;
        }
        for (var property : acceptedFiles(c).keySet()) {
            if (isFileReplaced(previous, written, property)) {
                failed |= fileStoreFailed(property, "let go of the replaced file", () ->
                    entity_.getOptions().fileStores().get(property).replaced(c, previous, written));
            }
        }
        return failed;
    }

    static final String REMOVE_PARAMETER = "crudRemove";

    private boolean isRemoved(Context c, String property) {
        var removed = c.parameterValues(REMOVE_PARAMETER);
        return entity_.isFile(property) && removed != null && java.util.Arrays.asList(removed).contains(property);
    }

    // a file that the form neither replaced nor removed
    boolean isFileKept(Context c, String property) {
        return entity_.isFile(property) && null == chosenFile(c, property) && !isRemoved(c, property);
    }

    // restored whole, files included, since the hooks get it and can save
    // it
    <R> R restoreLinked(Class<R> beanClass, int identifier) {
        return GenericQueryManagerFactory.instance(admin_.datasource(), beanClass).restore(identifier);
    }

    // a form only sends the files that are chosen in it when it's told to
    void multipart(Template t, List<String> properties) {
        for (var property : properties) {
            if (entity_.isFile(property)) {
                t.setBlock("crud:formEnctype", "crud:multipart");
                return;
            }
        }
    }

    // what the edit form says about the file that a property holds, which
    // a view of the file can show instead of the text
    CrudFormBuilder.StoredFile storedFile(Context c, Template t, T instance, String property) {
        if (null == entity_.rawValue(instance, property)) {
            return null;
        }
        var download = c.urlFor(admin_.routes(entity_).download).pathInfo(property + "/" + entity_.identifierValue(instance)).toString();
        var constraint = entity_.getConstraint(property);
        var removable = !(constraint != null && constraint.isNotNull());
        var view = entity_.getOptions().fileViews().get(property);
        var cell = null == view ? null : view.show(c, instance, download);
        if (cell != null) {
            return new CrudFormBuilder.StoredFile(shownCell(c, t, cell).markup(), true, download, removable);
        }
        var text = entity_.isStoredFile(property) ?
            text(c, "crud.file.storedSize", entity_.formattedValue(instance, property, admin_.textsFor(c))) :
            text(c, "crud.file.stored", entity_.formattedValue(instance, property, admin_.textsFor(c)));
        return new CrudFormBuilder.StoredFile(text, false, download, removable);
    }

    // an empty file field still sends a part, which only names a file when
    // one was chosen
    static UploadedFile chosenFile(Context c, String property) {
        var files = c.files(property);
        if (files != null) {
            for (var file : files) {
                if (file != null && file.getName() != null) {
                    return file;
                }
            }
        }
        return null;
    }

    // an unticked checkbox sends nothing, so the form says which of these
    // fields it showed, and a submission that didn't show one, like a
    // script posting the other fields, leaves what it holds alone; the
    // instances are only pointed at, so they're looked up and never written
    private void fillPicked(Context c, T instance, List<String> properties) {
        var shown = c.parameterValues(PICKS_PARAMETER);
        if (null == shown) {
            return;
        }
        var shown_properties = java.util.Arrays.asList(shown);
        for (var property : properties) {
            if (!entity_.isPicking(property) || !shown_properties.contains(property) || null == referenced(property)) {
                continue;
            }
            var locked = new java.util.HashSet<String>();
            for (var choice : choices(c, property)) {
                if (choice.locked()) {
                    locked.add(choice.value());
                }
            }
            // what the user can't edit keeps the links it has, whatever was
            // submitted for it
            var identifiers = new java.util.LinkedHashSet<String>();
            for (var stored : entity_.pickedIdentifiers(instance, property)) {
                if (locked.contains(String.valueOf(stored))) {
                    identifiers.add(String.valueOf(stored));
                }
            }
            var unknown = false;
            var submitted = c.parameterValues(property);
            if (submitted != null) {
                for (var identifier : submitted) {
                    // "03" names instance 3 as well, so identifiers are
                    // compared as numbers
                    String canonical;
                    try {
                        canonical = String.valueOf(Integer.parseInt(identifier));
                    } catch (NumberFormatException e) {
                        unknown = true;
                        continue;
                    }
                    if (!locked.contains(canonical)) {
                        identifiers.add(canonical);
                    }
                }
            }
            var picked_class = entity_.pickedClass(property);
            java.util.Collection<Object> picked = java.util.Set.class == propertyType(property) ? new java.util.LinkedHashSet<>() : new ArrayList<>();
            for (var identifier : identifiers) {
                var found = restoreLinked(picked_class, Integer.parseInt(identifier));
                if (found != null) {
                    picked.add(found);
                } else if (!locked.contains(identifier)) {
                    unknown = true;
                }
            }
            if (unknown && instance instanceof rife.validation.Validated validated) {
                validated.addValidationError(new rife.validation.ValidationError.INVALID(entity_.subjectOfProperty(property)));
            }
            try {
                BeanUtils.setPropertyValue(instance, property, picked);
            } catch (BeanUtilsException e) {
                throw new PropertyAccessException(entity_.getBeanClass(), property, e);
            }
        }
    }

    static final String PICKS_PARAMETER = "crudPicks";

    private Class<?> propertyType(String property) {
        try {
            return BeanUtils.getPropertyType(entity_.getBeanClass(), property);
        } catch (BeanUtilsException e) {
            return null;
        }
    }

    // a restored instance loads a relationship again when it holds null,
    // which would store the one it held before, so it's told that null is
    // what's loaded
    private static void keepCleared(Object instance, String property) {
        try {
            var field = instance.getClass().getDeclaredField(rife.database.querymanagers.generic.instrument.LazyLoadAccessorsBytecodeTransformer.LAZY_LOADED_VAR_NAME);
            field.setAccessible(true);
            if (field.get(instance) instanceof java.util.Map<?, ?> loaded) {
                @SuppressWarnings("unchecked")
                var map = (java.util.Map<Object, Object>) loaded;
                map.put(property, null);
            }
        } catch (NoSuchFieldException e) {
            // a class without lazy loading holds what it's given
        } catch (IllegalAccessException e) {
            throw new PropertyAccessException(instance.getClass(), property, e);
        }
    }

    // a browser sends the lines of a textarea with CRLF, which would turn
    // every stored text into a different one on each save and make an
    // unchanged field read as changed next to what's stored
    void normalizeLineEndings(T instance, List<String> properties) {
        for (var property : properties) {
            try {
                if (BeanUtils.getPropertyValue(instance, property) instanceof String text && text.indexOf('\r') != -1) {
                    BeanUtils.setPropertyValue(instance, property, text.replace("\r\n", "\n").replace('\r', '\n'));
                }
            } catch (rife.tools.exceptions.BeanUtilsException e) {
                throw new PropertyAccessException(entity_.getBeanClass(), property, e);
            }
        }
    }

    static final String FILTER_PREFIX = "crudFilter.";

    // a list can be filtered on what any of its references refer to, which
    // the lists on the edit page of the other instance link to; one that
    // isn't offered would give away names to a user who can't see that entity
    boolean isReferenceFilter(Context c, String property) {
        if (!entity_.referenceProperties().contains(property) || isValueFilter(property)) {
            return false;
        }
        var related = referenced(property);
        return related != null && (entity_.getOptions().filters().contains(property) || isVisible(c, related));
    }

    private boolean isValueFilter(String property) {
        return entity_.getOptions().filters().contains(property) && entity_.filterValues(property) != null;
    }

    // the filters of the request; a value that the property can't hold is
    // left out, like a sort that was typed into the URL
    java.util.Map<String, String> activeFilters(Context c) {
        var result = new LinkedHashMap<String, String>();
        for (var property : entity_.getOptions().filters()) {
            var value = c.parameter(FILTER_PREFIX + property);
            if (value != null && isValueFilter(property) && entity_.filterValues(property).contains(value)) {
                result.put(property, value);
            }
        }
        result.putAll(referenceFilters(c));
        return result;
    }

    java.util.Map<String, String> referenceFilters(Context c) {
        var result = new LinkedHashMap<String, String>();
        for (var property : entity_.referenceProperties()) {
            var value = c.parameter(FILTER_PREFIX + property);
            if (value != null && isReferenceFilter(c, property)) {
                try {
                    result.put(property, String.valueOf(Integer.parseInt(value)));
                } catch (NumberFormatException e) {
                    // not an identifier
                }
            }
        }
        return result;
    }

    static java.util.Map<String, String[]> filterParameters(java.util.Map<String, String> filters) {
        var result = new LinkedHashMap<String, String[]>();
        filters.forEach((property, value) -> result.put(FILTER_PREFIX + property, new String[]{value}));
        return result;
    }

    // the name of the instance that a reference filter goes by
    String filteredName(Context c, String property, String value) {
        return describe(c, referenced(property), Long.parseLong(value)).name();
    }

    void narrowByReferences(rife.database.queries.AbstractWhereDelegateQuery<?, ?> query, GenericQueryManager<T> manager, java.util.Map<String, String> filters) {
        for (var filter : filters.entrySet()) {
            query.where(entity_.referenceColumn(filter.getKey(), manager), "=", Integer.parseInt(filter.getValue()));
        }
    }

    // what the details of an instance show: its row, then the properties
    // that are asked for on top of it
    List<String> detailProperties() {
        var result = new ArrayList<>(entity_.getListedProperties());
        for (var property : entity_.getOptions().details()) {
            if (!result.contains(property)) {
                result.add(property);
            }
        }
        return result;
    }

    // the details of an instance, the way its row shows them
    void appendDetails(Context c, Template t, T instance, List<String> properties) {
        t.blankValue("crud:details");
        for (var property : properties) {
            var shown = shown(c, t, instance, property);
            t.setValueEncoded("crud:detailLabel", entity_.getPropertyLabel(property));
            t.setValue("crud:detailValue", shown.markup());
            t.setValueEncoded("crud:columnClass", columnClass(property));
            if (isLong(shown.text())) {
                t.setValueEncoded("crud:detailId", "crud-detail-" + property);
                t.setValueEncoded("crud:showAllLabel", text(c, "crud.details.showAllLabel", entity_.getPropertyLabel(property)));
                t.appendBlock("crud:details", "crud:detail:long");
            } else {
                t.appendBlock("crud:details", "crud:detail");
            }
        }
    }

    // a value this long shows its start, and the rest over the page
    static boolean isLong(String text) {
        return text != null && (text.length() > 300 || text.chars().filter(ch -> ch == '\n').count() > 4);
    }

    /**
     * Sends the browser back to the browse page of this entity, on the page
     * that the operation came from.
     *
     * @param c the context of the current request
     * @since 1.11.0
     */
    protected void redirectToBrowse(Context c) {
        var url = c.urlFor(admin_.routes(entity_).browse).params(browseState(c));
        // the row that was acted on is pointed out on the page it's shown
        // on, among the others
        var id = c.parameter("crudId");
        if (id != null && isRowAnchor(id)) {
            // written the way the row writes it, without leading zeros
            url.fragment("crud-row-" + Long.parseLong(id));
        }
        c.redirect(url);
    }

    // for a row that isn't there to point out anymore
    void redirectToBrowseWithoutRow(Context c) {
        c.redirect(c.urlFor(admin_.routes(entity_).browse).params(browseState(c)));
    }

    private static boolean isRowAnchor(String id) {
        return id.matches("-?[0-9]{1,18}");
    }

    /**
     * Collects the state of the browse page that this operation came from,
     * as its row links carried it along.
     * <p>This lets finishing or cancelling an operation land back on the
     * page it started from, searched, filtered, sorted and paged the way it
     * was.
     * The state is validated the way the browse page itself validates it, so
     * a form whose fields happen to carry these names doesn't put what was
     * typed into them in a URL.
     *
     * @param c the context of the current request
     * @return the browse state that came along with the request
     * @since 1.11.0
     */
    protected java.util.Map<String, String[]> browseState(Context c) {
        var state = new java.util.LinkedHashMap<String, String[]>();
        var search = c.parameter("crudSearch");
        if (search != null && !search.isBlank() && !entity_.getSearchableProperties().isEmpty()) {
            state.put("crudSearch", new String[]{search});
        }
        var sort = c.parameter("crudSort");
        if (sort != null && sortable(sort)) {
            state.put("crudSort", new String[]{sort});
            if ("desc".equals(c.parameter("crudDir"))) {
                state.put("crudDir", new String[]{"desc"});
            }
        }
        state.putAll(filterParameters(activeFilters(c)));
        var offset = c.parameterInt("crudOffset", 0);
        if (offset > 0) {
            state.put("crudOffset", new String[]{String.valueOf(offset)});
        }
        return state;
    }

    /**
     * Restores the instance that the identifier in the path info of the
     * request corresponds to.
     *
     * @param c the context of the current request
     * @return the restored instance; or
     * <p>{@code null} when no instance corresponds to the identifier
     * @since 1.11.0
     */
    protected T restoreInstance(Context c) {
        var id = requestedIdentifier(c);
        if (id < 0) {
            return null;
        }
        return entity_.createManager(admin_.datasource()).restore(id);
    }

    /**
     * Puts the identifier that the request asked for back onto an instance.
     * <p>A callback of the bean can give an instance another identifier on
     * the way out of the database, which would make whatever is done with it
     * afterwards apply to a different row than the one that was asked for.
     *
     * @param instance the instance to correct
     * @param id       the identifier that the request asked for
     * @since 1.11.0
     */
    protected void forceRequestedIdentifier(T instance, int id) {
        try {
            BeanUtils.setPropertyValue(instance, entity_.getIdentifier(), id);
        } catch (Exception e) {
            throw new PropertyAccessException(entity_.getBeanClass(), entity_.getIdentifier(), e);
        }
    }

    /**
     * Puts the values that the database holds for the identifier, the ordinal
     * and the list back onto an instance.
     * <p>A callback of the store can have changed any of them afterwards,
     * which would give a hook an instance that doesn't describe what was
     * written.
     *
     * @since 1.11.0
     */
    protected void forceStoredPlacement(T instance, int id, long restriction, int ordinal) {
        forceRequestedIdentifier(instance, id);
        if (entity_.isOrdered()) {
            forceProperty(instance, entity_.getOrdinal(), ordinal);
            if (entity_.getOrdinalRestriction() != null) {
                forceProperty(instance, entity_.getOrdinalRestriction(), restriction);
            }
        }
    }

    /**
     * Puts a value that the database holds back onto an instance, so that a
     * callback which changed it doesn't get to pass it on.
     *
     * @since 1.11.0
     */
    protected void forceProperty(T instance, String property, Object value) {
        try {
            // the lists are named by longs while the property that holds one
            // can be any whole number, so the value is given the width that
            // the bean declares for it
            var type = BeanUtils.getPropertyType(entity_.getBeanClass(), property);
            BeanUtils.setPropertyValue(instance, property, Convert.toType(value, type));
        } catch (Exception e) {
            throw new PropertyAccessException(entity_.getBeanClass(), property, e);
        }
    }

    /**
     * Retrieves the identifier that the request asked for.
     * <p>This says which instance an operation applies to, rather than the
     * identifier that a restored instance carries, since a callback of the
     * bean can have given it another one on the way out of the database.
     *
     * @param c the context of the current request
     * @return the identifier in the path info of the request; or
     * <p>{@code -1} when the request didn't ask for one
     * @since 1.11.0
     */
    protected int requestedIdentifier(Context c) {
        return c.parameterInt("crudId", -1);
    }

    /**
     * Sends the browser back to the browse page with a message that says
     * that the instance is gone.
     *
     * @param c the context of the current request
     * @since 1.11.0
     */
    protected void missingInstance(Context c) {
        warn(c, text(c, "crud.gone", entity_.getLabel(), c.parameter("crudId")));
        redirectToBrowseWithoutRow(c);
    }

    /**
     * Indicates whether an entity is shown to the user of the current
     * request.
     * <p>An entity that is restricted to a role is only shown to the users
     * that have it, which relies on an authentication element having
     * established the identity of the request beforehand. The operations of
     * a hidden entity refuse the request too, so that its routes can't be
     * reached by typing their URL either.
     *
     * @param c      the context of the current request
     * @param entity the entity to evaluate
     * @return {@code true} when the entity is shown; or
     * <p>{@code false} when it's hidden
     * @since 1.11.0
     */
    protected boolean isVisible(Context c, CrudEntity<?> entity) {
        var role = entity.getOptions().getRole();
        if (null == role) {
            return true;
        }
        for (var identity : identities(c)) {
            if (identity.getAttributes().isInRole(role)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Retrieves the identities that an authentication element established
     * for this request.
     * <p>Every one of them is considered, since the order in which the
     * attributes are visited isn't the order in which the authentication
     * elements were mounted. They're looked up once and kept with the
     * request, since a page that shows a menu asks this for every entity
     * that is registered.
     *
     * @param c the context of the current request
     * @return the identities of this request
     * @since 1.11.0
     */
    @SuppressWarnings("unchecked")
    protected List<RoleUserIdentity> identities(Context c) {
        if (c.attribute(IDENTITY_ATTRIBUTE) instanceof List<?> cached) {
            return (List<RoleUserIdentity>) cached;
        }

        var result = new ArrayList<RoleUserIdentity>();
        for (var name : c.attributeNames()) {
            if (c.attribute(name) instanceof RoleUserIdentity identity) {
                result.add(identity);
            }
        }
        c.setAttribute(IDENTITY_ATTRIBUTE, result);
        return result;
    }

    /**
     * Names the kind of page that this operation renders, which its class on
     * the page is made of.
     *
     * @since 1.11.0
     */
    protected abstract String pageKind();

    // the name of the page of the administration itself that this is
    String currentPageName() {
        return null;
    }

    String entitySlug() {
        return entity_ == null ? null : entity_.getSlug();
    }

    /**
     * Remembers that the operation was refused, by the database or by a
     * hook, so that the form that is rendered afterwards can say so.
     * <p>The message is kept with the request, since an element is shared by
     * every request that reaches it and what one of them ran into is nothing
     * that the others should be told about.
     *
     * @param c       the context of the current request
     * @param message the message to show above the form
     * @since 1.11.0
     */
    protected void refused(Context c, String message) {
        // an operation that runs outside of a request has nowhere to show
        // this and nobody to show it to
        if (c != null) {
            c.setAttribute(REFUSAL_ATTRIBUTE, message);
        }
    }

    /**
     * Retrieves what was refused during this request.
     *
     * @param c the context of the current request
     * @return the message to show above the form; or
     * <p>{@code null} when nothing was refused
     * @see #refused(Context, String)
     * @since 1.11.0
     */
    protected String refusalMessage(Context c) {
        var message = c.attribute(REFUSAL_ATTRIBUTE);
        return message == null ? null : String.valueOf(message);
    }

    // the operation can't be taken back anymore, so a hook that fails is
    // logged, the hooks after it still do their own work, and the operation
    // still reports its own outcome, in a text that says the work after it failed
    void committed(Context c, String name, List<CrudCommitHook<T>> hooks, T instance, String key) {
        committed(c, name, hooks, instance, key, false);
    }

    // a removal of a file that already failed is reported the same way
    void committed(Context c, String name, List<CrudCommitHook<T>> hooks, T instance, String key, boolean failedBefore) {
        var failed = failedBefore;
        for (var hook : hooks) {
            try {
                hook.committed(c, instance);
            } catch (Exception e) {
                if (e instanceof ControlFlowRuntimeException) {
                    throw e;
                }
                Logger.getLogger("rife.crud").log(Level.SEVERE, "The " + name + " hook of " + entity_.getBeanClass().getName() + " failed.", e);
                failed = true;
            }
        }
        if (failed) {
            warn(c, text(c, key + "FailedAfter", named(c, instance)));
        } else {
            flash(c, text(c, key, named(c, instance)));
        }
    }

    // what an instance holds before its prepare hooks run, so that a form
    // that comes back refused shows what was entered and stored, rather
    // than values that the hooks worked out and that were never stored
    java.util.Map<String, Object> beforePrepare(T instance) {
        if (entity_.getOptions().getPrepareHooks().isEmpty()) {
            return null;
        }
        var values = new java.util.HashMap<String, Object>();
        try {
            for (var property : BeanUtils.getPropertyNames(entity_.getBeanClass(), null, null, null)) {
                try {
                    values.put(property, BeanUtils.getPropertyValue(instance, property));
                } catch (rife.tools.exceptions.BeanUtilsException e) {
                    throw new PropertyAccessException(entity_.getBeanClass(), property, e);
                }
            }
        } catch (rife.tools.exceptions.BeanUtilsException e) {
            throw new PropertyAccessException(entity_.getBeanClass(), null, e);
        }
        return values;
    }

    void undoPrepare(T instance, java.util.Map<String, Object> values) {
        if (null == values) {
            return;
        }
        for (var value : values.entrySet()) {
            try {
                // only what the hooks changed is put back, so that the
                // setters of everything else don't run again
                if (java.util.Objects.equals(BeanUtils.getPropertyValue(instance, value.getKey()), value.getValue())) {
                    continue;
                }
                BeanUtils.setPropertyValue(instance, value.getKey(), value.getValue());
            } catch (rife.tools.exceptions.BeanUtilsException e) {
                throw new PropertyAccessException(entity_.getBeanClass(), value.getKey(), e);
            }
        }
    }

    // a prepare hook fails like a before hook, and can send the request
    // somewhere else like one
    void prepare(Context c, T instance) {
        for (var hook : entity_.getOptions().getPrepareHooks()) {
            try {
                hook.prepare(c, instance);
            } catch (Exception e) {
                if (e instanceof ControlFlowRuntimeException) {
                    throw e;
                }
                throw hookFailure("prepare", e);
            }
        }
    }

    /**
     * Runs the hooks that can refuse an operation, in the order that they
     * were registered.
     * <p>A hook that fails is reported as that hook having failed, so that
     * the database refusing what a hook did isn't mistaken for the database
     * refusing what was submitted.
     * A statement of a hook that the database refused to break a deadlock
     * is reported as the database's own refusal instead, so that it's
     * something to try again like a deadlock of the operation itself.
     *
     * @param c        the context of the current request
     * @param name     the name of the hook, for when one fails
     * @param hooks    the hooks to run
     * @param instance the instance that the operation is about
     * @return {@code null} when every hook lets the operation proceed; or
     * <p>the message of the first one that refuses it
     * @since 1.11.0
     */
    protected String checkHooks(Context c, String name, List<CrudBeforeHook<T>> hooks, T instance) {
        for (var hook : hooks) {
            String refusal;
            try {
                refusal = hook.check(c, instance);
            } catch (Exception e) {
                // a hook that sends the request somewhere else isn't a
                // hook that failed
                if (e instanceof ControlFlowRuntimeException) {
                    throw e;
                }
                throw hookFailure(name, e);
            }
            if (refusal != null) {
                return refusal;
            }
        }
        return null;
    }

    /**
     * Runs the hooks of an operation that was performed, in the order that
     * they were registered.
     * <p>A hook that fails is reported as that hook having failed, so that
     * the database refusing what a hook did isn't mistaken for the database
     * refusing what was submitted, and the transaction of the operation
     * takes the operation back.
     * A statement of a hook that the database refused to break a deadlock
     * is reported as the database's own refusal instead, so that it's
     * something to try again like a deadlock of the operation itself.
     *
     * @param c        the context of the current request
     * @param name     the name of the hook, for when one fails
     * @param hooks    the hooks to run
     * @param instance the instance that the operation was about
     * @since 1.11.0
     */
    protected void performHooks(Context c, String name, List<CrudAfterHook<T>> hooks, T instance) {
        for (var hook : hooks) {
            try {
                hook.perform(c, instance);
            } catch (Throwable e) {
                throw afterHookFailure(name, e);
            }
        }
    }

    /**
     * Runs the hooks that can refuse a move, in the order that they were
     * registered.
     *
     * @param c       the context of the current request
     * @param hooks   the hooks to run
     * @param id      the identifier of the instance that is being moved
     * @param upwards whether the instance moves towards the start of its
     *                list
     * @return {@code null} when every hook lets the move proceed; or
     * <p>the message of the first one that refuses it
     * @since 1.11.0
     */
    protected String checkMoveHooks(Context c, List<CrudBeforeMoveHook> hooks, int id, boolean upwards) {
        for (var hook : hooks) {
            String refusal;
            try {
                refusal = hook.check(c, id, upwards);
            } catch (Exception e) {
                // a hook that sends the request somewhere else isn't a
                // hook that failed
                if (e instanceof ControlFlowRuntimeException) {
                    throw e;
                }
                throw hookFailure("beforeMove", e);
            }
            if (refusal != null) {
                return refusal;
            }
        }
        return null;
    }

    /**
     * Runs the hooks of a move that was performed, in the order that they
     * were registered.
     *
     * @param c       the context of the current request
     * @param hooks   the hooks to run
     * @param id      the identifier of the instance that was moved
     * @param upwards whether the instance moved towards the start of its
     *                list
     * @since 1.11.0
     */
    protected void performMoveHooks(Context c, List<CrudAfterMoveHook> hooks, int id, boolean upwards) {
        for (var hook : hooks) {
            try {
                hook.perform(c, id, upwards);
            } catch (Throwable e) {
                throw afterHookFailure("afterMove", e);
            }
        }
    }

    // an after hook runs inside the transaction of the operation, and
    // sending the request somewhere else would commit that transaction and
    // send the browser on without the operation reporting its own outcome,
    // so the signal is replaced with a failure that takes the operation back
    private RuntimeException afterHookFailure(String name, Throwable error) {
        if (error instanceof ControlFlowRuntimeException) {
            return new HookDivertedRequestException(entity_.getBeanClass(), name);
        }
        // the failures that nothing can be done about stay what they are
        if (error instanceof Error fatal) {
            throw fatal;
        }
        return hookFailure(name, error);
    }

    // a hook whose statement the database refused to break a deadlock
    // failed for the same reason that the operation can, and the
    // transaction is gone either way, so it's reported as something to try
    // again instead of as the hook having failed
    private RuntimeException hookFailure(String name, Throwable error) {
        if (isTransactionConflict(error)) {
            return error instanceof DatabaseException database ? database : new DatabaseException(error);
        }
        return new HookFailedException(entity_.getBeanClass(), name, error);
    }

    /**
     * Clears the validation of an instance before the submitted values are
     * filled into it.
     * <p>Filling in a value that can't be converted is what reports that it
     * can't be, so clearing the validation afterwards would throw away
     * exactly what has to be shown.
     *
     * @param instance the instance whose validation is cleared
     * @since 1.11.0
     */
    protected void resetValidation(T instance) {
        if (instance instanceof Validated validated) {
            validated.resetValidation();
        }
    }


    // performs an operation and the hooks that follow it inside one
    // transaction, so that a hook that throws takes the operation back; a
    // datasource without transactions is refused here rather than letting
    // the operation promise something it can't provide
    // writing the row onto itself takes the lock that the update would take,
    // at the start of the transaction instead of at its end, so a save that
    // arrives at the same moment waits here and then compares its digest
    // with what the first one stored, and a deletion or an action decides
    // on a row that nothing changes before it's done
    void lockRow(GenericQueryManager<T> manager, int id) {
        // a row that holds nothing but its identifier has nothing to lose
        var column = entity_.lockColumn(manager);
        if (null == column) {
            return;
        }
        var identifier = entity_.getIdentifierColumn();
        var take = new Update(admin_.datasource())
            .table(manager.getTable())
            .fieldCustom(column, column)
            .whereParameter(identifier, "=");
        new DbQueryManager(admin_.datasource()).executeUpdate(take, statement -> statement.setInt(identifier, id));
    }

    void inTransaction(TransactionUserWithoutResult user) {
        admin_.verifyTransactions();
        new DbQueryManager(admin_.datasource()).inTransaction(user);
    }

    // the sequence refuses a datasource without transactions with an
    // exception of its own, so the one that an unordered operation throws
    // is thrown first, and an application only has a single one to expect
    OrdinalSequence ordinalSequence() {
        admin_.verifyTransactions();
        return entity_.createOrdinalSequence(admin_.datasource());
    }

    // class 23 of the SQL states is the integrity constraint violation
    // class, which the drivers agree on, so an operation can handle a
    // violated constraint instead of reporting it as an error
    static boolean isConstraintViolation(Throwable error) {
        return hasSqlStateClass(error, "23");
    }

    // simultaneous transactions that conflicted can be reported as
    // something to try again instead of as an error
    static boolean isTransactionConflict(Throwable error) {
        // class 40 of the SQL states is the transaction rollback class,
        // covering deadlocks and serialization failures
        return hasSqlStateClass(error, "40");
    }

    private static boolean hasSqlStateClass(Throwable error, String stateClass) {
        while (error != null) {
            if (error instanceof SQLException sql &&
                sql.getSQLState() != null &&
                sql.getSQLState().startsWith(stateClass)) {
                return true;
            }
            error = error.getCause();
        }
        return false;
    }
}
