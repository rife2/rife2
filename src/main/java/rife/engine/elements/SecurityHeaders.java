/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine.elements;

import rife.engine.Context;
import rife.engine.Element;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Adds headers to the responses that make browsers more careful with the
 * pages of your site.
 * <p>You add this element before any other, so that a response that another
 * element refuses has the headers too:
 * <pre>public class MySite extends Site {
 *     public void setup() {
 *         before(new SecurityHeaders(), new CsrfProtected());
 *         get("/", c -&gt; { ... });
 *     }
 * }</pre>
 * <p>By default, these are the headers:
 * <ul>
 * <li>{@code X-Content-Type-Options: nosniff}, so that a browser doesn't
 * guess the type of a file</li>
 * <li>{@code Content-Security-Policy: frame-ancestors 'self'}, so that no
 * other site can show your pages in a frame</li>
 * </ul>
 * <p>A site that has nothing to do with other sites, like one that you only
 * run on your own computer, can use {@link #isolated}.
 * <p>A route can still set one of these headers itself, which replaces the
 * one from this element. For a {@code Content-Security-Policy},
 * {@link Context#addHeader(String, String) addHeader} keeps both, and a
 * browser applies all the policies that it gets.
 * <p>A group can have its own instance, which replaces the headers that it
 * has and keeps the others of the site. It starts with the default headers
 * too, so call {@link #isolated} again when the site does.
 * <p>Like any other element, this only runs for the routes of your site, and
 * not for its static files.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see AllowedHosts
 * @see SameOrigin
 * @see CsrfProtected
 * @since 1.11.0
 */
public class SecurityHeaders implements Element {
    private volatile Map<String, String> headers_ = Map.of();

    /**
     * Creates a new instance with the default headers.
     *
     * @since 1.11.0
     */
    public SecurityHeaders() {
        set("X-Content-Type-Options", "nosniff");
        set("Content-Security-Policy", "frame-ancestors 'self'");
    }

    /**
     * Keeps your site apart from every other site.
     * <p>No site can show its pages in a frame, not even your own, or use the
     * images and scripts that your routes answer. A window that another site
     * opens isn't connected to that site, and other sites aren't told which
     * page a link was on:
     * <ul>
     * <li>{@code Content-Security-Policy: frame-ancestors 'none'}</li>
     * <li>{@code Cross-Origin-Resource-Policy: same-origin}</li>
     * <li>{@code Cross-Origin-Opener-Policy: same-origin}</li>
     * <li>{@code Referrer-Policy: same-origin}</li>
     * </ul>
     * <p>A {@code referrer} meta tag in a page overrides the policy of the
     * header.
     * <p>This doesn't suit a site whose images are used elsewhere, or that
     * lets its users log in through a window of another site.
     *
     * @return this element
     * @since 1.11.0
     */
    public SecurityHeaders isolated() {
        // no-referrer would make browsers send the origin 'null' with the
        // forms of the site itself
        return set("Content-Security-Policy", "frame-ancestors 'none'")
            .set("Cross-Origin-Resource-Policy", "same-origin")
            .set("Cross-Origin-Opener-Policy", "same-origin")
            .set("Referrer-Policy", "same-origin");
    }

    /**
     * Sets a header, which replaces the one with the same name.
     *
     * @param name  the name of the header
     * @param value the value of the header; or {@code null} to leave the
     *              header out
     * @return this element
     * @since 1.11.0
     */
    public SecurityHeaders set(String name, String value) {
        if (null == name) throw new IllegalArgumentException("name can't be null");
        if (name.isBlank()) throw new IllegalArgumentException("name can't be empty");

        var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        headers.putAll(headers_);
        // the name is written the way it was provided last
        headers.remove(name);
        if (value != null) {
            headers.put(name, value);
        }
        headers_ = Collections.unmodifiableMap(headers);
        return this;
    }

    public void process(Context c) {
        headers_.forEach(c::setHeader);
    }
}
