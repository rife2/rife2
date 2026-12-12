/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.database.exceptions.DatabaseException;
import rife.engine.Context;

import java.util.Locale;
import rife.engine.RequestMethod;

/**
 * Performs a custom action on an instance of an entity.
 * <p>An action is only ever performed by a POST, so that looking at its URL
 * can't change anything. The button of an action that doesn't ask for a
 * confirmation submits it directly, while the others first show what they
 * are about to act on.
 * <p>The handler receives the full context, so that it can produce its own
 * response instead of returning to the browse page, which it does by
 * printing that response and interrupting the request with
 * {@link Context#respond()}.
 * <p>On an entity that is ordered manually, the handler runs while the list
 * the instance sits in is held, so that a handler which stores or deletes the
 * instance can't interleave with a move that is renumbering that list. The
 * instance is read again once the list is held, so that the handler works
 * with what a move that finished in the meantime left behind. Holding the
 * list also runs the handler inside a transaction: an exception takes back
 * what it did, while producing its own response commits it.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudAction
 * @since 1.11
 */
public class CrudPerform<T> extends CrudElement<T> {
    private final CrudAction<T> action_;

    CrudPerform(CrudAdmin admin, CrudEntity<T> entity, CrudAction<T> action) {
        super(admin, entity);
        action_ = action;
    }

    protected String pageKind() {
        return "action";
    }

    protected void perform(Context c) {
        var instance = restoreInstance(c);
        if (null == instance) {
            missingInstance(c);
            return;
        }

        // the instance is made the one that the URL asked for before
        // anything decides about it, since a callback of the restore can
        // have pointed it at another row
        forceRequestedIdentifier(instance, requestedIdentifier(c));

        // the same check that decides whether the button is shown, so that
        // a forged request can't act on what the browse page refused
        if (!action_.isVisible(instance)) {
            notApplicable(c);
            return;
        }

        var routes = admin_.routes(entity_);
        var id = requestedIdentifier(c);

        // only a POST changes anything, so that a crawler or a preview that
        // merely looks at an action URL can't perform it
        if (c.method() == RequestMethod.POST) {
            String message;
            if (!entity_.isOrdered()) {
                message = action_.getHandler().perform(c, instance);
            } else {
                // the list comes from the stored row, so that the one that
                // is held is the one that the row actually sits in
                var placement = ordinalSequence().storedPlacement(id);
                if (null == placement) {
                    missingInstance(c);
                    return;
                }
                Held held;
                try {
                    held = performHeld(c, id, placement.restriction());
                } catch (DatabaseException e) {
                    if (!isTransactionConflict(e)) {
                        throw e;
                    }
                    held = new Held(Outcome.CONFLICT, null);
                }
                switch (held.outcome()) {
                    case MISSING -> {
                        missingInstance(c);
                        return;
                    }
                    case CONFLICT -> {
                        warn(c, "This " + entity_.getLabel() + " was changed at the same time and the '" + action_.getLabel() + "' action wasn't performed, try again.");
                        redirectToBrowse(c);
                        return;
                    }
                    case NOT_APPLICABLE -> {
                        notApplicable(c);
                        return;
                    }
                    case PERFORMED -> {
                    }
                }
                message = held.message();
            }
            // a handler that produced its own response interrupts the flow
            // itself, so reaching this point means going back to the list
            if (message != null) {
                flash(c, message);
            }
            redirectToBrowse(c);
            return;
        }

        var t = page(c);
        t.setValueEncoded(ENTITY_LABEL_VALUE, entity_.getLabel());
        t.setValueEncoded("crud:actionLabel", action_.getLabel());
        pageTitle(t, action_.getLabel() + " " + entity_.getLabel());
        var state = browseState(c);
        t.setValueEncoded(FORM_URL_VALUE, c.urlFor(routes.actions.get(action_.getName())).pathInfo(String.valueOf(id)).params(state));
        t.setValueEncoded(CANCEL_URL_VALUE, c.urlFor(routes.browse).params(state));

        for (var property : entity_.getListedProperties()) {
            t.setValueEncoded("crud:detailLabel", entity_.getPropertyLabel(property));
            t.setValueEncoded("crud:detailValue", entity_.displayedValue(instance, property));
            t.setValueEncoded("crud:columnClass", columnClass(property));
            t.appendBlock("crud:details", "crud:detail");
        }

        t.setBlock(CONTENT_VALUE, "crud:confirm");
        c.print(t);
    }

    private void notApplicable(Context c) {
        warn(c, "The '" + action_.getLabel() + "' action doesn't apply to this " + entity_.getLabel().toLowerCase(Locale.ROOT) + ".");
        redirectToBrowse(c);
    }

    // performs the action while the list that the instance sits in is
    // held, so that a handler which stores or deletes the instance can't
    // interleave with a move that is renumbering the same list
    Held performHeld(Context c, int id, long restriction) {
        var sequence = ordinalSequence();
        var held = new Held[1];
        sequence.inList(restriction, () -> {
            // a move can have finished between reading where the row sat
            // and holding that list, so the instance is read again here,
            // instead of handing the handler one that it would store over
            // what that move did
            var current = sequence.storedPlacement(id);
            if (null == current) {
                held[0] = new Held(Outcome.MISSING, null);
                return;
            }
            if (current.restriction() != restriction) {
                held[0] = new Held(Outcome.CONFLICT, null);
                return;
            }
            var instance = entity_.createManager(admin_.datasource()).restore(id);
            if (null == instance) {
                held[0] = new Held(Outcome.MISSING, null);
                return;
            }
            forceRequestedIdentifier(instance, id);
            if (!action_.isVisible(instance)) {
                held[0] = new Held(Outcome.NOT_APPLICABLE, null);
                return;
            }
            held[0] = new Held(Outcome.PERFORMED, action_.getHandler().perform(c, instance));
        });
        return held[0];
    }

    enum Outcome {
        PERFORMED,
        MISSING,
        NOT_APPLICABLE,
        CONFLICT
    }

    record Held(Outcome outcome, String message) {
    }
}
