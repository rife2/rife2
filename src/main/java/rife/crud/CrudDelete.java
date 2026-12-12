/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.database.exceptions.DatabaseException;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.engine.Context;
import rife.engine.RequestMethod;

/**
 * Deletes an existing instance of an entity, after a confirmation.
 * <p>The instance is shown before it's deleted, so that you can see what
 * you're about to lose. A deletion that the database refuses because it
 * would break a constraint, like a record that still refers to this one,
 * is reported with a message instead of an exception page, while the
 * failures that aren't about that are reported like any other.
 * <p>On an entity that is ordered manually, the instance is read again once
 * the list that it sits in is held, and that is the instance that decides
 * whether it can be deleted and that the hooks receive, so a change that
 * finished in the meantime is taken into account.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11
 */
public class CrudDelete<T> extends CrudElement<T> {
    CrudDelete(CrudAdmin admin, CrudEntity<T> entity) {
        super(admin, entity);
    }

    protected String pageKind() {
        return "delete";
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
        // a forged request can't delete what the browse page refused
        if (!entity_.getOptions().isDeletable(instance)) {
            warn(c, "This " + entity_.getLabel() + " can't be deleted.");
            redirectToBrowse(c);
            return;
        }

        var routes = admin_.routes(entity_);
        var id = requestedIdentifier(c);

        if (c.method() == RequestMethod.POST) {
            Result result;
            try {
                result = delete(c, instance, id);
            } catch (DatabaseException e) {
                if (isTransactionConflict(e)) {
                    result = new Result(Outcome.CONFLICT, null);
                } else if (isConstraintViolation(e)) {
                    // the database refused it, which the drivers report the
                    // same way for a reference that is still there, a
                    // uniqueness that would be broken and a check that
                    // doesn't hold
                    result = new Result(Outcome.CONSTRAINED, null);
                } else {
                    throw e;
                }
            }
            switch (result.outcome()) {
                case DELETED -> {
                    flash(c, entity_.getLabel() + " has been deleted.");
                    redirectToBrowseWithoutRow(c);
                    return;
                }
                case MISSING -> {
                    // it was already gone, which isn't the same as a
                    // callback of the bean having refused the deletion
                    missingInstance(c);
                    return;
                }
                case NOT_DELETABLE -> warn(c, "This " + entity_.getLabel() + " can't be deleted.");
                case REFUSED -> warn(c, result.message());
                case NOT_DELETED -> warn(c, "This " + entity_.getLabel() + " hasn't been deleted.");
                case CONFLICT -> warn(c, "This " + entity_.getLabel() + " was changed at the same time and hasn't been deleted, try again.");
                case CONSTRAINED -> flash(c, FLASH_ERROR, "This " + entity_.getLabel() + " can't be deleted, since a constraint in the database doesn't allow it.");
            }
            redirectToBrowse(c);
            return;
        }

        var t = page(c);
        t.setValueEncoded(ENTITY_LABEL_VALUE, entity_.getLabel());
        pageTitle(t, "Delete " + entity_.getLabel());
        var state = browseState(c);
        t.setValueEncoded(FORM_URL_VALUE, c.urlFor(routes.delete).pathInfo(String.valueOf(id)).params(state));
        t.setValueEncoded(CANCEL_URL_VALUE, c.urlFor(routes.browse).params(state));

        for (var property : entity_.getListedProperties()) {
            t.setValueEncoded("crud:detailLabel", entity_.getPropertyLabel(property));
            t.setValueEncoded("crud:detailValue", entity_.displayedValue(instance, property));
            t.setValueEncoded("crud:columnClass", columnClass(property));
            t.appendBlock("crud:details", "crud:detail");
        }

        t.setBlock(CONTENT_VALUE, "crud:delete");
        c.print(t);
    }

    // deletes an instance, leaving the ones that it was ordered between in
    // the order that they were already in; the deletion and the hooks that
    // follow a successful one share a single transaction, so that a hook
    // which throws takes the deletion back
    Result delete(Context c, T instance, int id) {
        var manager = entity_.createManager(admin_.datasource());
        if (!entity_.isOrdered()) {
            var refusal = checkHooks(c, "beforeDelete", entity_.getOptions().getBeforeDeleteHooks(), instance);
            if (refusal != null) {
                return new Result(Outcome.REFUSED, refusal);
            }
            var result = new Result[1];
            inTransaction(() -> result[0] = deleteOnce(c, manager, instance, id));
            return result[0];
        }

        // the gap that this leaves behind doesn't have to be closed, since
        // the instances are moved through the order that their ordinals put
        // them in rather than through the values themselves
        // the list comes from the stored row, so that the one that is
        // locked is the one that the row is actually being taken out of
        var sequence = ordinalSequence();
        var placement = sequence.storedPlacement(id);
        if (null == placement) {
            return new Result(Outcome.MISSING, null);
        }
        var result = new Result[1];
        sequence.inList(placement.restriction(), () -> {
            // the row can have been changed between the request reading it
            // and this holding its list, so what decides about the deletion
            // and what the hooks receive is read again here
            var current = sequence.storedPlacement(id);
            if (null == current) {
                result[0] = new Result(Outcome.MISSING, null);
                return;
            }
            if (current.restriction() != placement.restriction()) {
                result[0] = new Result(Outcome.CONFLICT, null);
                return;
            }
            var held = manager.restore(id);
            if (null == held) {
                result[0] = new Result(Outcome.MISSING, null);
                return;
            }
            forceRequestedIdentifier(held, id);
            if (!entity_.getOptions().isDeletable(held)) {
                result[0] = new Result(Outcome.NOT_DELETABLE, null);
                return;
            }
            var refusal = checkHooks(c, "beforeDelete", entity_.getOptions().getBeforeDeleteHooks(), held);
            if (refusal != null) {
                result[0] = new Result(Outcome.REFUSED, refusal);
                return;
            }
            result[0] = deleteOnce(c, manager, held, id);
        });
        return result[0];
    }

    private Result deleteOnce(Context c, GenericQueryManager<T> manager, T instance, int id) {
        if (!manager.delete(id)) {
            return new Result(manager.restore(id) == null ? Outcome.MISSING : Outcome.NOT_DELETED, null);
        }
        performHooks(c, "afterDelete", entity_.getOptions().getAfterDeleteHooks(), instance);
        return new Result(Outcome.DELETED, null);
    }

    enum Outcome {
        DELETED,
        MISSING,
        NOT_DELETABLE,
        REFUSED,
        NOT_DELETED,
        CONFLICT,
        CONSTRAINED
    }

    record Result(Outcome outcome, String message) {
    }
}
