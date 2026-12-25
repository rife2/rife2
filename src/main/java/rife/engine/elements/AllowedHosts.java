/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine.elements;

import rife.engine.Context;
import rife.engine.Element;
import rife.engine.SiteRequest;
import rife.test.MockRequest;

import java.net.IDN;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Refuses the requests for a host name that isn't one of your site's.
 * <p>Any site can point its own name at the address of your computer, and
 * the browser then lets its pages read everything that your site answers.
 * This is called DNS rebinding, and it's mostly a risk for a site that you
 * run on your own computer or network without a login. Checking the host name
 * is what stops it:
 * <pre>public class MySite extends Site {
 *     public void setup() {
 *         before(AllowedHosts.local());
 *         get("/", c -&gt; { ... });
 *     }
 * }</pre>
 * <p>For a public site, you provide its names. This also keeps a name that
 * somebody made up out of the links that your site creates:
 * <pre>before(new AllowedHosts("example.com", "www.example.com"));</pre>
 * <p>Behind a proxy, these are the names that the proxy sends in the
 * {@code Host} header, so it should pass on the one that it received. A
 * proxy that sends the address of your site instead makes {@link #local}
 * allow everything.
 * <p>The port isn't compared, and neither is the difference between upper and
 * lower case. Inside a {@link rife.engine.SiteRunner} your application sets
 * the name of the site itself, so nothing is refused there.
 * <p>There's no constructor without names, so you always add an instance and
 * not the class.
 * <p>Like any other element, this only runs for the routes of your site, and
 * not for its static files.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see SameOrigin
 * @see SecurityHeaders
 * @see CsrfProtected
 * @since 1.11.0
 */
public class AllowedHosts implements Element {
    // Java converts these in an older way than browsers do, to another name
    private static final Pattern CONVERTED_DIFFERENTLY = Pattern.compile("[\u00df\u1e9e\u03c2\u200c\u200d]");
    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]+(\\.[a-z0-9_-]+)*");
    private static final Pattern IPV4 = Pattern.compile("((25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(?!$)|$)){4}");
    private static final Pattern IPV6 = Pattern.compile("\\[[0-9a-f.]*:[0-9a-f:.]*]");

    private static final int LOGGED_NAMES = 100;
    private static final int LOGGED_LENGTH = 100;
    // static, since a supplier creates an element for each request
    private static final Set<String> LOGGED = new HashSet<>();

    private final Set<String> hosts_;
    private final boolean local_;

    /**
     * Creates a new instance that only allows the provided host names.
     *
     * @param hosts the names without a scheme or a port, like
     *              {@code example.com}, an IPv6 address is in brackets
     * @throws IllegalArgumentException when there are no names or when one
     *                                  isn't a host name
     * @see #local
     * @since 1.11.0
     */
    public AllowedHosts(String... hosts) {
        this(false, hosts);
    }

    /**
     * Creates a new instance that allows the provided host names, and those
     * of {@link #local} when you ask for them.
     *
     * @param local {@code true} to also allow this computer and every IP
     *              address
     * @param hosts the names without a scheme or a port
     * @throws IllegalArgumentException when nothing is allowed or when one
     *                                  isn't a host name
     * @since 1.11.0
     */
    protected AllowedHosts(boolean local, String... hosts) {
        if (null == hosts) throw new IllegalArgumentException("hosts can't be null");
        if (!local && hosts.length == 0) throw new IllegalArgumentException("at least one host name is needed");

        local_ = local;
        hosts_ = Arrays.stream(hosts).map(AllowedHosts::checked).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Creates a new instance for a site that runs on your own computer or
     * network.
     * <p>It allows {@code localhost}, the names that end in
     * {@code .localhost}, every IP address, and the names that you provide.
     * An IP address is safe, since another site can only use a name, and it
     * lets you open the site from your phone for instance.
     *
     * @param hosts other names to allow, like {@code studio.local}
     * @return the new instance
     * @throws IllegalArgumentException when one isn't a host name
     * @since 1.11.0
     */
    public static AllowedHosts local(String... hosts) {
        return new AllowedHosts(true, hosts);
    }

    public void process(Context c) {
        // a test does check the name that its conversation has
        var is_named_by_application = c.request() instanceof SiteRequest && !(c.request() instanceof MockRequest);
        if (is_named_by_application || isAllowed(c.serverName())) {
            return;
        }

        log(c.serverName());
        refused(c);
        // stop the chain so the protected route doesn't run
        c.respond();
    }

    /**
     * Provides the response for a request whose host name isn't allowed,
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
        c.print("This site doesn't answer to this host name.");
    }

    private boolean isAllowed(String name) {
        if (null == name) {
            return false;
        }

        var host = normalized(name);
        return hosts_.contains(host) ||
            (local_ && (host.equals("localhost") || host.endsWith(".localhost") || isAddress(host)));
    }

    private static boolean isAddress(String host) {
        return IPV4.matcher(host).matches() || IPV6.matcher(host).matches();
    }

    private static String normalized(String name) {
        var host = name.toLowerCase(Locale.ROOT);
        return host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
    }

    private static String checked(String name) {
        if (null == name) throw new IllegalArgumentException("a host name can't be null");
        if (CONVERTED_DIFFERENTLY.matcher(name).find()) throw new IllegalArgumentException("'" + name + "' has to be provided in the form that starts with xn--");

        String host;
        try {
            // browsers send a name with other letters this way
            host = normalized(IDN.toASCII(name));
        } catch (IllegalArgumentException e) {
            host = "";
        }
        if (!NAME.matcher(host).matches() && !IPV6.matcher(host).matches()) {
            throw new IllegalArgumentException("'" + name + "' isn't a host name, those look like example.com, without a scheme or a port");
        }
        return host;
    }

    // somebody else chose this name, so it's limited in every way
    private static void log(String name) {
        var said = String.valueOf(name);
        said = said.substring(0, Math.min(said.length(), LOGGED_LENGTH)).replaceAll("[^A-Za-z0-9._:\\[\\]-]", "?");
        synchronized (LOGGED) {
            if (LOGGED.size() >= LOGGED_NAMES || !LOGGED.add(said)) {
                return;
            }
        }
        Logger.getLogger("rife.engine").warning("Refused a request for the host name '" + said + "', which AllowedHosts doesn't allow.");
    }
}
