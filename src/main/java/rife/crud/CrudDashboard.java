/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * Shows the entities that are registered with an administration.
 * <p>Each entity is shown with the number of instances that it currently
 * holds, so that the dashboard also tells you what's in the database.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class CrudDashboard extends CrudElement<Object> {
    CrudDashboard(CrudAdmin admin) {
        super(admin, null);
    }

    protected String pageKind() {
        return "dashboard";
    }

    protected void perform(Context c) {
        var t = page(c);
        pageTitle(c, t, text(c, "crud.overview"));
        t.setValue("crud:dashboardContent", admin_.dashboard(c));
        t.setValue("crud:dashboardAfter", admin_.dashboardAfter(c));

        var visible = false;
        for (var entity : admin_.getEntities()) {
            if (!isVisible(c, entity)) {
                continue;
            }
            visible = true;
            t.setValueEncoded("crud:cardLabel", entity.getLabelPlural());
            t.setValueEncoded("crud:cardUrl", c.urlFor(admin_.routes(entity).browse));
            t.setValue("crud:cardCount", entity.createManager(admin_.datasource()).count());
            var summary = entity.getOptions().summary();
            var summary_text = null == summary ? null : summary.apply(c);
            if (null == summary_text) {
                t.blankValue("crud:cardSummary");
            } else {
                t.setValueEncoded("crud:cardSummaryText", summary_text);
                t.setBlock("crud:cardSummary", "crud:cardSummary:present");
            }
            t.appendBlock("crud:cards", "crud:card");
        }

        if (visible) {
            t.setBlock("crud:cardList", "crud:cardList:present");
        } else if (admin_.getEntities().isEmpty()) {
            // an administration of pages alone has no entities to explain
            t.blankValue("crud:cardList");
        } else {
            t.setBlock("crud:cardList", "crud:cardList:empty");
        }
        t.setBlock(CONTENT_VALUE, "crud:dashboard");
        c.print(t);
    }
}
