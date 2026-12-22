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
 * <p>The instance is read again once the deletion holds its row, or the
 * list that it sits in on an entity that is ordered manually, and that is
 * the instance that decides whether it can be deleted and that the hooks
 * receive, so a change that finished in the meantime is taken into account
 * and one that arrives meanwhile waits for the deletion.
 * <p>What the content management framework stores for the properties with a
 * {@code mimeType} is deleted with the instance, from the datasource of the
 * administration and the repository of each property. An entity with a
 * {@linkplain CrudEntityOptions#table table} of its own can share the
 * location of that content with another one, so its content is left alone.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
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
        if (!entity_.getOptions().isDeletable(c, instance)) {
            warn(c, text(c, "crud.delete.notAllowed", named(c, instance)));
            redirectToBrowse(c);
            return;
        }
        var linked = lockedLinksRefusal(c, instance);
        if (linked != null) {
            warn(c, linked);
            redirectToBrowse(c);
            return;
        }

        var routes = admin_.routes(entity_);
        var id = requestedIdentifier(c);

        if (c.method() == RequestMethod.POST) {
            Result result;
            try {
                result = delete(c, id);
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
                    // the commit hooks get the row that was deleted, which can differ
                    // from the one this request read before it was held
                    @SuppressWarnings("unchecked") var deleted = (T) result.deleted();
                    var removal_failed = removeFiles(c, deleted, storedFiles(deleted));
                    committed(c, "afterDeleteCommit", entity_.getOptions().getAfterDeleteCommitHooks(), deleted, "crud.delete.done", removal_failed);
                    redirectToBrowseWithoutRow(c);
                    return;
                }
                case MISSING -> {
                    // it was already gone, which isn't the same as a
                    // callback of the bean having refused the deletion
                    missingInstance(c);
                    return;
                }
                case NOT_DELETABLE -> warn(c, text(c, "crud.delete.notAllowed", named(c, instance)));
                case REFUSED -> warn(c, result.message());
                case NOT_DELETED -> warn(c, text(c, "crud.delete.failed", named(c, instance)));
                case CONFLICT -> warn(c, text(c, "crud.delete.conflict", named(c, instance)));
                case CONSTRAINED -> flash(c, FLASH_ERROR, text(c, "crud.delete.constrained", named(c, instance)));
            }
            redirectToBrowse(c);
            return;
        }

        var t = page(c);
        var title = text(c, "crud.delete.title", named(c, instance));
        t.setValueEncoded(FORM_TITLE_VALUE, title);
        pageTitle(c, t, title);
        var state = browseState(c);
        t.setValueEncoded(FORM_URL_VALUE, c.urlFor(routes.delete).pathInfo(String.valueOf(id)).params(state));
        t.setValueEncoded(CANCEL_URL_VALUE, c.urlFor(routes.browse).params(state));

        // the links go with the instance, so they're named whether they're
        // listed or not
        var details = detailProperties();
        for (var property : entity_.pickingProperties()) {
            if (!details.contains(property)) {
                details.add(property);
            }
        }
        appendDetails(c, t, instance, details);
        appendPointingBack(c, t, instance, false);

        t.setBlock(CONTENT_VALUE, "crud:delete");
        c.print(t);
    }

    // deletes an instance, leaving the ones that it was ordered between in
    // the order that they were already in; the deletion and the hooks that
    // follow a successful one share a single transaction, so that a hook
    // which throws takes the deletion back
    Result delete(Context c, int id) {
        var manager = entity_.createManager(admin_.datasource());
        if (!entity_.isOrdered()) {
            var result = new Result[1];
            inTransaction(() -> {
                // the decision is taken again on the row as it's stored once
                // the transaction holds it, the way an ordered deletion takes
                // it once its list is held
                lockRow(manager, id);
                var current = manager.restore(id);
                if (null == current) {
                    result[0] = new Result(Outcome.MISSING, null);
                    return;
                }
                forceRequestedIdentifier(current, id);
                if (!entity_.getOptions().isDeletable(c, current)) {
                    result[0] = new Result(Outcome.NOT_DELETABLE, null);
                    return;
                }
                var linked = lockedLinksRefusal(c, current);
                if (linked != null) {
                    result[0] = new Result(Outcome.REFUSED, linked);
                    return;
                }
                var refusal = checkHooks(c, "beforeDelete", entity_.getOptions().getBeforeDeleteHooks(), current);
                if (refusal != null) {
                    result[0] = new Result(Outcome.REFUSED, refusal);
                    return;
                }
                result[0] = deleteOnce(c, manager, current, id);
            });
            return resultOf(result[0]);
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
            if (!entity_.getOptions().isDeletable(c, held)) {
                result[0] = new Result(Outcome.NOT_DELETABLE, null);
                return;
            }
            var linked = lockedLinksRefusal(c, held);
            if (linked != null) {
                result[0] = new Result(Outcome.REFUSED, linked);
                return;
            }
            var refusal = checkHooks(c, "beforeDelete", entity_.getOptions().getBeforeDeleteHooks(), held);
            if (refusal != null) {
                result[0] = new Result(Outcome.REFUSED, refusal);
                return;
            }
            result[0] = deleteOnce(c, manager, held, id);
        });
        return resultOf(result[0]);
    }

    // a transaction that's rolled back from inside ends without a result
    private static Result resultOf(Result result) {
        return null == result ? new Result(Outcome.NOT_DELETED, null) : result;
    }

    private Result deleteOnce(Context c, GenericQueryManager<T> manager, T instance, int id) {
        if (!manager.delete(id)) {
            return new Result(manager.restore(id) == null ? Outcome.MISSING : Outcome.NOT_DELETED, null);
        }
        admin_.deleteContent(entity_, id);
        performHooks(c, "afterDelete", entity_.getOptions().getAfterDeleteHooks(), instance);
        return new Result(Outcome.DELETED, null, instance);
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

    record Result(Outcome outcome, String message, Object deleted) {
        Result(Outcome outcome, String message) {
            this(outcome, message, null);
        }
    }
}
