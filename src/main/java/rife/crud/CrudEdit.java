/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.crud.exceptions.*;
import rife.cmf.dam.OrdinalSequence;
import rife.database.exceptions.DatabaseException;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.engine.Context;
import rife.engine.RequestMethod;
import rife.tools.BeanUtils;
import rife.tools.Convert;
import rife.tools.exceptions.BeanUtilsException;
import rife.validation.Validated;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Edits an existing instance of an entity.
 * <p>The instance is restored first and then filled with the values that
 * were submitted. Only the editable properties are filled in, and the
 * identifier is always taken from the URL, which means that a submitted
 * identifier can't retarget the update and that a submitted ordinal can't
 * reorder anything. The saved properties that aren't part of the form are
 * written as the row holds them at the moment of the update, read inside
 * its own transaction, so an edit never stores a stale value for
 * something it didn't ask about.
 * <p>Since only the properties of the form are filled in, an unchecked
 * checkbox is stored as {@code false} instead of keeping the value that it
 * had, which browsers don't send at all.
 * <p>The identifier, the ordinal and the list are read from the database
 * and put back on the instance before it's stored, and what was stored is
 * read back afterwards, so that a callback which changes one of them is
 * reported instead of quietly editing another row.
 * <p>The form carries a digest of the values it was rendered from, so that
 * a submission which was written on top of something that isn't stored
 * anymore is refused instead of overwriting what somebody else saved in the
 * meantime. The form comes back with what was typed kept in its fields,
 * each field that differs from what is stored now saying so underneath, and
 * a fresh digest, so that submitting again overwrites knowingly. The digest
 * is checked once more inside the transaction of the update, which first
 * holds what it updates: the whole list for an entity that is ordered
 * manually, and the row itself for one that isn't. Two submissions that
 * arrive at the same moment therefore follow each other, and the second one
 * notices what the first one saved.
 *
 * @see CrudAdmin
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class CrudEdit<T> extends CrudElement<T> {
    CrudEdit(CrudAdmin admin, CrudEntity<T> entity) {
        super(admin, entity);
    }

    protected String pageKind() {
        return "edit";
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
        // a forged request can't change what the browse page refused
        if (!entity_.getOptions().isEditable(c, instance)) {
            notEditable(c, instance);
            return;
        }

        // the page is titled by what is stored, not by what was typed
        var title = text(c, "crud.edit.title", named(c, instance));
        var manager = entity_.createManager(admin_.datasource());
        var routes = admin_.routes(entity_);
        var id = requestedIdentifier(c);

        // the digest of what is stored right now rides along in the form,
        // so that a submission says what it was written on top of
        var baseline = entity_.stateDigest(instance);
        Map<String, String> conflicts = null;

        if (c.method() == RequestMethod.POST) {
            var submitted_baseline = c.parameter("crudBaseline");
            // the validation is reset before the values arrive, since
            // filling in a value that can't be converted is what reports it
            resetValidation(instance);
            // only the properties that the form actually shows are filled in,
            // so that a forged request can't reach the ones that it hides
            fillFromForm(c, instance, entity_.getEditableProperties(), true);
            normalizeLineEndings(instance, entity_.getEditableProperties());
            forceIdentifier(instance, id);

            // a submission that was written on top of something that isn't
            // stored anymore would overwrite what somebody else saved in the
            // meantime, without either of them being told
            if (submitted_baseline != null && !submitted_baseline.equals(baseline)) {
                var stored = manager.restore(id);
                if (null == stored) {
                    missingInstance(c);
                    return;
                }
                conflicts = conflictHints(c, stored, instance);
                refused(c, conflictMessage(c));
            } else {
                // the list and the ordinal that this edit is held to are read
                // straight from the table, since a callback of the restore can
                // have given the instance different ones on the way out of the
                // database, and they're put back on the instance so that the
                // update stores what was actually there
                var sequence = entity_.isOrdered() ? ordinalSequence() : null;
                var restriction = -1L;
                var ordinal = -1;
                if (sequence != null) {
                    var placement = sequence.storedPlacement(id);
                    if (null == placement) {
                        missingInstance(c);
                        return;
                    }
                    ordinal = placement.ordinal();
                    restriction = placement.restriction();
                    forceProperty(instance, entity_.getOrdinal(), ordinal);
                    if (entity_.getOrdinalRestriction() != null) {
                        forceProperty(instance, entity_.getOrdinalRestriction(), restriction);
                    }
                }

                // the validation and the hooks run inside the update,
                // on the row as it's stored once that has started
                var unprepared = beforePrepare(instance);
                var previous = new java.util.concurrent.atomic.AtomicReference<T>();
                var outcome = update(c, manager, instance, id, restriction, ordinal, submitted_baseline, previous);
                if (outcome == Outcome.CONFLICT || outcome == Outcome.INVALID) {
                    undoPrepare(instance, unprepared);
                }
                if (outcome == Outcome.CONFLICT) {
                    // somebody saved between the check above and the
                    // transaction of the update, so what is stored
                    // now is read again for the form to show
                    var stored = manager.restore(id);
                    if (null == stored) {
                        missingInstance(c);
                        return;
                    }
                    baseline = entity_.stateDigest(stored);
                    conflicts = conflictHints(c, stored, instance);
                    refused(c, conflictMessage(c));
                } else if (outcome != Outcome.INVALID) {
                    switch (outcome) {
                        case MISSING -> missingInstance(c);
                        case UPDATED -> {
                            var written = writtenRow(c, instance);
                            var removal_failed = removeFiles(c, previous.get(), removedFiles(previous.get(), written))
                                                 | replaceFiles(c, previous.get(), written);
                            committed(c, "afterUpdateCommit", entity_.getOptions().getAfterUpdateCommitHooks(), instance, "crud.edit.done", removal_failed);
                            redirectToBrowse(c);
                        }
                        case REFUSED -> {
                            warn(c, text(c, "crud.edit.failed", named(c, storedOr(manager, id, instance))));
                            redirectToBrowse(c);
                        }
                        case NOT_EDITABLE -> notEditable(c, storedOr(manager, id, instance));
                        case MOVED_AWAY -> {
                            warn(c, text(c, "crud.edit.moved", named(c, storedOr(manager, id, instance))));
                            redirectToBrowse(c);
                        }
                        default -> {
                        }
                    }
                    return;
                }
            }
        }

        var t = page(c);
        t.setValueEncoded(FORM_TITLE_VALUE, title);
        pageTitle(c, t, title);
        // the form posts to a URL that keeps the browse state, so that a
        // successful submission still lands back on the page it came from
        var state = browseState(c);
        // like the title, the row's pages and links are those of what is
        // stored, not of a submission that was refused
        var stored = c.method() == RequestMethod.POST ? storedOr(manager, id, instance) : instance;
        var row_name = nameOf(c, entity_, stored);
        if (appendRowPages(c, t, stored, id, state, row_name) > 0) {
            t.setBlock("crud:formPages", "crud:formPages");
        }
        t.setValueEncoded(FORM_URL_VALUE, c.urlFor(routes.edit).pathInfo(String.valueOf(id)).params(state));
        t.setValueEncoded(CANCEL_URL_VALUE, c.urlFor(routes.browse).params(state));
        t.setValueEncoded(SUBMIT_LABEL_VALUE, text(c, "crud.edit.submit"));
        t.setValueEncoded("crud:baselineDigest", baseline);
        t.blankValue("crud:fileBaselines");
        for (var file : fileDigests(stored).entrySet()) {
            t.setValueEncoded("crud:fileBaseline", file.getKey() + ":" + file.getValue());
            t.appendBlock("crud:fileBaselines", "crud:fileBaseline");
        }
        t.setBlock("crud:baseline", "crud:baseline:present");
        var form = new CrudFormBuilder(entity_, c.template("crud.fields"), false, c.method() == RequestMethod.POST ? c : null, admin_.textsFor(c));
        form.choices(property -> choices(c, property));
        form.files(property -> storedFile(c, t, stored, property));
        multipart(t, entity_.getEditableProperties());
        if (conflicts != null) {
            form.conflicts(conflicts);
        }
        t.setValue("errors", form.generateErrors(instance, refusalMessage(c)));
        t.setValue("crud:fields", form.generateFields(instance));
        // what the row shows that the form doesn't enter still says which
        // instance this is, like the list that it belongs to or its status
        var unentered = new ArrayList<String>();
        for (var property : detailProperties()) {
            if (!entity_.getEditableProperties().contains(property)) {
                unentered.add(property);
            }
        }
        if (unentered.isEmpty()) {
            t.blankValue("crud:formDetails");
        } else {
            appendDetails(c, t, instance, unentered);
            t.setBlock("crud:formDetails", "crud:formDetails:present");
        }
        appendPointingBack(c, t, instance, true);
        t.setBlock(CONTENT_VALUE, "crud:form");
        c.print(t);
    }

    // what wasn't saved is named the way the list still shows it, rather
    // than by what was typed into the form
    private T storedOr(GenericQueryManager<T> manager, int id, T submitted) {
        var stored = manager.restore(id);
        return null == stored ? submitted : stored;
    }

    private void notEditable(Context c, T instance) {
        warn(c, text(c, "crud.edit.notAllowed", named(c, instance)));
        redirectToBrowse(c);
    }

    // updates an instance, holding the whole list that it sits in when the
    // entity is ordered; an update doesn't offer the ordinal or the list,
    // and holding the list makes it possible to notice a callback that
    // changes them anyway, which would move the instance somewhere that
    // nothing was keeping the ordinals apart
    private Outcome update(Context c, GenericQueryManager<T> manager, T instance, int id, long restriction, int ordinal, String baseline, java.util.concurrent.atomic.AtomicReference<T> previous) {
        try {
            return storingFiles(c, () -> updateWithin(c, manager, instance, id, restriction, ordinal, baseline, previous));
        } catch (FileNotStoredException e) {
            refused(c, fileNotStoredMessage(c, e, "crud.edit.fileNotStored"));
            return Outcome.INVALID;
        } catch (DatabaseException e) {
            if (isTransactionConflict(e)) {
                refused(c, entityText(c, "crud.edit.conflict"));
                return Outcome.INVALID;
            }
            if (!isConstraintViolation(e)) {
                throw e;
            }
            // the uniqueness was still free when it was validated, so the
            // form comes back with what has become wrong in the meantime
            refused(c, entityText(c, "crud.form.constrained"));
            return Outcome.INVALID;
        }
    }

    private Outcome updateWithin(Context c, GenericQueryManager<T> manager, T instance, int id, long restriction, int ordinal, String baseline, java.util.concurrent.atomic.AtomicReference<T> previous) {
        if (!entity_.isOrdered()) {
            // the identifier is checked after the update, so the update has
            // to be something that can still be taken back
            var outcome = new Outcome[]{Outcome.INVALID};
            inTransaction(() -> {
                lockRow(manager, id);
                outcome[0] = updateOnce(c, manager, instance, id, baseline, previous);
                if (outcome[0] == Outcome.UPDATED) {
                    // a callback of the update can have put another identifier
                    // on the instance, which would hand the hooks an instance
                    // that names a different row than the one that was written
                    forceIdentifier(instance, id);
                    performHooks(c, "afterUpdate", entity_.getOptions().getAfterUpdateHooks(), instance);
                    storeFiles(c, instance, id);
                }
            });
            return outcome[0];
        }

        var sequence = ordinalSequence();
        var outcome = new Outcome[]{Outcome.INVALID};
        sequence.inList(restriction, () -> {
            // the row can have been moved or removed between reading where
            // it sat and locking that list, which would update the row
            // while something else is ordering the list that it went to
            var current = sequence.storedPlacement(id);
            if (null == current) {
                outcome[0] = Outcome.MISSING;
                return;
            }
            if (current.restriction() != restriction || current.ordinal() != ordinal) {
                outcome[0] = Outcome.MOVED_AWAY;
                return;
            }
            outcome[0] = updateOnce(c, manager, instance, id, baseline, previous);
            if (outcome[0] != Outcome.UPDATED) {
                return;
            }

            // the columns are read straight from the table inside the
            // transaction that wrote them, so that a callback which changed
            // the list or the ordinal and put them back on the instance
            // afterwards is still noticed
            verifyPlacement(sequence, id, restriction, ordinal);

            // the hooks, the commit hooks and the message all name the row
            // that was written
            forceStoredPlacement(instance, id, restriction, ordinal);
            var hooks = entity_.getOptions().getAfterUpdateHooks();
            if (!hooks.isEmpty()) {
                performHooks(c, "afterUpdate", hooks, instance);
                // a hook that stored the instance again can have moved it
                // out of the list that is being held, which the ordinals of
                // the list it went to aren't protected against
                verifyPlacement(sequence, id, restriction, ordinal);
            }
            storeFiles(c, instance, id);
        });
        return outcome[0];
    }

    private void verifyPlacement(OrdinalSequence sequence, int id, long restriction, int ordinal) {
        if (!sequence.isPlacedAt(id, restriction, ordinal)) {
            throw new PlacementChangedException(entity_.getBeanClass(), id, restriction, ordinal);
        }
    }

    private Outcome updateOnce(Context c, GenericQueryManager<T> manager, T instance, int id, String baseline, java.util.concurrent.atomic.AtomicReference<T> previous) {
        // the row is read again inside this transaction: the digest is
        // judged against it, and the columns that the form doesn't enter
        // are carried over from it
        var current = manager.restore(id);
        if (null == current) {
            return Outcome.MISSING;
        }
        forceRequestedIdentifier(current, id);
        // what a file store removes is what the row kept before the update
        previous.set(current);
        if (!entity_.getOptions().isEditable(c, current)) {
            return Outcome.NOT_EDITABLE;
        }
        // the form's own check runs before anything else, so this one only
        // catches a save that landed between that check and this transaction
        if (baseline != null && !entity_.stateDigest(current).equals(baseline)) {
            return Outcome.CONFLICT;
        }
        // a file is judged against the row in the same way, but only when
        // the form replaces or removes it
        if (!overwrittenFiles(c, current).isEmpty()) {
            return Outcome.CONFLICT;
        }

        // an update writes every saved column while the form only entered
        // the editable ones, so what it never asked about is written as the
        // row holds it right now, the way the identifier and the ordinal
        // already are, instead of as this request found it; that happens
        // before the validation and the hooks, so that they decide on what
        // is stored now and a value that a hook puts on the instance is kept
        for (var property : entity_.uneditedSavedProperties()) {
            if (checkedProperties(c).contains(property)) {
                continue;
            }
            try {
                BeanUtils.setPropertyValue(instance, property, BeanUtils.getPropertyValue(current, property));
            } catch (BeanUtilsException e) {
                throw new PropertyAccessException(entity_.getBeanClass(), property, e);
            }
        }
        // the digest leaves files out, so one that was replaced since this
        // request read the row is only kept by carrying it over here
        for (var property : entity_.getEditableProperties()) {
            if (entity_.isPersisted(property) && isFileKept(c, property)) {
                try {
                    BeanUtils.setPropertyValue(instance, property, BeanUtils.getPropertyValue(current, property));
                } catch (BeanUtilsException e) {
                    throw new PropertyAccessException(entity_.getBeanClass(), property, e);
                }
            }
        }

        prepare(c, instance);
        forceIdentifier(instance, id);
        if (!validate(instance, manager)) {
            return Outcome.INVALID;
        }
        var refusal = checkHooks(c, "beforeUpdate", entity_.getOptions().getBeforeUpdateHooks(), instance);
        if (refusal != null) {
            refused(c, refusal);
            return Outcome.INVALID;
        }

        // the identifier is put back right before the update, since a
        // callback of the validation can have pointed the instance at
        // another row in the meantime
        forceIdentifier(instance, id);

        // an update instead of a save, so that an instance that was deleted
        // in the meantime is reported as gone instead of being stored again
        // as a new one, and a constraint that the database refuses isn't
        // caught here so that the transaction around this takes back what
        // the callbacks did instead of committing it with nothing stored
        var updated = manager.update(instance);
        if (updated != -1) {
            // the identifier that the manager worked with says which row was
            // written, while the one on the instance is whatever a callback
            // left behind afterwards
            if (updated != id) {
                throw new CallbackChangedIdentifierException(entity_.getBeanClass(), id, updated);
            }
            return Outcome.UPDATED;
        }
        // nothing was updated because the instance is gone, or because a
        // callback of the bean refused the update
        return manager.restore(id) == null ? Outcome.MISSING : Outcome.REFUSED;
    }

    private enum Outcome {
        UPDATED,
        MOVED_AWAY,
        REFUSED,
        MISSING,
        NOT_EDITABLE,
        INVALID,
        CONFLICT
    }

    private String nowStored(Context c, String value) {
        return nowStored(c, "crud.form.nowStored", value);
    }

    private String nowStored(Context c, String key, String value) {
        return value.isEmpty() ? text(c, "crud.form.nowStoredNothing") : text(c, key, value);
    }

    // collects, for every field whose stored value differs from what saving
    // would write, what is stored right now, so that the editor can
    // reconcile knowingly: every hint says exactly what saving again would
    // overwrite, their own edits included
    private Map<String, String> conflictHints(Context c, T stored, T filled) {
        var hints = new java.util.LinkedHashMap<String, String>();
        var overwritten = overwrittenFiles(c, stored);
        for (var property : entity_.getEditableProperties()) {
            if (entity_.isFile(property)) {
                if (overwritten.contains(property)) {
                    var now = entity_.rawValue(stored, property);
                    hints.put(property, null == now ? text(c, "crud.form.nowStoredNothing") :
                        entity_.isStoredFile(property) ? text(c, "crud.form.nowStoredFile", entity_.formattedValue(stored, property, admin_.textsFor(c))) :
                        nowStored(c, "crud.form.nowStoredInStore", entity_.formattedValue(stored, property, admin_.textsFor(c))));
                }
                continue;
            }
            var now = entity_.inputValue(stored, property);
            var submitted = entity_.inputValue(filled, property);
            if (!java.util.Objects.equals(now, submitted)) {
                if (entity_.isPicking(property)) {
                    hints.put(property, nowStored(c, cappedNamesOf(c, pickedInstances(c, stored, property))));
                    continue;
                }

                var referenced = referencedInstance(c, stored, property);
                var label = givenLabel(c, entity_, stored, property);
                if (null == label) {
                    label = referenced != null ? referenced.name() : entity_.valueLabel(property, entity_.rawValue(stored, property));
                }
                hints.put(property, nowStored(c, now == null ? "" : label != null ? label : entity_.displayedAnswer(property, now, admin_.textsFor(c))));
            }
        }
        return hints;
    }

    private Map<String, String> fileDigests(T instance) {
        var digests = new java.util.LinkedHashMap<String, String>();
        for (var property : entity_.getEditableProperties()) {
            if (entity_.isFile(property)) {
                digests.put(property, entity_.fileDigest(instance, property));
            }
        }
        return digests;
    }

    // the files that the form replaces or removes while the row holds
    // another one than the form was written on top of; a form that leaves
    // a file alone keeps whichever one is stored
    private List<String> overwrittenFiles(Context c, T stored) {
        var overwritten = new ArrayList<String>();
        var submitted = c.parameterValues("crudFileBaseline");
        if (null == submitted) {
            return overwritten;
        }
        for (var value : submitted) {
            var separator = value.lastIndexOf(':');
            if (separator < 0) {
                continue;
            }
            var property = value.substring(0, separator);
            if (entity_.isFile(property) && entity_.getEditableProperties().contains(property) && !isFileKept(c, property) &&
                !overwritten.contains(property) && !value.substring(separator + 1).equals(entity_.fileDigest(stored, property))) {
                overwritten.add(property);
            }
        }
        return overwritten;
    }

    private String conflictMessage(Context c) {
        return entityText(c, "crud.edit.changedMeanwhile");
    }

    private boolean validate(T instance, GenericQueryManager<T> manager) {
        if (!(instance instanceof Validated validated)) {
            return true;
        }
        if (validated.validate(manager)) {
            return true;
        }
        // content isn't read with the row and an update leaves it as it is
        var content = new java.util.HashSet<String>();
        for (var property : entity_.contentProperties()) {
            content.add(entity_.subjectOfProperty(property));
        }
        var remaining = new java.util.LinkedHashSet<rife.validation.ValidationError>();
        for (var error : validated.getValidationErrors()) {
            if (!content.contains(error.getSubject())) {
                remaining.add(error);
            }
        }
        // a bean can refuse without saying why
        if (remaining.size() == validated.getValidationErrors().size()) {
            return false;
        }
        validated.replaceValidationErrors(remaining);
        return remaining.isEmpty();
    }

    private void forceIdentifier(T instance, int id) {
        forceProperty(instance, entity_.getIdentifier(), id);
    }

}
