/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * Shows a page of your own inside the administration.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
class CrudCustomPage<T> extends CrudElement<T> {
    private final CrudPageEntry<T> page_;

    CrudCustomPage(CrudAdmin admin, CrudEntity<T> entity, CrudPageEntry<T> page) {
        super(admin, entity);
        page_ = page;
    }

    protected String pageKind() {
        return "custom";
    }

    String currentPageName() {
        return null == entity_ ? page_.name() : null;
    }

    protected void perform(Context c)
    throws Exception {
        T instance = null;
        if (page_.row()) {
            instance = restoreInstance(c);
            if (null == instance) {
                missingInstance(c);
                return;
            }
            forceRequestedIdentifier(instance, requestedIdentifier(c));
            // the same check that decides whether the button is shown
            if (!page_.isVisible(c, instance)) {
                warn(c, "The '" + page_.label() + "' page doesn't apply to " + named(c, instance) + ".");
                redirectToBrowse(c);
                return;
            }
        }

        var page = new CrudPage<>(c, this, instance, page_.label());
        page_.handler().render(c, page);

        var t = page(c);
        pageTitle(t, page.title());
        t.setValueEncoded("crud:customTitle", page.title());
        t.setValueEncoded("crud:customClass", page_.name());
        t.setValue("crud:customContent", page.content());
        t.setBlock(CONTENT_VALUE, "crud:custom");
        c.print(t);
    }

    String url(Context c) {
        var route = null == entity_ ? admin_.pageRoute(page_.name()) : admin_.routes(entity_).pages.get(page_.name());
        var url = c.urlFor(route);
        if (page_.row()) {
            url.pathInfo(String.valueOf(requestedIdentifier(c)));
        }
        // the list that the page was opened from is carried along, so that
        // going back to it after a form of the page lands where it was
        if (entity_ != null) {
            url.params(browseState(c));
        }
        return url.toString();
    }

    void redirectToList(Context c) {
        if (null == entity_) {
            throw new IllegalStateException("The '" + page_.name() + "' page belongs to the administration itself, which has no list.");
        }
        redirectToBrowse(c);
    }
}
