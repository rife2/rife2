/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.database.DbQueryManager;
import rife.database.RowProcessor;
import rife.database.queries.AbstractWhereDelegateQuery;
import rife.database.queries.Select;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.engine.Context;
import rife.template.Template;
import rife.web.PagedNavigation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Shows the instances of an entity in a paged table.
 * <p>The columns are the properties that have been constrained as
 * {@code listed}, in the order of their {@code position} constraints, and
 * each row provides the operations that apply to its instance.
 * <p>The instances of an entity that is ordered manually are shown in the
 * order of their ordinal, the others in the default order of their bean or
 * otherwise in the order of their identifier, so that paging through them
 * shows each of them exactly once.
 * <p>The table is searched through the columns that hold text and the
 * properties that are {@linkplain CrudEntityOptions#searchAlso searched as well},
 * without regard for case, filtered on the properties that have a
 * {@linkplain CrudEntityOptions#filterBy filter}, and sorted by clicking the
 * header of any column whose value the database keeps. It opens in the
 * order that {@link CrudEntityOptions#sortBy} sets. A page that searches,
 * filters or sorts doesn't offer the move buttons, since an instance is moved between the neighbours that its
 * row sits between, which such a page doesn't show.
 * <p>The rows are shown as the instances describe themselves, since looking
 * every one of them up again would cost a query for each row of every page.
 * A callback that gives an instance another identifier therefore ends up
 * with a row whose buttons point elsewhere, which is exactly what the
 * callbacks of an administered bean are asked not to do.
 *
 * @see CrudAdmin
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class CrudBrowse<T> extends CrudElement<T> {
    CrudBrowse(CrudAdmin admin, CrudEntity<T> entity) {
        super(admin, entity);
    }

    protected String pageKind() {
        return "browse";
    }

    private static final java.util.regex.Pattern LINK_SCHEME = java.util.regex.Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.-]*):");

    // a URL that users stored themselves, like a website, could run script
    // when it's followed; browsers ignore whitespace and control characters
    // in a scheme, so they're left out before it's read
    static boolean isSafeLink(String url) {
        var compact = url.replaceAll("[\\x00-\\x20\\x7f]", "");
        var scheme = LINK_SCHEME.matcher(compact);
        if (!scheme.find()) {
            return true;
        }
        return switch (scheme.group(1).toLowerCase(java.util.Locale.ROOT)) {
            case "http", "https", "mailto", "tel" -> true;
            default -> false;
        };
    }

    protected void perform(Context c) {
        var t = page(c);
        var manager = entity_.createManager(admin_.datasource());
        var routes = admin_.routes(entity_);

        var search = c.parameter("crudSearch");
        if (search != null && (search.isBlank() || entity_.getSearchableProperties().isEmpty())) {
            search = null;
        }
        // a sort that was typed into the URL falls back to the order that
        // the page always has, instead of reaching the query
        var sort = c.parameter("crudSort");
        if (sort != null && !sortable(sort)) {
            sort = null;
        }
        var descending = "desc".equals(c.parameter("crudDir"));
        // the order that the page opens in stays out of its links, like the
        // order of a page that has none
        var requested = sort;
        var orders = entity_.openingOrder();
        if (sort != null) {
            orders = List.of(new CrudEntity.Order(sort, descending));
        } else if (!orders.isEmpty()) {
            sort = orders.get(0).property();
            descending = orders.get(0).descending();
        }

        var filters = activeFilters(c);
        var narrowed = search != null || !filters.isEmpty();

        var limit = entity_.getOptions().getPageSize();
        var offset = Math.max(0, c.parameterInt("crudOffset", 0));
        int count;
        if (narrowed) {
            var count_query = manager.getCountQuery();
            narrow(c, count_query, manager, search, filters);
            count = manager.count(count_query);
        } else {
            count = manager.count();
        }
        if (offset >= count) {
            offset = Math.max(0, ((count - 1) / limit) * limit);
        }
        // a typed offset starts on a page the way the page links count them
        offset = (offset / limit) * limit;

        t.setValueEncoded("crud:entityLabelPlural", entity_.getLabelPlural());
        t.setValueEncoded("crud:addText", entityText(c, "crud.browse.add"));
        t.setValueEncoded("crud:searchLabel", entitiesText(c, "crud.browse.searchLabel"));
        t.setValueEncoded("crud:addUrl", c.urlFor(routes.add).params(filterParameters(referenceFilters(c))));
        if (entity_.getOptions().isAddable()) {
            t.setBlock("crud:addButton", "crud:addButton:present");
            t.setBlock("crud:addFirst", "crud:addFirst:present");
        } else {
            t.blankValue("crud:addButton");
            t.blankValue("crud:addFirst");
        }
        pageTitle(c, t, entity_.getLabelPlural());

        t.blankValue("crud:entityPages");
        for (var page : entity_.getOptions().pages()) {
            if (!page.row()) {
                t.setValueEncoded("crud:entityPageUrl", c.urlFor(routes.pages.get(page.name())));
                t.setValueEncoded("crud:entityPageLabel", page.label());
                t.appendBlock("crud:entityPages", "crud:entityPage");
            }
        }

        // the parameters that keep the search, the sort and the filters,
        // which every link of this page carries along
        var sorting = new LinkedHashMap<String, String[]>();
        if (requested != null) {
            sorting.put("crudSort", new String[]{requested});
            if (descending) {
                sorting.put("crudDir", new String[]{"desc"});
            }
        }
        var filtering = filterParameters(filters);

        // the label leads, since a sentence would lowercase it and break
        // labels like IDs
        String count_text;
        var described = new ArrayList<String>();
        for (var filter : filters.entrySet()) {
            described.add(text(c, "crud.browse.countFilter", entity_.getPropertyLabel(filter.getKey()), filterText(c, filter.getKey(), filter.getValue())));
        }
        var filtered = String.join(text(c, "crud.list.separator"), described);
        if (search != null && !filters.isEmpty()) {
            count_text = text(c, "crud.browse.countMatchingFiltered", entity_.getLabelPlural(), count, search, filtered);
        } else if (search != null) {
            count_text = text(c, "crud.browse.countMatching", entity_.getLabelPlural(), count, search);
        } else if (!filters.isEmpty()) {
            count_text = text(c, "crud.browse.countFiltered", entity_.getLabelPlural(), count, filtered);
        } else {
            count_text = text(c, "crud.browse.count", entity_.getLabelPlural(), count);
        }
        t.setValueEncoded("crud:countText", count_text);
        // showing everything again keeps the order it was shown in
        t.setValueEncoded("crud:browseUrl", c.urlFor(routes.browse).params(sorting));
        if (narrowed) {
            t.setBlock("crud:showAll", "crud:showAll:present");
        } else {
            t.blankValue("crud:showAll");
        }
        if (search != null) {
            t.setValueEncoded("crud:noresultsText", text(c, "crud.browse.noMatches", search));
        } else {
            t.setValueEncoded("crud:noresultsText", text(c, "crud.browse.noFilterMatches"));
        }
        // a sorted page of an ordered entity hides the order that its
        // instances are moved in, so the way back to it is offered
        if (entity_.isOrdered() && sort != null) {
            var manual = c.urlFor(routes.browse).params(filtering);
            if (search != null) {
                manual.param("crudSearch", search);
            }
            t.setValueEncoded("crud:manualOrderUrl", manual);
            t.setBlock("crud:manualOrder", "crud:manualOrder:present");
        } else {
            t.blankValue("crud:manualOrder");
        }

        if (!entity_.getSearchableProperties().isEmpty()) {
            // an HTML form drops the query string of the URL it submits to,
            // so everything that has to survive a search rides along as a
            // field of the form
            t.setValueEncoded("crud:searchUrl", c.urlFor(routes.browse));
            t.setValueEncoded("crud:searchTerm", search == null ? "" : search);
            var kept = new LinkedHashMap<>(sorting);
            kept.putAll(filtering);
            t.setValue("crud:searchState", stateInputs(t, kept));
            t.setBlock("crud:search", "crud:search:present");
        } else {
            t.blankValue("crud:search");
        }

        t.blankValue("crud:filters");
        // a reference that's filtered on shows even when it isn't offered,
        // so that it's clear what the list is limited to
        var offered = new LinkedHashSet<>(entity_.getOptions().filters());
        offered.addAll(filters.keySet());
        offered.removeIf(property -> null == entity_.filterValues(property) && !isReferenceFilter(c, property));
        if (!offered.isEmpty()) {
            t.blankValue("crud:filterGroups");
            for (var property : offered) {
                // a filter changes what the page shows, so it starts on the
                // first page again, with the rest of the state kept
                var others = new LinkedHashMap<>(sorting);
                others.putAll(filtering);
                others.remove(FILTER_PREFIX + property);
                if (search != null) {
                    others.put("crudSearch", new String[]{search});
                }
                var current = filters.get(property);

                t.setValueEncoded("crud:filterLabel", entity_.getPropertyLabel(property));
                t.setValueEncoded("crud:filterAria", text(c, "crud.browse.filterBy", entity_.getPropertyLabel(property)));
                t.blankValue("crud:filterOptions");
                if (isReferenceFilter(c, property) && entity_.getOptions().filters().contains(property)) {
                    appendReferenceFilter(c, t, property, current, others);
                    continue;
                }
                t.setValueEncoded("crud:filterUrl", c.urlFor(routes.browse).params(others));
                t.setValueEncoded("crud:filterValue", text(c, "crud.browse.filterAll"));
                t.appendBlock("crud:filterOptions", null == current ? "crud:filterOption:current" : "crud:filterOption");
                for (var value : isReferenceFilter(c, property) ? List.of(current) : entity_.filterValues(property)) {
                    t.setValueEncoded("crud:filterUrl", c.urlFor(routes.browse).params(others).param(FILTER_PREFIX + property, value));
                    t.setValueEncoded("crud:filterValue", filterText(c, property, value));
                    t.appendBlock("crud:filterOptions", value.equals(current) ? "crud:filterOption:current" : "crud:filterOption");
                }
                t.appendBlock("crud:filterGroups", "crud:filterGroup");
            }
            t.setBlock("crud:filters", "crud:filters:present");
        }

        for (var property : entity_.getListedProperties()) {
            t.setValueEncoded("crud:columnLabel", entity_.getPropertyLabel(property));
            t.setValueEncoded("crud:columnClass", browseColumnClass(property, null));
            if (sortable(property)) {
                var active = property.equals(sort);
                var url = c.urlFor(routes.browse).params(filtering).param("crudSort", property);
                if (active && !descending) {
                    url.param("crudDir", "desc");
                }
                if (search != null) {
                    url.param("crudSearch", search);
                }
                t.setValueEncoded("crud:sortUrl", url);
                if (active) {
                    t.setBlock("crud:sortMarker", descending ? "crud:sortMarker:desc" : "crud:sortMarker:asc");
                    t.setBlock("crud:sortAria", descending ? "crud:sortAria:desc" : "crud:sortAria:asc");
                } else {
                    t.blankValue("crud:sortMarker");
                    t.blankValue("crud:sortAria");
                }
                t.appendBlock("crud:columnHeaders", "crud:columnHeader:sortable");
            } else {
                t.appendBlock("crud:columnHeaders", "crud:columnHeader");
            }
        }

        // paging over an unordered result is only stable when the database
        // is told what the order is, so there's always an order by
        var query = entity_.restoreQueryWithoutFiles(manager).limit(limit).offset(offset);
        if (narrowed) {
            narrow(c, query, manager, search, filters);
        }
        if (sort != null) {
            for (var order : orders) {
                query.orderBy(entity_.getColumnName(order.property()), order.descending() ? Select.DESC : Select.ASC);
            }
            // rows that tie on the sorted columns would drift between pages,
            // so the identifier pins them
            if (orders.stream().noneMatch(order -> order.property().equals(entity_.getIdentifier()))) {
                query.orderBy(entity_.getIdentifierColumn());
            }
        } else if (entity_.isOrdered()) {
            // a restricted ordinal only orders within its own list, so the
            // lists themselves have to be kept apart first
            if (entity_.getOrdinalRestriction() != null) {
                query.orderBy(entity_.getOrdinalRestrictionColumn());
            }
            query.orderBy(entity_.getOrdinalColumn());
        } else {
            query.orderBy(entity_.getIdentifierColumn());
        }
        var instances = manager.restore(query);

        // an instance is moved between the neighbours that its row sits
        // between, which a page that searches, filters or sorts doesn't show
        var reorderable = entity_.isOrdered() && entity_.getOptions().isMovable() && !narrowed && null == sort;

        // the operations of a row carry the state of this page along, so
        // that finishing or cancelling one lands back on it
        var state = new LinkedHashMap<String, String[]>();
        if (search != null) {
            state.put("crudSearch", new String[]{search});
        }
        state.putAll(sorting);
        state.putAll(filtering);
        if (offset > 0) {
            state.put("crudOffset", new String[]{String.valueOf(offset)});
        }

        // a confirmed action reaches its confirmation page through a GET
        // form, which replaces the query string of its action with its own
        // fields, so the state that has to survive rides along as those
        // fields instead of in the action's URL
        t.setValue("crud:actionState", stateInputs(t, state));

        // the boundaries of every list on this page are read at once, since
        // asking for each of them separately is two queries for every list
        // that the page happens to show
        var lists = reorderable ? listBounds(instances) : new HashMap<Long, int[]>();
        var held = reorderable ? heldInPlace(c, instances) : null;
        var files = storedFiles(manager, instances);
        for (var instance : instances) {
            var id = entity_.identifierValue(instance);
            t.setValueEncoded("crud:rowId", id);

            var naming = namingProperty(c, instance);
            var row_name = null == naming ? null : shownText(c, instance, naming);
            // the buttons of every row read the same, so the row they act on
            // is named for those that can't see which row they're in
            var row_label = null == row_name ? identified(c, entity_, String.valueOf(id)) : row_name;
            t.blankValue("crud:cells");
            for (var property : entity_.getListedProperties()) {
                var shown = files.containsKey(property) ? shownFile(c, t, instance, property, files.get(property).contains(id), row_label) : shown(c, t, instance, property);
                t.setValueEncoded("crud:columnLabel", entity_.getPropertyLabel(property));
                t.setValueEncoded("crud:columnClass", browseColumnClass(property, naming));
                t.setValue("crud:cellContent", shown.markup());
                t.appendBlock("crud:cells", "crud:cell");
            }

            t.setValueEncoded("crud:moveUpLabel", text(c, "crud.browse.moveUpLabel", row_label));
            t.setValueEncoded("crud:moveDownLabel", text(c, "crud.browse.moveDownLabel", row_label));

            t.blankValue("crud:rowActions");
            if (entity_.getOptions().isEditable(c, instance)) {
                t.setValueEncoded("crud:editUrl", c.urlFor(routes.edit).pathInfo(String.valueOf(id)).params(state));
                t.setValueEncoded("crud:editLabel", text(c, "crud.browse.editLabel", row_label));
                t.appendBlock("crud:rowActions", "crud:editAction");
            }

            appendRowPages(c, t, instance, id, state, row_label);

            for (var action : entity_.getOptions().getActions()) {
                if (!action.isVisible(c, instance)) {
                    continue;
                }
                t.setValueEncoded("crud:actionUrl", c.urlFor(routes.actions.get(action.getName())).pathInfo(String.valueOf(id)).params(state));
                t.setValueEncoded("crud:actionLabel", action.getLabel());
                t.setValueEncoded("crud:rowActionLabel", text(c, "crud.browse.rowActionLabel", action.getLabel(), row_label));
                t.appendBlock("crud:rowActions", action.isConfirmed() ? "crud:customAction:confirm" : "crud:customAction");
            }

            if (entity_.getOptions().isDeletable(c, instance) && !hasLockedLinks(c, instance)) {
                t.setValueEncoded("crud:deleteUrl", c.urlFor(routes.delete).pathInfo(String.valueOf(id)).params(state));
                t.setValueEncoded("crud:deleteLabel", text(c, "crud.browse.deleteLabel", row_label));
                t.appendBlock("crud:rowActions", "crud:deleteAction");
            }

            t.blankValue("crud:moveActions");
            if (reorderable) {
                // an instance is only at the boundary of the instances that
                // it's actually moved between, which are the ones of its own
                // list, whose ordinals don't have to start at zero or run
                // without gaps
                var ordinal = entity_.ordinalValue(instance);
                var bounds = lists.getOrDefault(entity_.ordinalRestrictionValue(instance),
                    new int[]{Integer.MIN_VALUE, Integer.MAX_VALUE});
                if (ordinal > bounds[0] && (null == held || !held.contains(id + "/up"))) {
                    t.setValueEncoded("crud:moveUrl", c.urlFor(routes.move).pathInfo(id + "/up").params(state));
                    t.appendBlock("crud:moveActions", "crud:moveUp");
                } else {
                    t.appendBlock("crud:moveActions", "crud:moveUp:disabled");
                }
                if (ordinal < bounds[1] && (null == held || !held.contains(id + "/down"))) {
                    t.setValueEncoded("crud:moveUrl", c.urlFor(routes.move).pathInfo(id + "/down").params(state));
                    t.appendBlock("crud:moveActions", "crud:moveDown");
                } else {
                    t.appendBlock("crud:moveActions", "crud:moveDown:disabled");
                }
                t.setBlock("crud:moveCell", "crud:moveCell:present");
            } else {
                t.blankValue("crud:moveCell");
            }

            t.appendBlock("crud:rows", "crud:row");
        }

        if (0 == count) {
            if (narrowed) {
                // a search or filters that match nothing aren't an entity that
                // has nothing, so the page keeps them and offers the way back
                t.setBlock(CONTENT_VALUE, "crud:noresults");
            } else {
                var empty = entity_.getOptions().emptyText();
                t.setValueEncoded("crud:emptyText", null == empty ? text(c, "crud.browse.empty") : empty);
                t.setBlock(CONTENT_VALUE, "crud:empty");
            }
        } else {
            if (count > limit) {
                // every page link sets an offset of its own
                var parameters = new LinkedHashMap<>(state);
                parameters.remove("crudOffset");
                var navigation = admin_.textsFor(c).apply(c.template("crud.navigation"));
                PagedNavigation.generate(c, navigation, count, limit, offset, 3, "crudOffset", parameters);
                t.setValue("crud:pages", navigation.getBlock("content"));
                t.setBlock("crud:navigation", "crud:navigation:present");
            }
            if (reorderable) {
                t.setBlock("crud:moveHeader", "crud:moveHeader:present");
            }
            t.setBlock(CONTENT_VALUE, "crud:browse");
        }

        c.print(t);
    }

    private String browseColumnClass(String property, String naming) {
        var result = new StringBuilder(columnClass(property));
        if (entity_.getOptions().secondaryColumns().contains(property)) {
            result.append(" crud-secondary");
        }
        if (property.equals(naming)) {
            result.append(" crud-rowname");
        }
        return result.toString();
    }

    // a form replaces the query string of its action with its own fields,
    // so the state that has to survive it rides along as hidden fields
    private String stateInputs(Template t, Map<String, String[]> state) {
        var result = new StringBuilder();
        for (var entry : state.entrySet()) {
            t.setValueEncoded("crud:stateName", entry.getKey());
            t.setValueEncoded("crud:stateValue", entry.getValue()[0]);
            result.append(t.getBlock("crud:stateInput"));
        }
        return result.toString();
    }

    private String filterText(Context c, String property, String value) {
        return isReferenceFilter(c, property) ? filteredName(c, property, value) : entity_.shownValue(property, value, admin_.textsFor(c));
    }

    // a select stays compact with more instances than links would
    private void appendReferenceFilter(Context c, Template t, String property, String current, Map<String, String[]> others) {
        t.setValueEncoded("crud:filterUrl", c.urlFor(admin_.routes(entity_).browse));
        t.setValue("crud:filterState", stateInputs(t, others));
        t.setValueEncoded("crud:filterName", FILTER_PREFIX + property);
        t.setValueEncoded("crud:optionValue", "");
        t.setValueEncoded("crud:optionLabel", text(c, "crud.browse.filterAll"));
        t.appendBlock("crud:filterOptions", "crud:filterChoice");
        var choices = new ArrayList<>(referredChoices(c, property));
        if (current != null && choices.stream().noneMatch(choice -> choice.value().equals(current))) {
            choices.add(new Choice(current, current, false));
        }
        for (var choice : choices) {
            t.setValueEncoded("crud:optionValue", choice.value());
            t.setValueEncoded("crud:optionLabel", choice.label());
            t.appendBlock("crud:filterOptions", choice.value().equals(current) ? "crud:filterChoice:current" : "crud:filterChoice");
        }
        t.appendBlock("crud:filterGroups", "crud:filterSelect");
    }

    // restricts a query to the instances that the search and every filter
    // match, the search as one group of alternatives
    private void narrow(Context c, AbstractWhereDelegateQuery<?, ?> query, GenericQueryManager<T> manager, String search, Map<String, String> filters) {
        if (search != null) {
            applySearch(c, query, search);
        }
        var references = new LinkedHashMap<>(filters);
        references.keySet().removeIf(property -> !isReferenceFilter(c, property));
        narrowByReferences(query, manager, references);
        for (var filter : filters.entrySet()) {
            if (references.containsKey(filter.getKey())) {
                continue;
            }
            var column = entity_.getColumnName(filter.getKey());
            var value = filter.getValue();
            switch (entity_.valueKind(filter.getKey())) {
                case "bool" -> query.where(column, "=", Boolean.parseBoolean(value));
                case "number" -> query.where(column, "=", new java.math.BigDecimal(value));
                default -> query.where(column, "=", value);
            }
        }
    }

    // restricts a query to the instances that a search matches: every
    // searchable column is matched without regard for case, and any of them
    // matching makes the instance match
    // the LIKE wildcards are escaped so that a term with a percent or an
    // underscore matches the typed text instead of everything, with an
    // escape character that no string literal treats specially on any of
    // the databases, so the usual value quoting keeps it apart from the SQL
    private void applySearch(Context c, AbstractWhereDelegateQuery<?, ?> query, String search) {
        // the escape character itself comes first, so that the ones that the
        // wildcards are escaped with aren't escaped again
        var escaped = search.toLowerCase(Locale.ROOT)
            .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        var conversion = admin_.datasource().getSqlConversion();
        var term = conversion.getSqlValue("%" + escaped + "%");
        var lowered = search.toLowerCase(Locale.ROOT);
        var alternatives = new ArrayList<String>();
        for (var property : entity_.getSearchableProperties()) {
            var column = entity_.getColumnName(property);
            var clause = "LOWER(" + column + ") LIKE " + term + " ESCAPE '!'";
            // a value with a label shows that label, so the label is what
            // it's found by, rather than the value that's stored
            var given = givenChoices(c, entity_, property);
            var labels = given != null ? given : entity_.getOptions().getValueLabels(property);
            if (!labels.isEmpty()) {
                var labelled = new ArrayList<String>();
                var matching = new ArrayList<String>();
                for (var label : labels.entrySet()) {
                    var value = conversion.getSqlValue(label.getKey());
                    labelled.add(value);
                    if (label.getValue().toLowerCase(Locale.ROOT).contains(lowered)) {
                        matching.add(value);
                    }
                }
                clause = "(" + clause + " AND NOT " + among(column, labelled) + ")";
                if (!matching.isEmpty()) {
                    clause += " OR " + among(column, matching);
                }
            }
            alternatives.add(clause);
        }
        query.where("(" + String.join(" OR ", alternatives) + ")");
    }

    // Oracle refuses a list of more than a thousand values
    static String among(String column, List<String> values) {
        var lists = new ArrayList<String>();
        for (var i = 0; i < values.size(); i += 1000) {
            lists.add(column + " IN (" + String.join(", ", values.subList(i, Math.min(i + 1000, values.size()))) + ")");
        }
        return "(" + String.join(" OR ", lists) + ")";
    }

    // the moves that a movable condition refuses, as "id/up" and "id/down":
    // a row changes places with its neighbour, which is the next row of the
    // page when that's in the same list, and is read for the rows at the
    // edges of the page
    private Set<String> heldInPlace(Context c, List<T> instances) {
        if (!entity_.getOptions().hasMovableCondition()) {
            return null;
        }
        var options = entity_.getOptions();
        var movable = new ArrayList<Boolean>();
        for (var instance : instances) {
            movable.add(options.isMovable(c, instance));
        }
        var held = new HashSet<String>();
        var sequence = ordinalSequence();
        var manager = entity_.createManager(admin_.datasource());
        for (var i = 0; i < instances.size(); i++) {
            var instance = instances.get(i);
            var id = entity_.identifierValue(instance);
            var list = entity_.ordinalRestrictionValue(instance);
            for (var upwards : new boolean[]{true, false}) {
                var direction = upwards ? "/up" : "/down";
                if (!movable.get(i)) {
                    held.add(id + direction);
                    continue;
                }
                var j = upwards ? i - 1 : i + 1;
                boolean other_movable;
                if (j >= 0 && j < instances.size() && entity_.ordinalRestrictionValue(instances.get(j)) == list) {
                    other_movable = movable.get(j);
                } else {
                    var other_id = sequence.neighbour(id, list, upwards);
                    var other = null == other_id ? null : entity_.restoreWithoutFiles(manager, other_id);
                    other_movable = null == other || options.isMovable(c, other);
                }
                if (!other_movable) {
                    held.add(id + direction);
                }
            }
        }
        return held;
    }

    // Oracle refuses a list of more than 1000 values
    static int presenceChunk_ = 1000;

    // the rows that hold a file in each listed column of files, which is
    // asked without reading the files; a file store's property is read with
    // the row and says it by itself
    private Map<String, Set<Integer>> storedFiles(GenericQueryManager<T> manager, List<T> instances) {
        var result = new HashMap<String, Set<Integer>>();
        for (var property : entity_.getListedProperties()) {
            if (entity_.hasFileStore(property)) {
                var stored = new HashSet<Integer>();
                for (var instance : instances) {
                    if (entity_.rawValue(instance, property) != null) {
                        stored.add(entity_.identifierValue(instance));
                    }
                }
                result.put(property, stored);
            }
        }
        var files = entity_.getListedProperties().stream().filter(entity_::isStoredFile).toList();
        if (instances.isEmpty() || files.isEmpty()) {
            return result;
        }
        var chunks = new ArrayList<String>();
        for (var from = 0; from < instances.size(); from += presenceChunk_) {
            var ids = new StringBuilder();
            for (var instance : instances.subList(from, Math.min(from + presenceChunk_, instances.size()))) {
                if (!ids.isEmpty()) {
                    ids.append(",");
                }
                ids.append(entity_.identifierValue(instance));
            }
            chunks.add(ids.toString());
        }
        var queries = new DbQueryManager(admin_.datasource());
        for (var property : files) {
            var stored = new HashSet<Integer>();
            for (var ids : chunks) {
                var select = new Select(admin_.datasource())
                    .from(manager.getTable())
                    .field(entity_.getIdentifierColumn())
                    .where(entity_.getIdentifierColumn() + " IN (" + ids + ")")
                    .whereAnd(entity_.getColumnName(property) + " IS NOT NULL");
                queries.executeFetchAll(select, (RowProcessor) resultSet -> stored.add(resultSet.getInt(1)));
            }
            result.put(property, stored);
        }
        return result;
    }

    // reads the lowest and the highest ordinal of every list that the
    // instances of a page sit in, which decides whether an instance can
    // still be moved further up or down; an instance is only at the boundary
    // of its own list, whose ordinals don't have to start at zero or run
    // without gaps, and the entity's sequence reads the lists of a whole
    // page at once
    private Map<Long, int[]> listBounds(List<T> instances) {
        var restrictions = new LinkedHashSet<Long>();
        for (var instance : instances) {
            restrictions.add(entity_.ordinalRestrictionValue(instance));
        }
        return entity_.createOrdinalSequence(admin_.datasource()).bounds(restrictions);
    }

}
