/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine.elements;

import rife.engine.Context;
import rife.engine.Element;
import rife.engine.RequestMethod;
import rife.engine.Route;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Refuses the requests that the pages of other sites make.
 * <p>Any page in a browser can send requests to your site, even when it's
 * only reachable from the computer that the browser runs on. The page can't
 * read the answers, but your routes do run. This element refuses those
 * requests, also when they only read something, which
 * {@link CsrfProtected} doesn't:
 * <pre>public class MySite extends Site {
 *     public void setup() {
 *         before(new SameOrigin(), new CsrfProtected());
 *         get("/", c -&gt; { ... });
 *     }
 * }</pre>
 * <p>A page of another port or another subdomain is one of another site too.
 * Other sites can still link to yours, unless you change that with
 * {@link #links(Route...)} or {@link #links(boolean)}.
 * <p>It relies on what the browser says about a request, in the
 * {@code Sec-Fetch-Site} and {@code Origin} headers. A request without them
 * is allowed, since that's what other programs send. Browsers also leave
 * them out of some requests: without HTTPS, only the computer itself gets
 * {@code Sec-Fetch-Site}, through {@code localhost} for instance, and the web view of an app doesn't send it either.
 * A {@code GET} of another site can't be recognized there. This is why you
 * should use this element together with {@link CsrfProtected}, and not
 * instead of it.
 * <p>When there's only an {@code Origin}, its host and port have to be the
 * ones of the request. The scheme isn't compared, since a proxy that handles
 * HTTPS usually doesn't pass it on.
 * <p>A page with the header {@code Referrer-Policy: no-referrer}, or with a
 * {@code referrer} meta tag that says the same, sends its own forms with the
 * origin {@code null}, which is refused in those places.
 * {@code same-origin} doesn't have that problem.
 * <p>A group can only be stricter than the site around it, since the elements
 * of both run. A route that another site has to post to, for instance when
 * somebody returns from a payment, has to be outside the site or the group
 * that uses this element.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see AllowedHosts
 * @see SecurityHeaders
 * @see CsrfProtected
 * @since 1.11.0
 */
public class SameOrigin implements Element {
    private static final Pattern ORIGIN = Pattern.compile("[a-z][a-z0-9+.-]*://[^/\\s]+");

    private volatile Set<String> origins_ = Set.of();
    private volatile boolean links_ = true;
    // null when the links aren't limited to certain routes
    private volatile Set<Route> linkedRoutes_ = null;

    /**
     * Creates a new instance that only allows links from other sites.
     *
     * @since 1.11.0
     */
    public SameOrigin() {
    }

    /**
     * Sets the other origins whose pages may send requests to your site.
     * <p>This is for the requests that have an {@code Origin}, which are those
     * of scripts and the forms that post. A link, an image or a script tag
     * doesn't have one, so those are treated like the ones of any other site.
     * It also doesn't add the headers that such a page needs to read the
     * answers.
     *
     * @param origins the origins, like {@code https://app.example.com}
     * @return this element
     * @throws IllegalArgumentException when one isn't an origin
     * @since 1.11.0
     */
    public SameOrigin origins(String... origins) {
        if (null == origins) throw new IllegalArgumentException("origins can't be null");

        for (var origin : origins) {
            if (null == origin || !ORIGIN.matcher(normalized(origin)).matches()) {
                throw new IllegalArgumentException("'" + origin + "' isn't an origin, those look like https://example.com");
            }
        }
        origins_ = Arrays.stream(origins).map(SameOrigin::normalized).collect(Collectors.toUnmodifiableSet());
        return this;
    }

    /**
     * Sets whether other sites can link to your site, which they can by
     * default.
     * <p>Somebody who comes back from another site, after logging in there
     * for instance, also follows such a link.
     *
     * @param allowed {@code false} to refuse every link of another site
     * @return this element
     * @see #links(Route...)
     * @since 1.11.0
     */
    public SameOrigin links(boolean allowed) {
        links_ = allowed;
        linkedRoutes_ = null;
        return this;
    }

    /**
     * Sets the only routes that other sites can link to.
     * <p>Another page can open any link in a window without the user asking
     * for it. This keeps it from running the routes that take a lot of work,
     * or whose timing says something:
     * <pre>public class MySite extends Site {
     *     Route home = get("/", c -&gt; { ... });
     *     Route search = get("/search", c -&gt; { ... });
     *
     *     public void setup() {
     *         before(new SameOrigin().links(home));
     *     }
     * }</pre>
     *
     * @param routes the routes that can be linked to
     * @return this element
     * @see #links(boolean)
     * @since 1.11.0
     */
    public SameOrigin links(Route... routes) {
        if (null == routes || routes.length == 0) throw new IllegalArgumentException("at least one route is needed, use links(false) to refuse every link");
        if (Arrays.stream(routes).anyMatch(r -> null == r)) throw new IllegalArgumentException("a route can't be null, it has to exist before it's used here");

        links_ = true;
        linkedRoutes_ = Set.of(Arrays.stream(routes).distinct().toArray(Route[]::new));
        return this;
    }

    public void process(Context c) {
        if (!isAllowed(c)) {
            refused(c);
            // stop the chain so the protected route doesn't run
            c.respond();
        }
    }

    /**
     * Provides the response for a request that a page of another site made,
     * called before the route runs.
     * <p>This sends {@code 403 Forbidden} with a short message by default.
     * You can override this method to tailor the response, and the element
     * stops the processing afterwards.
     *
     * @param c the context of the refused request
     * @since 1.11.0
     */
    protected void refused(Context c) {
        c.setStatus(Context.SC_FORBIDDEN);
        c.setHeader("Cache-Control", "no-store");
        c.setContentType("text/plain");
        c.print("This site doesn't allow this request from a page of another site.");
    }

    private boolean isAllowed(Context c) {
        var origin = c.header("Origin");
        if (origin != null && origins_.contains(normalized(origin))) {
            return true;
        }

        var fetch_site = c.header("Sec-Fetch-Site");
        if (fetch_site != null) {
            return is(fetch_site, "same-origin") || is(fetch_site, "none") || isAllowedLink(c);
        }

        return null == origin || isOwn(c, normalized(origin));
    }

    private boolean isAllowedLink(Context c) {
        var routes = linkedRoutes_;
        return links_ &&
            c.method() == RequestMethod.GET &&
            is(c.header("Sec-Fetch-Mode"), "navigate") &&
            is(c.header("Sec-Fetch-Dest"), "document") &&
            (null == routes || routes.contains(c.route()));
    }

    private static boolean isOwn(Context c, String origin) {
        if (!ORIGIN.matcher(origin).matches()) {
            return false;
        }

        // the root URL is the one of the proxy when that's configured
        var root = c.serverRootUrl(-1).toLowerCase(Locale.ROOT);
        if (root.equals(origin) || root.startsWith(origin + "/")) {
            return true;
        }
        // a proxy that handles HTTPS only passes on the host, not the scheme
        var host = c.header("Host");
        return host != null && origin.substring(origin.indexOf("://") + 3).equals(host.toLowerCase(Locale.ROOT));
    }

    private static boolean is(String header, String value) {
        return value.equalsIgnoreCase(header);
    }

    private static String normalized(String origin) {
        var result = origin.trim().toLowerCase(Locale.ROOT);
        return result.endsWith("/") ? result.substring(0, result.length() - 1) : result;
    }
}
