/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.test;

import jakarta.servlet.http.Cookie;
import rife.engine.Site;
import rife.engine.SiteRequest;
import rife.engine.SiteRunner;
import rife.engine.exceptions.EngineException;
import rife.ioc.HierarchicalProperties;
import rife.tools.ArrayUtils;
import rife.tools.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Simulates a conversation between a web browser and a servlet container.
 * <p>Cookies will be remembered between requests and can be easily examined.
 * To check which new cookies have been set during a request, the {@link
 * MockResponse#getNewCookieNames} method can be used.
 * <p>An instance of this class is tied to a regular {@link Site} structure
 * instance.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.0
 */
public class MockConversation implements AutoCloseable {
    static final String SESSION_ID_COOKIE = "JSESSIONID";

    private final SiteRunner runner_;
    private final HierarchicalProperties properties_;
    private final Map<String, MockCookie> cookies_ = Collections.synchronizedMap(new HashMap<>());
    private String scheme_ = "http";
    private String serverName_ = "localhost";
    private int serverPort_ = 80;
    private String contextPath_ = "";

    /**
     * Creates a new {@code MockConversation} instance for a particular
     * site.
     *
     * @param site the site structure that will be tested
     * @since 1.0
     */
    public MockConversation(Site site)
    throws EngineException {
        this(site, new HierarchicalProperties().parent(HierarchicalProperties.createSystemInstance()));
    }

    /**
     * Creates a new {@code MockConversation} instance for a particular
     * site, with the properties that the site is set up with.
     * <p>The properties are used as they are, so system properties are only
     * visible when they're part of their hierarchy.
     *
     * @param site       the site structure that will be tested
     * @param properties the properties that will be used by this conversation
     * @since 1.11.0
     */
    public MockConversation(Site site, HierarchicalProperties properties)
    throws EngineException {
        properties_ = properties;
        // preserves the behaviour that conversations had before the site runner
        runner_ = new SiteRunner(properties) {
            @Override
            protected Cookie createSessionCookie(SiteRequest request, String id) {
                var cookie = new Cookie(SESSION_ID_COOKIE, id);
                cookie.setPath("/");
                cookie.setMaxAge(-1);
                return cookie;
            }

            @Override
            protected boolean isServingAfterStop() {
                return true;
            }

            @Override
            protected boolean isReusingRequests() {
                return true;
            }

            @Override
            protected boolean isKeepingDetachedStreamsOpen() {
                return true;
            }

            @Override
            protected boolean isValidatingCookies() {
                return false;
            }

            @Override
            protected boolean isServingStaticResources() {
                return false;
            }
        };
        runner_.sessionCookieName(SESSION_ID_COOKIE);
        runner_.sessionUrlParameters(true);
        // sessions only end when they're invalidated
        runner_.sessionTimeout(0);
        runner_.start(site);
    }

    /**
     * Retrieves this conversation's {@code Site}.
     *
     * @return this conversation's site
     * @since 1.6.1
     */
    public Site getSite() {
        return runner_.getSite();
    }

    /**
     * Tears down this conversation's site by calling {@code destroy()} on
     * the site and on all the routers that are grouped inside it.
     * <p>This makes it possible to test the teardown lifecycle of a site
     * out of container, while it also releases the resources that the site
     * holds on to, for instance schedulers, executors or SSE broadcasters.
     * Destroying a conversation more than once doesn't have any additional
     * effect.
     * <p>Unlike the teardown of a web application in a servlet container,
     * the active {@code Datasource} and {@code Scheduler} instances are not
     * closed and stopped, since those are shared by the whole JVM and other
     * tests can still be using them.
     * <p>This is also called by {@link #close()}, which makes it possible
     * to use a conversation as a resource:
     * <pre>try (var conversation = new MockConversation(new MySite())) {
     *     assertEquals("Hello", conversation.doRequest("/hello").getText());
     * }</pre>
     *
     * @see #close()
     * @see rife.engine.Router#destroy()
     * @since 1.10
     */
    public void destroy() {
        runner_.stop();
    }

    /**
     * Tears down this conversation's site by calling {@link #destroy()}.
     * <p>This makes it possible to use a conversation inside a
     * try-with-resources block.
     *
     * @see #destroy()
     * @since 1.10
     */
    @Override
    public void close() {
        destroy();
    }

    /**
     * Perform a request for a particular URL.
     *
     * @param url the url that should be tested
     * @return the response of the request as a {@link MockResponse} instance;
     * or
     * <p>{@code null} if the scheme, hostname and port don't correspond
     * to the conversation setup
     * @see #doRequest(String, MockRequest)
     * @since 1.0
     */
    public MockResponse doRequest(String url)
    throws EngineException {
        return doRequest(url, new MockRequest());
    }

    /**
     * Perform a request for a particular URL and request configuration.
     * <p>The request can either be complete with the scheme and hostname, or
     * an absolute path. These two URLs are thus considered the same:
     * <pre>https://localhost/some/url?name1=value1&amp;name2=value2</pre>
     * <pre>/some/url?name1=value1&amp;name2=value2</pre>
     * <p>Note that when the complete URL form is used, it should correspond
     * to the scheme, hostname and port configuration of this conversation.
     * <p>Like a deployed application, a request whose URL ends in one of the
     * {@linkplain rife.config.RifeConfig.EngineConfig#getPassThroughSuffixes()
     * pass-through suffixes} isn't routed and gets a 404 response, since
     * there's no container here to serve it as a static file. A router that
     * uses {@link rife.engine.PassThrough#AFTER_ROUTES} gets the requests that
     * match its routes.
     *
     * @param url     the url that should be tested
     * @param request the request that will be used
     * @return the response of the request as a {@link MockResponse} instance;
     * or
     * <p>{@code null} if the scheme, hostname and port don't correspond
     * to the conversation setup
     * @see #doRequest(String)
     * @since 1.0
     */
    public MockResponse doRequest(String url, MockRequest request)
    throws EngineException {
        if (null == url) throw new IllegalArgumentException("url can't be null");
        if (null == request) throw new IllegalArgumentException("request can't be null");

        request.setMockConversation(this);

        // strip away the server root URL, or fail the request in case
        // the url doesn't start with the correct server root
        if (isFullUrl(url)) {
            var length = serverRootLength(url, request.getServerRootUrl(-1));
            if (length < 0) {
                length = serverRootLength(url, request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort());
            }
            if (length < 0) {
                return null;
            }

            url = url.substring(length);
        }

        var response = (MockResponse) runner_.handle(url, request);
        response.setUrl(url);
        return response;
    }

    // like the site runner, an address in the query or the fragment doesn't
    // make a path a full URL
    private static boolean isFullUrl(String url) {
        var end = url.length();
        var query = url.indexOf('?');
        if (query != -1) {
            end = query;
        }
        var fragment = url.indexOf('#');
        if (fragment != -1 && fragment < end) {
            end = fragment;
        }
        var address = url.substring(0, end);
        return !address.startsWith("/") && address.contains("://");
    }

    // the scheme and the host aren't case-sensitive, and the root has to be
    // followed by the path, so that another port or host doesn't match
    private static int serverRootLength(String url, String root) {
        if (!url.regionMatches(true, 0, root, 0, root.length())) {
            return -1;
        }
        if (url.length() == root.length()) {
            return root.length();
        }
        var next = url.charAt(root.length());
        if (next == '/' || next == ';' || next == '?' || next == '#') {
            return root.length();
        }
        return -1;
    }

    /**
     * Retrieves the scheme that is used by this conversation.
     *
     * @return the scheme of this conversation
     * @see #setScheme
     * @see #scheme
     * @since 1.0
     */
    public String getScheme() {
        return scheme_;
    }

    /**
     * Sets the scheme that will be used by this conversation.
     *
     * @param scheme the scheme
     * @see #getScheme
     * @see #scheme
     * @since 1.0
     */
    public void setScheme(String scheme) {
        scheme_ = scheme;
    }

    /**
     * Sets the scheme that will be used by this conversation.
     *
     * @param scheme the scheme
     * @return this {@code MockConversation} instance
     * @see #getScheme
     * @see #setScheme
     * @since 1.0
     */
    public MockConversation scheme(String scheme) {
        setScheme(scheme);

        return this;
    }

    /**
     * Retrieves the server name that is used by this conversation.
     *
     * @return the server name of this conversation
     * @see #setServerName
     * @see #serverName
     * @since 1.0
     */
    public String getServerName() {
        return serverName_;
    }

    /**
     * Sets the server name that will be used by this conversation.
     *
     * @param serverName the server name
     * @see #getServerName
     * @see #serverName
     * @since 1.0
     */
    public void setServerName(String serverName) {
        serverName_ = serverName;
    }

    /**
     * Sets the server name that will be used by this conversation.
     *
     * @param serverName the server name
     * @return this {@code MockConversation} instance
     * @see #getServerName
     * @see #setServerName
     * @since 1.0
     */
    public MockConversation serverName(String serverName) {
        setServerName(serverName);

        return this;
    }

    /**
     * Retrieves the server port that is used by this conversation.
     *
     * @return the server port of this conversation
     * @see #setServerPort
     * @see #serverPort
     * @since 1.0
     */
    public int getServerPort() {
        return serverPort_;
    }

    /**
     * Sets the server port that will be used by this conversation.
     *
     * @param serverPort the server port
     * @see #getServerPort
     * @see #serverPort
     * @since 1.0
     */
    public void setServerPort(int serverPort) {
        serverPort_ = serverPort;
    }

    /**
     * Sets the server port that will be used by this conversation.
     *
     * @param serverPort the server port
     * @return this {@code MockConversation} instance
     * @see #getServerPort
     * @see #setServerPort
     * @since 1.0
     */
    public MockConversation serverPort(int serverPort) {
        setServerPort(serverPort);

        return this;
    }

    /**
     * Retrieves the context path that is used by this conversation.
     *
     * @return the context path of this conversation
     * @see #setContextPath
     * @see #contextPath
     * @since 1.0
     */
    public String getContextPath() {
        return contextPath_;
    }

    /**
     * Sets the context path that will be used by this conversation.
     *
     * @param contextPath the context path
     * @see #getContextPath
     * @see #contextPath
     * @since 1.0
     */
    public void setContextPath(String contextPath) {
        contextPath_ = contextPath;
    }

    /**
     * Sets the context path that will be used by this conversation.
     *
     * @param contextPath the context path
     * @return this {@code MockConversation} instance
     * @see #getContextPath
     * @see #setContextPath
     * @since 1.0
     */
    public MockConversation contextPath(String contextPath) {
        setContextPath(contextPath);

        return this;
    }

    /**
     * Returns the properties uses by this conversation.
     *
     * @return the instance of {@code HierarchicalProperties} that is used
     * by this conversation
     * @since 1.0
     */
    public HierarchicalProperties properties() {
        return properties_;
    }

    /**
     * Checks whether a cookie is present.
     *
     * @param name the name of the cookie.
     * @return {@code true} if the cookie was present; or
     * <p>{@code false} otherwise
     * @see #getCookie(String)
     * @see #getCookieValue(String)
     * @see #getCookies()
     * @see #addCookie(Cookie)
     * @see #addCookie(String, String)
     * @since 1.0
     */
    public boolean hasCookie(String name) {
        if (null == name) throw new IllegalArgumentException("name can't be null");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty");

        synchronized (cookies_) {
            for (var cookie : cookies_.values()) {
                if (cookie.getName().equals(name) && !cookie.isExpired()) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Retrieves a cookie.
     *
     * @param name the name of the cookie.
     * @return the instance of the cookie; or
     * <p>{@code null} if no such cookie is present
     * @see #hasCookie(String)
     * @see #getCookieValue(String)
     * @see #getCookies()
     * @see #addCookie(Cookie)
     * @see #addCookie(String, String)
     * @since 1.0
     */
    public Cookie getCookie(String name) {
        if (null == name) throw new IllegalArgumentException("name can't be null");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty");

        synchronized (cookies_) {
            for (var cookie : cookies_.values()) {
                if (cookie.getName().equals(name) && !cookie.isExpired()) {
                    return cookie;
                }
            }
        }

        return null;
    }

    /**
     * Retrieves the value of a cookie.
     *
     * @param name the name of the cookie.
     * @return the value of the cookie; or
     * <p>{@code null} if no such cookie is present
     * @see #hasCookie(String)
     * @see #getCookie(String)
     * @see #getCookies()
     * @see #addCookie(Cookie)
     * @see #addCookie(String, String)
     * @since 1.0
     */
    public String getCookieValue(String name) {
        if (null == name) throw new IllegalArgumentException("name can't be null");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty");

        var cookie = getCookie(name);
        if (null == cookie) {
            return null;
        }

        return cookie.getValue();
    }

    /**
     * Retrieves all cookies.
     *
     * @return an array with all the cookies; or
     * <p>{@code null} if no cookies are present
     * @see #hasCookie(String)
     * @see #getCookie(String)
     * @see #getCookieValue(String)
     * @see #addCookie(Cookie)
     * @see #addCookie(String, String)
     * @since 1.0
     */
    public Cookie[] getCookies() {
        ArrayList<MockCookie> active_cookies;
        synchronized (cookies_) {
            if (cookies_.isEmpty()) {
                return null;
            }

            active_cookies = new ArrayList<>(cookies_.values());
        }
        active_cookies.removeIf(MockCookie::isExpired);

        var cookies = new MockCookie[active_cookies.size()];
        active_cookies.toArray(cookies);
        return cookies;
    }

    /**
     * Add a cookie.
     *
     * @param cookie the cookie instance that will be added
     * @see #hasCookie(String)
     * @see #getCookie(String)
     * @see #getCookieValue(String)
     * @see #getCookies()
     * @see #addCookie(String, String)
     * @since 1.0
     */
    public void addCookie(Cookie cookie) {
        if (null == cookie) {
            return;
        }

        cookies_.put(buildCookieId(cookie), new MockCookie(cookie));
    }

    /**
     * Add a cookie with only a name and a value, the other fields will be
     * empty.
     *
     * @param name  the name of the cookie
     * @param value the value of the cookie
     * @see #hasCookie(String)
     * @see #getCookie(String)
     * @see #getCookieValue(String)
     * @see #getCookies()
     * @see #addCookie(Cookie)
     * @since 1.0
     */
    public void addCookie(String name, String value) {
        if (null == name) throw new IllegalArgumentException("name can't be null");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty");

        addCookie(new MockCookie(name, value));
    }

    /**
     * Add a cookie.
     *
     * @param cookie the cookie instance that will be added
     * @return this {@code MockConversation} instance
     * @see #hasCookie(String)
     * @see #getCookie(String)
     * @see #getCookieValue(String)
     * @see #getCookies()
     * @see #addCookie(Cookie)
     * @see #addCookie(String, String)
     * @since 1.0
     */
    public MockConversation cookie(Cookie cookie) {
        addCookie(cookie);

        return this;
    }

    /**
     * Add a cookie with only a name and a value, the other fields will be
     * empty.
     *
     * @param name  the name of the cookie
     * @param value the value of the cookie
     * @return this {@code MockConversation} instance
     * @see #hasCookie(String)
     * @see #getCookie(String)
     * @see #getCookieValue(String)
     * @see #getCookies()
     * @see #addCookie(Cookie)
     * @see #addCookie(String, String)
     * @since 1.0
     */
    public MockConversation cookie(String name, String value) {
        addCookie(name, value);

        return this;
    }

    static String buildCookieId(Cookie cookie) {
        var cookie_id = new StringBuilder();
        if (cookie.getDomain() != null) {
            cookie_id.append(cookie.getDomain());
        }
        cookie_id.append("\n");
        // a cookie that doesn't specify a path is stored with the default
        // path, so that it's the same cookie as one that specifies it
        if (cookie.getPath() != null && !cookie.getPath().isEmpty()) {
            cookie_id.append(cookie.getPath());
        } else {
            cookie_id.append(MockCookie.DEFAULT_PATH);
        }
        cookie_id.append("\n");
        if (cookie.getName() != null) {
            cookie_id.append(cookie.getName());
        }
        return cookie_id.toString();
    }

    static Map<String, String[]> extractParameters(String url) {
        if (null == url) {
            return null;
        }

        // a fragment can hold a question mark that doesn't start a query
        var index_anchor = url.indexOf('#');
        if (index_anchor != -1) {
            url = url.substring(0, index_anchor);
        }

        var index_query = url.indexOf('?');
        if (-1 == index_query) {
            return null;
        }

        return extractQueryParameters(url.substring(index_query + 1));
    }

    static Map<String, String[]> extractQueryParameters(String query) {
        Map<String, String[]> parameters = new HashMap<>();

        var query_parts = StringUtils.split(query, "&");
        for (var query_part : query_parts) {
            // decoded like a servlet container decodes a query string
            var separator = query_part.indexOf('=');
            var raw_name = -1 == separator ? query_part : query_part.substring(0, separator);
            var raw_value = -1 == separator ? "" : query_part.substring(separator + 1);
            var name = StringUtils.decodeUrl(raw_name.replace('+', ' '));
            var value = StringUtils.decodeUrl(raw_value.replace('+', ' '));
            if (!name.isEmpty()) {
                var values = parameters.get(name);
                if (null == values) {
                    values = new String[]{value};
                } else {
                    values = ArrayUtils.join(values, value);
                }

                parameters.put(name, values);
            }
        }

        return parameters;
    }
}
