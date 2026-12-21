/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;
import rife.template.Template;
import rife.template.TemplateFactoryFilters;
import rife.tools.Localization;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

// the texts of an administration in the language of one request, looked up
// in the bundles of the application first and then in the English ones;
// every text is formatted, so an apostrophe is always written twice
final class CrudTexts {
    static final String BUNDLE = "rife.crud.CrudTexts";
    private static final String ATTRIBUTE = "rife.crud.texts";
    private static final Object[] NO_VALUES = new Object[0];
    private static final java.util.Set<String> RIGHT_TO_LEFT = java.util.Set.of(
        "ar", "arc", "ckb", "dv", "fa", "he", "iw", "ks", "lrc", "mzn", "nqo", "ps", "sd", "syr", "ug", "ur", "yi", "ji");

    private final List<ResourceBundle> bundles_ = new ArrayList<>();
    private final ResourceBundle english_;

    CrudTexts(Locale locale, List<String> basenames) {
        for (var basename : basenames) {
            var bundle = Localization.getResourceBundle(basename, locale);
            if (bundle != null) {
                bundles_.add(bundle);
            }
        }
        english_ = Localization.getResourceBundle(BUNDLE, Locale.ROOT);
    }

    // the English texts alone
    static CrudTexts english() {
        return new CrudTexts(Locale.ENGLISH, List.of());
    }

    static CrudTexts of(Context c, CrudAdmin admin) {
        if (null == c) {
            return new CrudTexts(admin.localeOf(null), admin.textBundles());
        }
        if (c.attribute(ATTRIBUTE) instanceof CrudTexts texts) {
            return texts;
        }
        var texts = new CrudTexts(admin.localeOf(c), admin.textBundles());
        c.setAttribute(ATTRIBUTE, texts);
        return texts;
    }

    String get(String key, Object... values) {
        var parameters = values.length == 0 ? NO_VALUES : values;
        if (Localization.getTextLocale(bundles_, key) != null) {
            return Localization.getString(bundles_, key, parameters);
        }
        try {
            return new MessageFormat(english_.getString(key), Locale.ENGLISH).format(parameters);
        } catch (MissingResourceException e) {
            return key;
        }
    }

    // the language that a text is written in, which decides how a label is
    // put in lowercase or a number is written inside it
    Locale localeOf(String key) {
        var locale = Localization.getTextLocale(bundles_, key);
        return null == locale ? Locale.ENGLISH : locale;
    }

    // the language of the page, which the texts of the application decide
    Locale language() {
        if (bundles_.isEmpty()) {
            return Locale.ENGLISH;
        }
        var locale = bundles_.get(0).getLocale();
        return null == locale || locale.getLanguage().isEmpty() ? Localization.getLocale() : locale;
    }

    // fills the l10n: values of a template, encoded like every other value
    Template apply(Template template) {
        var language = language();
        if (template.hasValueId("crud:lang")) {
            template.setValueEncoded("crud:lang", language.toLanguageTag());
        }
        if (template.hasValueId("crud:dir")) {
            template.setValueEncoded("crud:dir", RIGHT_TO_LEFT.contains(language.getLanguage()) ? "rtl" : "ltr");
        }
        template.setLanguage(language.getLanguage());
        var tags = template.getFilteredValues(TemplateFactoryFilters.TAG_L10N);
        if (tags != null) {
            for (var tag : tags) {
                template.setValueEncoded(tag[0], get(tag[1]));
            }
        }
        return template;
    }
}
