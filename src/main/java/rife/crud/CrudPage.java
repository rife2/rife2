/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.config.RifeConfig;
import rife.engine.Context;
import rife.template.Template;
import rife.tools.StringUtils;

/**
 * A page of your own that an administration shows, as it is given to the
 * {@link CrudPageHandler} that decides what it shows.
 * <p>What the handler provides is shown inside the administration, below a
 * heading with the title of the page:
 * <pre>.rowPage("history", "History", (c, page) -&gt; page
 *    .title("History of " + page.instance().getTitle())
 *    .content(historyTemplate(c, page.instance())))</pre>
 * <p>A form on the page is submitted to {@link #url()}, with
 * {@link #formInputs()} inside it so that the CSRF protection in front of
 * the administration accepts it, and the handler reads what was submitted
 * from the context. Afterwards it can send the browser back with
 * {@link #redirectToBrowse()} or {@link #redirectToOverview()}, after
 * {@link #flash(String)} or {@link #warn(String)} for the message that the
 * next page shows.
 *
 * @param <T> the type of the bean whose page this is, or {@link Void} for a
 *            page of the administration itself
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudPageHandler
 * @since 1.11.0
 */
public final class CrudPage<T> {
    private final Context context_;
    private final CrudCustomPage<T> element_;
    private final T instance_;
    private String title_;
    private String content_ = "";
    private Template contentTemplate_ = null;

    CrudPage(Context context, CrudCustomPage<T> element, T instance, String title) {
        context_ = context;
        element_ = element;
        instance_ = instance;
        title_ = title;
    }

    /**
     * Retrieves the instance that a page of a row is about.
     *
     * @return the instance as it's stored; or
     * <p>{@code null} for a page that isn't about a single instance
     * @since 1.11.0
     */
    public T instance() {
        return instance_;
    }

    /**
     * Sets the heading of the page, and the title in the browser. This is
     * the label of the page by default.
     *
     * @param title the title of the page
     * @return this page
     * @since 1.11.0
     */
    public CrudPage<T> title(String title) {
        if (null == title) throw new IllegalArgumentException("title can't be null.");
        if (title.isBlank()) throw new IllegalArgumentException("title can't be blank.");

        title_ = title;
        return this;
    }

    /**
     * Sets the content of the page, below its heading.
     * <p>The content is written into the page as it stands, so it's yours
     * to encode what it shows, with {@link StringUtils#encodeHtml(String)}
     * for instance.
     *
     * @param html the markup of the content
     * @return this page
     * @since 1.11.0
     */
    public CrudPage<T> content(String html) {
        if (null == html) throw new IllegalArgumentException("html can't be null.");

        content_ = html;
        contentTemplate_ = null;
        return this;
    }

    /**
     * Sets the content of the page, below its heading, to the content of a
     * template.
     * <p>The template is processed like printing it would, which fills in
     * the values that the engine provides, like {@code route:} tags, once
     * the handler is done. Set the values that the page shows with
     * {@link Template#setValueEncoded(String, Object) setValueEncoded}, so
     * that they're encoded:
     * <pre>.rowPage("history", "History", (c, page) -&gt; {
     *     var t = c.template("admin.history");
     *     for (var event : events(page.instance())) {
     *         t.setValueEncoded("what", event.getWhat());
     *         t.appendBlock("events", "event");
     *     }
     *     page.content(t);
     * })</pre>
     *
     * @param template the template whose content is the content of the page
     * @return this page
     * @since 1.11.0
     */
    public CrudPage<T> content(Template template) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");

        content_ = "";
        contentTemplate_ = template;
        return this;
    }

    /**
     * Stores a message that the next page that is rendered shows, to say
     * that something succeeded. That's this page itself, unless the handler
     * redirects.
     *
     * @param message the message to show
     * @since 1.11.0
     */
    public void flash(String message) {
        if (null == message) throw new IllegalArgumentException("message can't be null.");

        element_.flash(context_, message);
    }

    /**
     * Stores a message that the next page that is rendered shows, to say
     * that something didn't happen. That's this page itself, unless the
     * handler redirects.
     *
     * @param message the message to show
     * @since 1.11.0
     */
    public void warn(String message) {
        if (null == message) throw new IllegalArgumentException("message can't be null.");

        element_.warn(context_, message);
    }

    /**
     * Retrieves the URL of this page, which is where a form on it is
     * submitted to. It carries the search, the filters, the sort and the
     * position of the list that the page was opened from as parameters, so it can already
     * hold a query string.
     *
     * @return the URL of this page
     * @since 1.11.0
     */
    public String url() {
        return element_.url(context_);
    }

    /**
     * Provides the hidden input that carries the CSRF token, for a form
     * that this page shows.
     *
     * @return the markup of the input; or
     * <p>an empty string when the request carries no token
     * @since 1.11.0
     */
    public String formInputs() {
        if (!context_.hasCsrfToken()) {
            return "";
        }
        return "<input type=\"hidden\" name=\"" + StringUtils.encodeHtml(RifeConfig.engine().getCsrfParameterName()) +
               "\" value=\"" + StringUtils.encodeHtml(context_.csrfToken()) + "\">";
    }

    /**
     * Sends the browser to the list of the entity that this page belongs
     * to, which interrupts the handler.
     *
     * @throws IllegalStateException for a page of the administration itself,
     *                               which has no list
     * @since 1.11.0
     */
    public void redirectToBrowse() {
        element_.redirectToList(context_);
    }

    /**
     * Sends the browser to the overview of the administration, which
     * interrupts the handler.
     *
     * @since 1.11.0
     */
    public void redirectToOverview() {
        context_.redirect(context_.urlFor(element_.admin_.getDashboardRoute()));
    }

    String title() {
        return title_;
    }

    String content() {
        if (contentTemplate_ != null) {
            return context_.processTemplate(contentTemplate_).getContent();
        }
        return content_;
    }
}
