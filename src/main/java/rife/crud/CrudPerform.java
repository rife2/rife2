/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.crud.exceptions.ActionRefusedException;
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
 * with what a move that finished in the meantime left behind. On an entity
 * that isn't ordered, the row itself is held instead before the instance is
 * read again, so that a save which arrives meanwhile waits for the action.
 * <p>The handler always runs inside a transaction. An exception takes back
 * what it did, while producing its own response commits it. A handler that
 * throws an {@link rife.crud.exceptions.ActionRefusedException} refuses the
 * action, its message is shown as a warning and what it did is taken back.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudAction
 * @since 1.11.0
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
        if (!action_.isVisible(c, instance)) {
            notApplicable(c, instance);
            return;
        }

        var routes = admin_.routes(entity_);
        var id = requestedIdentifier(c);

        // only a POST changes anything, so that a crawler or a preview that
        // merely looks at an action URL can't perform it
        if (c.method() == RequestMethod.POST) {
            String message;
            if (!entity_.isOrdered()) {
                // a refusal takes back what the handler already stored, the
                // way it does for an ordered entity
                var performed = new Held[1];
                try {
                    inTransaction(() -> {
                        lockRow(entity_.createManager(admin_.datasource()), id);
                        performed[0] = performCurrent(c, id);
                    });
                } catch (ActionRefusedException e) {
                    warn(c, e.getMessage());
                    redirectToBrowse(c);
                    return;
                } catch (DatabaseException e) {
                    if (!isTransactionConflict(e)) {
                        throw e;
                    }
                    warn(c, named(c, instance) + " was changed at the same time and the '" + action_.getLabel() + "' action wasn't performed, try again.");
                    redirectToBrowse(c);
                    return;
                }
                switch (performed[0].outcome()) {
                    case MISSING -> {
                        missingInstance(c);
                        return;
                    }
                    case NOT_APPLICABLE -> {
                        notApplicable(c, instance);
                        return;
                    }
                    default -> {
                    }
                }
                message = performed[0].message();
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
                } catch (ActionRefusedException e) {
                    warn(c, e.getMessage());
                    redirectToBrowse(c);
                    return;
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
                        warn(c, named(c, instance) + " was changed at the same time and the '" + action_.getLabel() + "' action wasn't performed, try again.");
                        redirectToBrowse(c);
                        return;
                    }
                    case NOT_APPLICABLE -> {
                        notApplicable(c, instance);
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
        String title = null;
        if (action_.getTitle() != null) {
            title = action_.getTitle().title(c, instance);
        }
        if (null == title || title.isBlank()) {
            title = action_.getLabel() + ": " + named(c, instance);
        }
        t.setValueEncoded(FORM_TITLE_VALUE, title);
        pageTitle(t, title);
        var state = browseState(c);
        t.setValueEncoded(FORM_URL_VALUE, c.urlFor(routes.actions.get(action_.getName())).pathInfo(String.valueOf(id)).params(state));
        t.setValueEncoded(CANCEL_URL_VALUE, c.urlFor(routes.browse).params(state));

        appendDetails(c, t, instance, detailProperties());

        t.setBlock(CONTENT_VALUE, "crud:confirm");
        c.print(t);
    }

    private void notApplicable(Context c, T instance) {
        warn(c, "The '" + action_.getLabel() + "' action doesn't apply to " + named(c, instance) + ".");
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
            held[0] = performCurrent(c, id);
        });
        return held[0];
    }

    // the instance is read again where the action is performed, so that the
    // handler gets what is stored then and visibleWhen decides on that
    private Held performCurrent(Context c, int id) {
        var instance = entity_.createManager(admin_.datasource()).restore(id);
        if (null == instance) {
            return new Held(Outcome.MISSING, null);
        }
        forceRequestedIdentifier(instance, id);
        if (!action_.isVisible(c, instance)) {
            return new Held(Outcome.NOT_APPLICABLE, null);
        }
        return new Held(Outcome.PERFORMED, action_.getHandler().perform(c, instance));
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
