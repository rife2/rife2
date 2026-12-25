/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.crud.exceptions.*;
import rife.engine.Context;
import rife.engine.UploadSettings;
import rife.template.Template;
import rife.tools.BeanUtils;
import rife.tools.ClassUtils;
import rife.tools.Convert;
import rife.tools.exceptions.ConversionException;
import rife.tools.exceptions.BeanUtilsException;
import rife.validation.*;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * Generates the form fields of an entity from the constraints of its
 * properties.
 * <p>The type of a property and its constraints decide which field is
 * generated: a property that is constrained to a list becomes a select, a
 * boolean becomes a checkbox, a text that can be long or that has several
 * lines becomes a textarea, a {@code LocalDate} without a format and a date
 * whose format is exactly what a native date control submits become that
 * control, and the lengths and the mandatory properties end up as the
 * corresponding attributes, so that the browser validates what it can
 * before anything is submitted.
 * <p>A field of a form that was submitted shows what was typed into it
 * instead of what the instance holds, so that a value that couldn't be
 * converted comes back as it was entered and can be corrected.
 * <p>All the markup comes from the {@code crud.fields} template, which
 * makes the generated fields as easy to restyle as the rest of the
 * administration.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
class CrudFormBuilder {
    private final CrudEntity<?> entity_;
    private final Template fields_;
    private final boolean adding_;
    private final Context submitted_;
    private final CrudTexts texts_;
    private Map<String, String> conflicts_ = Map.of();
    private java.util.function.Function<String, List<CrudElement.Choice>> choices_ = property -> null;
    private java.util.function.Function<String, StoredFile> files_ = property -> null;

    // what an edit form says about the file that a property holds now
    record StoredFile(String content, boolean markup, String downloadUrl, boolean removable) {
    }

    CrudFormBuilder(CrudEntity<?> entity, Template fields, boolean adding) {
        this(entity, fields, adding, null, CrudTexts.english());
    }

    CrudFormBuilder(CrudEntity<?> entity, Template fields, boolean adding, Context submitted, CrudTexts texts) {
        entity_ = entity;
        fields_ = texts.apply(fields);
        adding_ = adding;
        submitted_ = submitted;
        texts_ = texts;
    }

    // the limit of the administration that the form was sent to
    private long uploadLimit() {
        var router = null == submitted_ ? null : submitted_.router();
        return (null == router ? new UploadSettings() : router.uploadSettings()).getSizeLimit();
    }

    private String text(String key, Object... values) {
        return texts_.get(key, values);
    }

    // shows, underneath every field this names, what is stored right now,
    // so that an edit which ran into somebody else's can be reconciled
    // knowingly
    void conflicts(Map<String, String> conflicts) {
        conflicts_ = conflicts;
    }

    // offers the instances that a property refers to, by their names, for
    // each property that this tells them for
    void choices(java.util.function.Function<String, List<CrudElement.Choice>> choices) {
        choices_ = choices;
    }

    // says, above each file field this tells it for, what's stored now
    void files(java.util.function.Function<String, StoredFile> files) {
        files_ = files;
    }

    String generateFields(Object instance) {
        var errors = errorsBySubject(instance);
        var result = new StringBuilder();
        var properties = adding_ ? entity_.getAddableProperties() : entity_.getEditableProperties();
        var sections = entity_.getOptions().getSections();
        var sectioned = new HashSet<String>();
        for (var section : sections.values()) {
            sectioned.addAll(section);
        }
        for (var property : properties) {
            if (!sectioned.contains(property)) {
                result.append(field(instance, property, errors.get(property)));
            }
        }
        for (var section : sections.entrySet()) {
            var fields = new StringBuilder();
            // a section lists its fields in the order that it wants them,
            // and the ones that this form leaves out are left out of it too
            for (var property : section.getValue()) {
                if (properties.contains(property)) {
                    fields.append(field(instance, property, errors.get(property)));
                }
            }
            if (fields.isEmpty()) {
                continue;
            }
            fields_.setValueEncoded("crud:sectionLabel", section.getKey());
            fields_.setValue("crud:sectionFields", fields.toString());
            result.append(fields_.getBlock("section"));
            fields_.removeValues(java.util.List.of("crud:sectionLabel", "crud:sectionFields"));
        }
        return result.toString();
    }

    String generateErrors(Object instance) {
        return generateErrors(instance, null);
    }

    // generates the summary of everything that is wrong with a submission;
    // a message that doesn't belong to a property is shown as well, so that
    // a database which refuses a submission still says so on a bean that
    // doesn't validate anything itself
    String generateErrors(Object instance, String message) {
        var errors = instance instanceof Validated validated ? validated.getValidationErrors() : null;
        if ((errors == null || errors.isEmpty()) && null == message) {
            return "";
        }

        fields_.blankValue("crud:errorItems");
        if (message != null) {
            fields_.setValueEncoded("crud:message", message);
            fields_.appendBlock("crud:errorItems", "errorItem");
        }
        if (errors != null) {
            var properties = adding_ ? entity_.getAddableProperties() : entity_.getEditableProperties();
            var reported = new HashSet<String>();
            for (var error : inFormOrder(errors)) {
                // a uniqueness of several properties together is one
                // problem, which every one of them reports
                var group = uniqueGroup(instance, error);
                if (group != null && !reported.add(String.join(",", group))) {
                    continue;
                }
                fields_.setValueEncoded("crud:message", message(instance, error));
                // an error about a field leads to it, the others can only be
                // read
                var property = entity_.propertyOfSubject(error.getSubject());
                if (properties.contains(property)) {
                    fields_.setValueEncoded("crud:errorProperty", property);
                    fields_.appendBlock("crud:errorItems", "errorItem:field");
                } else {
                    fields_.appendBlock("crud:errorItems", "errorItem");
                }
            }
        }
        var result = fields_.getBlock("errors");
        fields_.removeValues(java.util.List.of("crud:message", "crud:errorProperty"));
        return result;
    }

    // the summary follows the fields down the form, and what isn't about a
    // field comes after them
    private List<ValidationError> inFormOrder(Collection<ValidationError> errors) {
        var order = formOrder();
        var result = new ArrayList<>(errors);
        result.sort(Comparator.comparingInt(error -> {
            var index = order.indexOf(entity_.propertyOfSubject(error.getSubject()));
            return index < 0 ? Integer.MAX_VALUE : index;
        }));
        return result;
    }

    private List<String> formOrder() {
        var properties = adding_ ? entity_.getAddableProperties() : entity_.getEditableProperties();
        var sections = entity_.getOptions().getSections();
        var sectioned = new HashSet<String>();
        for (var section : sections.values()) {
            sectioned.addAll(section);
        }
        var result = new ArrayList<String>();
        for (var property : properties) {
            if (!sectioned.contains(property)) {
                result.add(property);
            }
        }
        for (var section : sections.values()) {
            for (var property : section) {
                if (properties.contains(property)) {
                    result.add(property);
                }
            }
        }
        return result;
    }

    // an error names its subject, which is the name of a property unless
    // the constraints gave it one of its own, so the subjects are translated
    // back before a field is looked up by them
    private Map<String, ValidationError> errorsBySubject(Object instance) {
        var result = new HashMap<String, ValidationError>();
        if (instance instanceof Validated validated) {
            for (var error : validated.getValidationErrors()) {
                result.putIfAbsent(entity_.propertyOfSubject(error.getSubject()), error);
            }
        }
        return result;
    }

    // a message says what the value has to be, which the constraints of
    // its property describe, rather than only that it's wrong
    private String message(Object instance, ValidationError error) {
        var property = entity_.propertyOfSubject(error.getSubject());
        var subject = label(property);
        var constraint = entity_.getConstraint(property);
        // a rule of the bean can report under a subject that no property
        // answers to, like one that compares two of them
        Class<?> type;
        try {
            type = propertyType(property);
        } catch (PropertyAccessException | IllegalArgumentException e) {
            type = null;
        }
        if (error instanceof CrudElement.FileRefused refused) {
            return refused.message();
        }
        return switch (error.getIdentifier()) {
            case ValidationError.IDENTIFIER_MANDATORY -> text("crud.error.required", subject);
            case ValidationError.IDENTIFIER_UNIQUENESS -> {
                var group = uniqueGroup(instance, error);
                if (null == group) {
                    yield text("crud.error.taken", subject);
                }
                var labels = new ArrayList<String>();
                for (var member : group) {
                    labels.add(label(member));
                }
                yield text("crud.error.takenTogether", String.join(text("crud.list.separator"), labels.subList(0, labels.size() - 1)), labels.get(labels.size() - 1));
            }
            case ValidationError.IDENTIFIER_WRONG_LENGTH -> {
                var uploadable = text("crud.error.uploadTooLarge", subject, CrudEntity.fileSize(uploadLimit(), texts_));
                if (error instanceof CrudElement.FileTooLarge) {
                    yield uploadable;
                }
                if (entity_.isStoredFile(property)) {
                    // the length of a file in a byte[] is its size, which its
                    // own limit keeps below what can be uploaded
                    var chosen = null == submitted_ ? null : CrudElement.chosenFile(submitted_, property);
                    if (null == chosen || !chosen.wasSizeExceeded()) {
                        Object stored;
                        try {
                            stored = BeanUtils.getPropertyValue(instance, property);
                        } catch (BeanUtilsException e) {
                            stored = null;
                        }
                        if (constraint != null && constraint.getMinLength() > 0 && stored instanceof byte[] content && content.length < constraint.getMinLength()) {
                            yield text("crud.error.fileTooSmall", subject, CrudEntity.fileSize(constraint.getMinLength(), texts_));
                        }
                        if (constraint != null && constraint.hasMaxLength()) {
                            yield text("crud.error.fileTooLarge", subject, CrudEntity.fileSize(constraint.getMaxLength(), texts_));
                        }
                    }
                    yield uploadable;
                }
                yield lengthMessage(subject, constraint, type);
            }
            case ValidationError.IDENTIFIER_WRONG_FORMAT -> text("crud.error.format", subject);
            case ValidationError.IDENTIFIER_INVALID -> invalidMessage(instance, property, subject, constraint, type, error);
            case ValidationError.IDENTIFIER_NOT_NUMERIC -> text("crud.error." + kindOf(type, constraint), subject);
            case ValidationError.IDENTIFIER_DIFFERENT -> constraint != null && constraint.isSameAs() ?
                text("crud.error.sameAs", subject, label(constraint.getSameAs())) :
                text("crud.error.notAccepted", subject);
            default -> text("crud.error.notAccepted", subject);
        };
    }

    // the properties that are only unique together and that are all
    // reported as taken, when this error is one of them
    private String[] uniqueGroup(Object instance, ValidationError error) {
        if (!ValidationError.IDENTIFIER_UNIQUENESS.equals(error.getIdentifier()) ||
            !(instance instanceof Constrained constrained) ||
            !(instance instanceof Validated validated)) {
            return null;
        }
        var bean = constrained.getConstrainedBean();
        if (null == bean || !bean.hasUniques()) {
            return null;
        }
        var property = entity_.propertyOfSubject(error.getSubject());
        for (var group : bean.getUniques()) {
            if (group.length < 2 || !Arrays.asList(group).contains(property)) {
                continue;
            }
            var all = true;
            for (var member : group) {
                var taken = false;
                for (var other : validated.getValidationErrors()) {
                    if (ValidationError.IDENTIFIER_UNIQUENESS.equals(other.getIdentifier()) &&
                        member.equals(entity_.propertyOfSubject(other.getSubject()))) {
                        taken = true;
                        break;
                    }
                }
                if (!taken) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return group;
            }
        }
        return null;
    }

    private static String kindOf(Class<?> type, ConstrainedProperty constraint) {
        // a format can keep only the date or only the time of a type that
        // holds both
        var kind = formatKind(constraint);
        if ((type != null && LocalDate.class == type) || "date".equals(kind)) {
            return "date";
        }
        if ((type != null && LocalTime.class == type) || "time".equals(kind)) {
            return "time";
        }
        if (isDateType(type)) {
            return "dateTime";
        }
        return "number";
    }

    private static String formatKind(ConstrainedProperty constraint) {
        if (null == constraint || !constraint.isFormatted() ||
            !(constraint.getFormat() instanceof SimpleDateFormat format)) {
            return null;
        }
        // the letters of a pattern, without the text that it quotes
        var letters = format.toPattern().replaceAll("'[^']*'", "");
        var time = letters.matches(".*[HhKkmsSa].*");
        var date = letters.matches(".*[yYuMLdDEFwWG].*");
        if (date && !time) {
            return "date";
        }
        if (time && !date) {
            return "time";
        }
        return null;
    }

    private String lengthMessage(String subject, ConstrainedProperty constraint, Class<?> type) {
        if (null == constraint) {
            return text("crud.error.length", subject);
        }
        var min = constraint.getMinLength();
        var max = constraint.getMaxLength();
        if (type != null && Number.class.isAssignableFrom(wrap(type))) {
            var scale = constraint.getScale();
            if (max >= 0 && scale > 0 && min <= 0) {
                return text("crud.error.digitsAroundPoint", subject, Math.max(0, max - scale), scale);
            }
            if (min > 0 && max >= 0) {
                return text("crud.error.digitsBetween", subject, min, max);
            }
            if (max >= 0) {
                return text("crud.error.digitsAtMost", subject, max);
            }
            return text("crud.error.digitsAtLeast", subject, min);
        }
        if (min > 0 && max >= 0) {
            return text("crud.error.lengthBetween", subject, min, max);
        }
        if (max >= 0) {
            return text("crud.error.lengthAtMost", subject, max);
        }
        return text("crud.error.lengthAtLeast", subject, min);
    }

    // the error doesn't say which rule refused the value, so the rules that
    // report it this way are tried again in the order that the validation
    // runs them, and the first one that refuses it is the one to explain
    private String invalidMessage(Object instance, String property, String subject, ConstrainedProperty constraint, Class<?> type, ValidationError error) {
        if (constraint != null && error.getErroneousValue() == null) {
            if (constraint.isNotEqual() && refuses(instance, new ValidationRuleNotEqual(property, constraint.getNotEqual()))) {
                return text("crud.error.notEqual", subject, written(constraint, constraint.getNotEqual()));
            }
            if (constraint.isEmail() && refuses(instance, new ValidationRuleEmail(property))) {
                return text("crud.error.email", subject);
            }
            if (constraint.isUrl() && refuses(instance, new ValidationRuleUrl(property))) {
                return text("crud.error.url", subject);
            }
            if (constraint.matchesRegexp() && refuses(instance, new ValidationRuleRegexp(property, constraint.getRegexp()))) {
                return text("crud.error.regexp", subject);
            }
            if (constraint.isLimitedDate() && refuses(instance, new ValidationRuleLimitedDate(property, constraint.getMinDate(), constraint.getMaxDate()))) {
                // a plain day is written the way its date control does
                var written = entity_.isPlainDay(property) ? new ConstrainedProperty(property).format(CrudEntity.readableDateFormat(java.time.LocalDate.EPOCH)) : constraint;
                return bounded(subject, written, constraint.getMinDate(), constraint.getMaxDate(), "crud.error.date");
            }
            if (constraint.isInList() && refuses(instance, new ValidationRuleInList(property, constraint.getInList()))) {
                return text("crud.error.oneOf", subject, choices(property, constraint, type));
            }
            if (constraint.isRange() && refuses(instance, new ValidationRuleRange(property, constraint.getRangeBegin(), constraint.getRangeEnd()))) {
                return bounded(subject, constraint, constraint.getRangeBegin(), constraint.getRangeEnd(), "crud.error.range");
            }
        }
        if (entity_.getOptions().choices().containsKey(property)) {
            return text("crud.error.choose", subject);
        }
        // the checkboxes only offer rows that exist
        if (entity_.isPicking(property)) {
            return text("crud.error.pickFromList", subject);
        }
        // the query manager checks that a reference leads to a row, which a
        // select of the rows can only miss when nothing was chosen
        if (constraint != null && constraint.hasManyToOne() && choices_.apply(property) != null) {
            return text("crud.error.choose", subject);
        }
        if (constraint != null && constraint.hasManyToOne()) {
            return text("crud.error.noSuchValue", subject);
        }
        // what couldn't be converted at all is explained by what its type
        // holds
        if (type != null && type.isEnum()) {
            return text("crud.error.oneOf", subject, choices(property, constraint, type));
        }
        if (isDateType(type)) {
            return text("crud.error." + kindOf(type, constraint), subject);
        }
        return text("crud.error.invalid", subject);
    }

    private static boolean refuses(Object instance, PropertyValidationRule rule) {
        rule.setBean(instance);
        return !rule.validate();
    }

    private String bounded(String subject, ConstrainedProperty constraint, Object begin, Object end, String key) {
        if (begin != null && end != null) {
            return text(key + "Between", subject, written(constraint, begin), written(constraint, end));
        }
        if (begin != null) {
            return text(key + "AtLeast", subject, written(constraint, begin));
        }
        return text(key + "AtMost", subject, written(constraint, end));
    }

    private static String written(ConstrainedProperty constraint, Object value) {
        return BeanUtils.formatPropertyValue(value, constraint);
    }

    private String choices(String property, ConstrainedProperty constraint, Class<?> type) {
        var options = constraint != null && constraint.isInList() ? constraint.getInList() : ClassUtils.getEnumClassValues(type);
        var result = new ArrayList<String>();
        for (var option : options) {
            if (option != null) {
                var label = optionLabel(property, type, option);
                result.add(label != null ? label : writtenOption(constraint, type, option));
            }
        }
        return String.join(text("crud.list.separator"), result);
    }

    private String field(Object instance, String property, ValidationError error) {
        // the instances are picked from the ones that their own entity in
        // the administration lists, so without it the field isn't offered
        // and a submission leaves what's held alone
        if (entity_.isPicking(property) && null == choices_.apply(property)) {
            return "";
        }
        var constraint = entity_.getConstraint(property);
        var type = propertyType(property);
        // some types are read back from their own literal instead of through
        // the format of a property, so those are shown and submitted that way
        // while everything else uses what the format writes
        var literal = !BeanUtils.parsesWithFormat(type);
        // a choice goes by the value itself, whatever its format makes of it
        var given = entity_.getOptions().choices().containsKey(property);
        var value = value(instance, property, !literal && !given);

        fields_.setValueEncoded("crud:property", property);
        fields_.setValueEncoded("crud:label", label(property));

        if (constraint != null && constraint.isNotNull() && !entity_.isPicking(property)) {
            fields_.setBlock("crud:required", "required");
        } else {
            fields_.blankValue("crud:required");
        }

        // the help text explains what a property is for, underneath the
        // field that enters it, since the constraints only say what a value
        // has to be
        var help = entity_.getOptions().help(property);
        if (help != null) {
            fields_.setValueEncoded("crud:helpText", help);
            fields_.setBlock("crud:help", "help");
        } else {
            fields_.blankValue("crud:help");
        }

        if (error != null) {
            fields_.setBlock("crud:invalid", "invalid");
            fields_.setValueEncoded("crud:message", message(instance, error));
            fields_.setBlock("crud:error", "error");
        } else {
            fields_.blankValue("crud:invalid");
            fields_.blankValue("crud:error");
        }

        if (conflicts_.containsKey(property)) {
            fields_.setValueEncoded("crud:conflictText", conflicts_.get(property));
            fields_.setBlock("crud:conflict", "conflict");
        } else {
            fields_.blankValue("crud:conflict");
        }

        // the control is told what is written underneath it, which a screen
        // reader otherwise passes by
        var described = new java.util.ArrayList<String>();
        if (help != null) {
            described.add("crud-" + property + "-help");
        }
        if (error != null) {
            described.add("crud-" + property + "-error");
        }
        if (conflicts_.containsKey(property)) {
            described.add("crud-" + property + "-conflict");
        }
        var aria = new StringBuilder();
        var stored_file = entity_.isFile(property) ? files_.apply(property) : null;
        if (stored_file != null) {
            described.add("crud-" + property + "-current");
        }
        // a browser never fills a file field in again when the form comes
        // back, so a file that was chosen has to be chosen once more, while
        // the error of a refused file already says what to do
        var choose_again = entity_.isFile(property) && null == error && submitted_ != null && CrudElement.chosenFile(submitted_, property) != null;
        if (choose_again) {
            described.add("crud-" + property + "-again");
        }
        if (!described.isEmpty()) {
            fields_.setValueEncoded("crud:describedIds", String.join(" ", described));
            aria.append(fields_.getBlock("describedBy"));
        }
        // a group of checkboxes is described as a whole, while being
        // invalid is said of a control
        if (error != null && !entity_.isPicking(property)) {
            aria.append(fields_.getBlock("ariaInvalid"));
        }
        fields_.setValue("crud:aria", aria.toString());

        if (entity_.isPicking(property)) {
            fields_.setValue("crud:control", picks(instance, property, choices_.apply(property)));
            var result = fields_.getBlock("field:picks");
            fields_.removeValues(java.util.List.of("crud:property", "crud:label", "crud:control",
                "crud:required", "crud:invalid", "crud:error", "crud:message", "crud:help", "crud:helpText",
                "crud:conflict", "crud:conflictText", "crud:describedIds", "crud:aria"));
            return result;
        }

        fields_.blankValue("crud:fieldKind");

        var choices = choices_.apply(property);
        if (entity_.isFile(property)) {
            fields_.setValue("crud:control", file(property, constraint, stored_file, choose_again));
        } else if (choices != null) {
            fields_.setValue("crud:control", referenceSelect(constraint, type, value, choices, given));
        } else if (constraint != null && constraint.isInList()) {
            fields_.setValue("crud:control", select(property, constraint, type, value, constraint.getInList()));
        } else if (type != null && type.isEnum()) {
            // an enum property can only hold its own constants, so they're
            // offered instead of being typed out
            fields_.setValue("crud:control", select(property, constraint, type, value, ClassUtils.getEnumClassValues(type)));
        } else if (boolean.class == type || (Boolean.class == type && constraint != null && constraint.isNotNull())) {
            fields_.setValue("crud:control", checkbox(value));
            fields_.setBlock("crud:fieldKind", "fieldKind:check");
        } else if (Boolean.class == type) {
            // a boxed boolean that may be null has three states to tell
            // apart, and an unticked checkbox doesn't say which of the two
            // remaining ones is meant
            fields_.setValue("crud:control", choice(constraint, type, value));
        } else if (isLongText(constraint, type, value)) {
            fields_.setValue("crud:control", textarea(constraint, value));
        } else {
            fields_.setValue("crud:control", input(constraint, type, value));
        }

        var result = fields_.getBlock("field");
        fields_.removeValues(java.util.List.of("crud:property", "crud:label", "crud:control",
            "crud:required", "crud:invalid", "crud:error", "crud:message", "crud:help", "crud:helpText",
            "crud:conflict", "crud:conflictText", "crud:describedIds", "crud:aria", "crud:fieldKind"));
        return result;
    }

    private String attributes(ConstrainedProperty constraint, Class<?> type) {
        var result = new StringBuilder();
        // a field of one character can only submit one, whatever the
        // constraints say about how long its text is allowed to be, and text
        // that holds more is refused instead of being shortened
        Integer maxlength = null;
        if (char.class == type || Character.class == type) {
            maxlength = 1;
        } else if (constraint != null && constraint.hasMaxLength() &&
                   !(type != null && Number.class.isAssignableFrom(wrap(type)))) {
            // the length of a number is its digits, which the sign and the
            // decimal point aren't
            maxlength = constraint.getMaxLength();
        }
        if (maxlength != null) {
            fields_.setValue("crud:maxlength", maxlength);
            result.append(fields_.getBlock("attribute:maxlength"));
        }
        if (constraint != null && constraint.isNotNull()) {
            result.append(fields_.getBlock("attribute:required"));
        }
        return result.toString();
    }

    private String select(String property, ConstrainedProperty constraint, Class<?> type, String value, String[] options) {
        fields_.blankValue("crud:options");
        var mandatory = constraint != null && constraint.isNotNull();
        var empty = false;
        if (!mandatory) {
            fields_.appendBlock("crud:options", "option:empty");
            empty = true;
        }
        for (var option : options) {
            // a null in the list stands for no choice at all, and a
            // property that has to hold something isn't offered that choice
            // since it can't keep it
            if (null == option) {
                if (!empty && !mandatory) {
                    fields_.appendBlock("crud:options", "option:empty");
                    empty = true;
                }
                continue;
            }
            // the label is what the format writes and the value is what
            // comes back, which is the same thing except for the types that
            // are read from their own literal
            var written = writtenOption(constraint, type, option);
            var submitted = BeanUtils.parsesWithFormat(type) ? written : option;
            var label = optionLabel(property, type, option);
            fields_.setValueEncoded("crud:optionValue", submitted);
            fields_.setValueEncoded("crud:optionLabel", label != null ? label : written);
            fields_.appendBlock("crud:options", submitted.equals(value) ? "option:selected" : "option");
        }
        return fields_.getBlock("select");
    }

    // a checkbox for every instance that can be picked, by its name, while
    // what is submitted is its identifier
    @SuppressWarnings({"unchecked", "rawtypes"})
    private String picks(Object instance, String property, List<CrudElement.Choice> choices) {
        if (choices.isEmpty()) {
            return fields_.getBlock("picks:none");
        }
        var held = new java.util.HashSet<String>();
        for (var identifier : ((CrudEntity) entity_).pickedIdentifiers(instance, property)) {
            held.add(String.valueOf(identifier));
        }
        var result = new StringBuilder();
        for (var choice : choices) {
            fields_.setValueEncoded("crud:optionValue", choice.value());
            fields_.setValueEncoded("crud:optionLabel", choice.label());
            if (held.contains(choice.value())) {
                fields_.setBlock("crud:checked", "checked");
            } else {
                fields_.blankValue("crud:checked");
            }
            if (choice.locked()) {
                fields_.setBlock("crud:locked", "locked");
            } else {
                fields_.blankValue("crud:locked");
            }
            result.append(fields_.getBlock("pick"));
        }
        fields_.removeValues(java.util.List.of("crud:optionValue", "crud:optionLabel", "crud:checked", "crud:locked"));
        return result.toString();
    }

    // picks the instance that a property refers to by its name, while what
    // is submitted is its identifier
    private String referenceSelect(ConstrainedProperty constraint, Class<?> type, String value, List<CrudElement.Choice> choices, boolean given) {
        fields_.blankValue("crud:options");
        var offered = choices.stream().anyMatch(choice -> choice.value().equals(value));
        // zero is what a primitive holds before an instance is chosen, while
        // it can be a value like any other among choices that the options
        // give, where an addition has no stored value to keep
        var unchosen = null == value || value.isEmpty() ||
                       (given && !(constraint != null && constraint.hasManyToOne()) ? adding_ && !offered : String.class != type && "0".equals(value));
        // a number that can't be null always refers to an instance, so
        // nothing is only offered to one that can hold it, and the other one
        // is asked to choose instead of having the first instance chosen
        // for it
        if (!(constraint != null && constraint.isNotNull()) && (null == type || !type.isPrimitive())) {
            fields_.appendBlock("crud:options", "option:empty");
        } else if (!offered && unchosen) {
            fields_.appendBlock("crud:options", "option:choose");
        }
        for (var choice : choices) {
            fields_.setValueEncoded("crud:optionValue", choice.value());
            fields_.setValueEncoded("crud:optionLabel", choice.label());
            fields_.appendBlock("crud:options", choice.value().equals(value) ? "option:selected" : "option");
        }
        // a reference to a row that's gone, which a database without the
        // foreign key allows, is kept as it is instead of being cleared by
        // a save that changes something else
        if (!offered && !unchosen) {
            fields_.setValueEncoded("crud:optionValue", value);
            fields_.setValueEncoded("crud:optionLabel", value);
            fields_.appendBlock("crud:options", "option:selected");
        }
        return fields_.getBlock("select");
    }

    // an enum offers the text of its constants, while its labels go by
    // their names
    @SuppressWarnings({"unchecked", "rawtypes"})
    private String optionLabel(String property, Class<?> type, String option) {
        Object value = option;
        if (type != null && type.isEnum()) {
            for (var constant : type.getEnumConstants()) {
                if (constant.toString().equals(option)) {
                    value = constant;
                    break;
                }
            }
        }
        return ((CrudEntity) entity_).valueLabel(property, value);
    }

    // generates the control of a boolean that can also hold nothing
    private String choice(ConstrainedProperty constraint, Class<?> type, String value) {
        fields_.blankValue("crud:options");
        fields_.appendBlock("crud:options", "option:empty");
        for (var option : new String[]{"true", "false"}) {
            // a boolean submits its own literal, while the format of a
            // property decides how it reads
            var label = writtenOption(constraint, type, option);
            if (label.equals(option)) {
                label = text("true".equals(option) ? "crud.yes" : "crud.no");
            }
            fields_.setValueEncoded("crud:optionValue", option);
            fields_.setValueEncoded("crud:optionLabel", label);
            fields_.appendBlock("crud:options", option.equals(value) ? "option:selected" : "option");
        }
        return fields_.getBlock("select");
    }

    // writes one of the values that a property is constrained to the way
    // its format writes it, since that's what the option displays; the types
    // that are read from their own literal submit something else, because a
    // format that writes them produces text that can't be read back as the
    // value it was written from
    private String writtenOption(ConstrainedProperty constraint, Class<?> type, String option) {
        if (null == constraint || !constraint.isFormatted()) {
            return option;
        }
        try {
            // the option is read the way a submission reads that same text,
            // so that the property and its option agree for a type that only
            // its own format reads
            return BeanUtils.formatPropertyValue(BeanUtils.parseInputValue(option, type, constraint), constraint);
        } catch (ConversionException e) {
            // a value that the property can't hold is left as it was listed
            return option;
        }
    }

    private String checkbox(String value) {
        var checked = "true".equalsIgnoreCase(value) || "1".equals(value);
        if (checked) {
            fields_.setBlock("crud:checked", "checked");
        } else {
            fields_.blankValue("crud:checked");
        }
        return fields_.getBlock("checkbox");
    }

    private String textarea(ConstrainedProperty constraint, String value) {
        fields_.setValue("crud:attributes", attributes(constraint, null));
        fields_.setValueEncoded("crud:value", value);
        return fields_.getBlock("textarea");
    }

    // a file that's stored doesn't have to be chosen again, which only an
    // addition needs
    private String file(String property, ConstrainedProperty constraint, StoredFile stored, boolean chooseAgain) {
        var attributes = adding_ && constraint != null && constraint.isNotNull() ? fields_.getBlock("attribute:required") : "";
        var types = entity_.getOptions().fileTypes().get(property);
        if (types != null) {
            fields_.setValueEncoded("crud:accept", types);
            attributes += fields_.getBlock("attribute:accept");
            fields_.removeValue("crud:accept");
        }
        fields_.setValue("crud:attributes", attributes);
        if (null == stored) {
            fields_.blankValue("crud:fileCurrent");
            fields_.blankValue("crud:fileRemove");
        } else {
            if (stored.markup()) {
                fields_.setValue("crud:fileText", stored.content());
            } else {
                fields_.setValueEncoded("crud:fileText", stored.content());
            }
            fields_.setValueEncoded("crud:downloadUrl", stored.downloadUrl());
            fields_.setValueEncoded("crud:downloadLabel", text("crud.file.downloadLabel", label(property)));
            fields_.setBlock("crud:fileDownload", "file:download");
            fields_.setBlock("crud:fileCurrent", "file:current");
            if (stored.removable()) {
                var removed = null == submitted_ ? null : submitted_.parameterValues(CrudElement.REMOVE_PARAMETER);
                if (removed != null && java.util.Arrays.asList(removed).contains(property)) {
                    fields_.setBlock("crud:checked", "checked");
                } else {
                    fields_.blankValue("crud:checked");
                }
                fields_.setValueEncoded("crud:removeLabel", text("crud.file.removeLabel", label(property)));
                fields_.setBlock("crud:fileRemove", "file:remove");
            } else {
                fields_.blankValue("crud:fileRemove");
            }
        }
        if (chooseAgain) {
            fields_.setBlock("crud:fileAgain", "file:again");
        } else {
            fields_.blankValue("crud:fileAgain");
        }
        var result = fields_.getBlock("file");
        fields_.removeValues(java.util.List.of("crud:fileAgain", "crud:fileText", "crud:downloadUrl", "crud:fileDownload", "crud:fileCurrent", "crud:fileRemove", "crud:attributes", "crud:checked"));
        return result;
    }

    private String input(ConstrainedProperty constraint, Class<?> type, String value) {
        var attributes = attributes(constraint, type);
        var input_type = inputType(constraint, type);
        if ("number".equals(input_type)) {
            attributes += numberAttributes(constraint, type);
        }
        fields_.setValue("crud:attributes", attributes);
        fields_.setValueEncoded("crud:value", value);
        fields_.setValue("crud:type", input_type);
        return fields_.getBlock("input");
    }

    // the browser is told the range and the steps of a number, so that it
    // refuses what the validation would refuse
    private String numberAttributes(ConstrainedProperty constraint, Class<?> type) {
        var result = new StringBuilder();
        if (constraint != null && constraint.isRange()) {
            if (constraint.getRangeBegin() instanceof Number begin) {
                fields_.setValue("crud:min", plain(begin));
                result.append(fields_.getBlock("attribute:min"));
            }
            if (constraint.getRangeEnd() instanceof Number end) {
                fields_.setValue("crud:max", plain(end));
                result.append(fields_.getBlock("attribute:max"));
            }
        }
        // a number input only accepts whole numbers unless it's told which
        // steps it takes
        if (isFractional(type)) {
            var scale = constraint == null ? -1 : constraint.getScale();
            fields_.setValue("crud:step", scale >= 0 ? BigDecimal.ONE.movePointLeft(scale).toPlainString() : "any");
            result.append(fields_.getBlock("attribute:step"));
        }
        return result.toString();
    }

    private static String plain(Number number) {
        try {
            return new BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return number.toString();
        }
    }

    private String inputType(ConstrainedProperty constraint, Class<?> type) {
        if (constraint != null && constraint.isEmail()) {
            return "email";
        }
        if (constraint != null && constraint.isUrl()) {
            return "url";
        }
        var date_type = nativeDateType(constraint, type);
        if (date_type != null) {
            return date_type;
        }
        // a formatted number is shown the way its format writes it, which a
        // number field refuses to hold, since the groupings and the symbols
        // of it aren't a number to a browser
        if (constraint != null && constraint.isFormatted()) {
            return "text";
        }
        if (Number.class.isAssignableFrom(wrap(type)) && !CharSequence.class.isAssignableFrom(type)) {
            return "number";
        }
        return "text";
    }

    // a native date control shows and submits its own format, whatever the
    // page put into it, so one is only offered when the property's format is
    // exactly the format of the control; the default date format differs
    // from every one of them by its separator, so a property without a
    // format of its own keeps its text field, apart from a day, which the
    // control holds completely
    private static String nativeDateType(ConstrainedProperty constraint, Class<?> type) {
        if (CrudEntity.isPlainDay(constraint, type)) {
            return "date";
        }
        if (null == constraint || !constraint.isFormatted() || !isDateType(type)) {
            return null;
        }
        if (!(constraint.getFormat() instanceof SimpleDateFormat format)) {
            return null;
        }
        return switch (format.toPattern()) {
            case "yyyy-MM-dd" -> "date";
            case "HH:mm" -> "time";
            case "yyyy-MM-dd'T'HH:mm" -> "datetime-local";
            default -> null;
        };
    }

    private static boolean isDateType(Class<?> type) {
        return type != null &&
               (Date.class.isAssignableFrom(type) ||
                LocalDate.class == type || LocalTime.class == type ||
                LocalDateTime.class == type || Instant.class == type);
    }

    // checks whether a property still carries what a new instance gives it,
    // since a primitive has that value instead of being null
    private boolean isUnset(Object instance, String property, Object value) {
        if (null == value) {
            return true;
        }
        if (!propertyType(property).isPrimitive()) {
            return false;
        }
        try {
            var pristine = entity_.getBeanClass().getDeclaredConstructor().newInstance();
            return value.equals(BeanUtils.getPropertyValue(pristine, property));
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isFractional(Class<?> type) {
        return float.class == type || Float.class == type ||
               double.class == type || Double.class == type ||
               java.math.BigDecimal.class.isAssignableFrom(type);
    }

    private static boolean isLongText(ConstrainedProperty constraint, Class<?> type, String value) {
        if (!CharSequence.class.isAssignableFrom(type)) {
            return false;
        }
        if (constraint != null && (constraint.isEmail() || constraint.isUrl())) {
            return false;
        }
        // a browser drops the line breaks of a single line field, so a value
        // that has them would lose them when the form is saved
        return null == constraint || !constraint.hasMaxLength() || constraint.getMaxLength() > 255 ||
               value.indexOf('\n') != -1 || value.indexOf('\r') != -1;
    }

    private static Class<?> wrap(Class<?> type) {
        if (int.class == type) return Integer.class;
        if (long.class == type) return Long.class;
        if (short.class == type) return Short.class;
        if (byte.class == type) return Byte.class;
        if (double.class == type) return Double.class;
        if (float.class == type) return Float.class;
        return type;
    }

    private Class<?> propertyType(String property) {
        try {
            var type = BeanUtils.getPropertyType(entity_.getBeanClass(), property);
            return type == null ? String.class : type;
        } catch (BeanUtilsException e) {
            throw new PropertyAccessException(entity_.getBeanClass(), property, e);
        }
    }


    // retrieves what a field shows for a property: a value is shown the way
    // its format writes it, except where the field has to submit exactly
    // what it was given, since a format that groups or decorates a value
    // writes something that isn't the value anymore
    private String value(Object instance, String property, boolean formatted) {
        if (entity_.isPicking(property)) {
            return "";
        }
        var constraint = entity_.getConstraint(property);
        // a value that couldn't be converted never reached the instance, so
        // the form shows what was typed instead of what it still holds
        if (submitted_ != null) {
            var value = submitted_.parameter(property);
            if (value != null) {
                return value;
            }
        }
        try {
            var value = BeanUtils.getPropertyValue(instance, property);
            // a stored value was stored that way on purpose, only a new
            // instance falls back to the default of its constraints
            // only a form that hasn't been submitted yet falls back to it,
            // since an unchecked checkbox sends nothing and would otherwise
            // get the default back after every other field's mistake
            if (adding_ && submitted_ == null &&
                constraint != null && constraint.hasDefaultValue() && isUnset(instance, property, value)) {
                value = constraint.getDefaultValue();
            }
            if (value == null) {
                return "";
            }
            if (entity_.isInstanceReference(property)) {
                return String.valueOf(CrudEntity.identifierOf(value));
            }
            if (value instanceof LocalDate day && CrudEntity.isPlainDay(constraint, LocalDate.class)) {
                return day.toString();
            }
            return BeanUtils.formatPropertyValue(value, formatted ? constraint : null);
        } catch (BeanUtilsException e) {
            // a value that can't be retrieved has to be reported instead of
            // being shown as empty, since an empty edit field would replace
            // what is actually stored
            throw new PropertyAccessException(entity_.getBeanClass(), property, e);
        }
    }

    String label(String property) {
        return entity_.getPropertyLabel(property);
    }
}
