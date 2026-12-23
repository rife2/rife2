/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.mcp;

import rife.engine.Context;
import rife.engine.Element;
import rife.engine.RequestMethod;
import rife.engine.SseConnection;
import rife.engine.exceptions.EngineException;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Serves an {@link McpServer} at a route of a site, over the Streamable HTTP
 * transport of the Model Context Protocol:
 * <pre>
 * route("/mcp", new McpElement(server));</pre>
 * <p>Use {@code route}, so that the methods that the protocol doesn't have are
 * answered as well.
 * <p><b>Without anything in front, everybody who can reach the site can use
 * all the tools and resources.</b> Place it behind a
 * {@link rife.authentication.elements.TokenAuthenticated} element when that
 * isn't intended, the client then sends a token with each request. Never place
 * it behind the {@link rife.authentication.elements.Authenticated} element of
 * the pages, since a browser sends its cookie by itself, also when another
 * site makes the request. {@link rife.engine.elements.CsrfProtected} would
 * refuse every request, so this has to be outside of every router that has it
 * in front.
 * <p>An answer is plain JSON. It becomes a stream of events when a tool sends
 * its progress or log messages before the answer.
 * <p>MCP support is experimental and its API may still change.
 *
 * @see McpServer
 * @since 1.11.0
 */
public class McpElement implements Element {
    /**
     * The longest request that's accepted by default, in bytes.
     *
     * @since 1.11.0
     */
    public static final int DEFAULT_MAX_REQUEST_LENGTH = 1024 * 1024;

    private static final Pattern LOOPBACK = Pattern.compile("https?://(localhost|127\\.0\\.0\\.1|\\[::1\\])(:\\d+)?");
    private static final Pattern ORIGIN = Pattern.compile("https?://[^/\\s]+");
    private static final Pattern JSON = Pattern.compile("(?i)application/json\\s*(;.*)?");

    private static final long CHECK_INTERVAL = 1_000_000_000L;

    private final McpServer server_;
    private volatile Set<String> origins_ = Set.of();
    private volatile boolean localOrigins_ = false;
    private volatile int maxRequestLength_ = DEFAULT_MAX_REQUEST_LENGTH;
    private volatile boolean streaming_ = true;

    /**
     * Creates a new element that serves a server.
     *
     * @param server the server to serve
     * @since 1.11.0
     */
    public McpElement(McpServer server) {
        if (null == server) throw new IllegalArgumentException("server can't be null");

        // The jar of bld has the same classes as that of RIFE2. The compiler
        // copied the constant, the method tells what's really there.
        int version;
        try {
            version = McpServer.transportVersion();
        } catch (LinkageError e) {
            version = -1;
        }
        if (version != McpServer.TRANSPORT_VERSION) {
            throw new IllegalStateException("The class path has rife.mcp classes of another version than this one of RIFE2, probably from a bld jar");
        }

        server_ = server;
    }

    /**
     * Sets the web origins whose pages may call the server from a browser.
     * <p>Only browsers send an origin, so programs aren't affected by this.
     * By default, no page may, not even one of the site itself. When
     * {@link rife.authentication.elements.TokenAuthenticated} is in front,
     * only the origin of the site itself is useful here, since the browser
     * asks for permission without a token before it lets another site call it.
     *
     * @param origins the origins, like {@code https://example.com}
     * @return this element
     * @throws IllegalArgumentException when one isn't a web origin
     * @see #localOrigins
     * @since 1.11.0
     */
    public McpElement origins(String... origins) {
        // browsers send them in lower case, without a path
        origins_ = Arrays.stream(origins)
            .map(o -> o.toLowerCase(Locale.ROOT).replaceFirst("/$", ""))
            .collect(Collectors.toUnmodifiableSet());
        origins_.stream().filter(o -> !ORIGIN.matcher(o).matches()).findFirst().ifPresent(o -> {
            throw new IllegalArgumentException("'" + o + "' isn't a web origin, those look like https://example.com");
        });
        return this;
    }

    /**
     * Sets whether the pages that a browser loads from its own computer may
     * call the server, for instance to use a test tool that runs in the
     * browser. They can't by default.
     * <p>Programs like Claude Code send no origin and can always call a server
     * that runs on the same computer.
     *
     * @param allowed {@code true} to allow the pages of {@code localhost}
     * @return this element
     * @see #origins
     * @since 1.11.0
     */
    public McpElement localOrigins(boolean allowed) {
        localOrigins_ = allowed;
        return this;
    }

    /**
     * Sets the longest request that's accepted.
     *
     * @param bytes the length in bytes
     * @return this element
     * @see #DEFAULT_MAX_REQUEST_LENGTH
     * @since 1.11.0
     */
    public McpElement maxRequestLength(int bytes) {
        if (bytes < 1) throw new IllegalArgumentException("bytes has to be at least 1");

        maxRequestLength_ = bytes;
        return this;
    }

    /**
     * Sets whether progress and log messages can be sent before the answer,
     * as a stream of events. Turn this off for a proxy that holds streams
     * back. A client on revision 2026-07-28 then can't cancel a call anymore,
     * since that's only noticed when something is sent.
     *
     * @param allowed {@code false} to only send plain JSON
     * @return this element
     * @since 1.11.0
     */
    public McpElement streaming(boolean allowed) {
        streaming_ = allowed;
        return this;
    }

    /**
     * Retrieves the context of the request that a call arrived with, for
     * instance to find out who's calling:
     * <pre>
     * var user = auth.identityAttribute(McpElement.context(call));</pre>
     * <p>It's there to read from. The answer is made from the result of the
     * handler, so nothing should be printed to it.
     *
     * @param call the call
     * @return the context; or
     * <p>{@code null} when the call didn't arrive through this element, which
     * is the case with {@link McpStdio} and {@link McpServer#answer}
     * @since 1.11.0
     */
    public static Context context(McpCall call) {
        return (Context) call.context();
    }

    /**
     * Hook method that is called when a request is refused before it's read,
     * whose implementation can print another explanation or log it.
     * <p>The default implementation sets the status and prints the reason.
     *
     * @param c      the context of the request
     * @param status {@code 403} for a page that isn't allowed, {@code 405} for
     *               another method than POST, {@code 413} for a request that's
     *               too long, or {@code 415} for one that isn't JSON
     * @since 1.11.0
     */
    protected void refused(Context c, int status) {
        c.setStatus(status);
        c.setContentType("text/plain");
        c.print(switch (status) {
            case 403 -> "This MCP server doesn't allow requests from the web pages of this origin.";
            case 405 -> "This MCP server only answers POST requests.";
            case 413 -> "The request is longer than this MCP server allows.";
            default -> "The Content-Type of the request has to be application/json.";
        });
    }

    public void process(Context c)
    throws Exception {
        var origin = c.header("Origin");
        if (origin != null) {
            if (!origins_.contains(origin) && !(localOrigins_ && LOOPBACK.matcher(origin).matches())) {
                refused(c, 403);
                return;
            }
            c.setHeader("Access-Control-Allow-Origin", origin);
            c.setHeader("Vary", "Origin");
            c.setHeader("Access-Control-Expose-Headers", "Mcp-Session-Id");
            if (c.method() == RequestMethod.OPTIONS) {
                // clients may try GET and DELETE and are told that there's only POST
                c.setHeader("Access-Control-Allow-Methods", "POST, GET, DELETE");
                var asked = c.header("Access-Control-Request-Headers");
                if (asked != null) {
                    c.setHeader("Access-Control-Allow-Headers", asked);
                }
                c.setHeader("Access-Control-Max-Age", "3600");
                c.setStatus(204);
                return;
            }
        }
        if (c.method() != RequestMethod.POST) {
            c.setHeader("Allow", "POST");
            refused(c, 405);
            return;
        }
        var type = c.header("Content-Type");
        if (type == null || !JSON.matcher(type).matches()) {
            refused(c, 415);
            return;
        }
        var body = c.request().getBodyAsBytes(maxRequestLength_);
        if (body == null) {
            refused(c, 413);
            return;
        }

        var transport = new Transport(c);
        var reply = server_.answer(new String(body, StandardCharsets.UTF_8), transport);
        if (transport.connection_ != null) {
            if (reply.body() != null) {
                transport.connection_.send(reply.body());
            }
            return;
        }
        // a handler that printed something would spoil the answer
        c.clearBuffer();
        c.setStatus(reply.status());
        if (reply.body() != null) {
            c.setContentType("application/json");
            c.print(reply.body());
        }
    }

    private class Transport implements McpTransport {
        private final Context context_;
        // McpCall guards these with its lock
        private boolean canSend_;
        private SseConnection connection_ = null;
        private long lastSent_ = 0;

        Transport(Context context) {
            context_ = context;
            var accept = context.header("Accept");
            canSend_ = streaming_ && accept != null && accept.toLowerCase(Locale.ROOT).contains("text/event-stream");
        }

        @Override
        public boolean isHttp() {
            return true;
        }

        @Override
        public String header(String name) {
            return context_.header(name);
        }

        @Override
        public Object context() {
            return context_;
        }

        @Override
        public boolean canSend() {
            if (canSend_ && connection_ == null) {
                try {
                    connection_ = context_.sse();
                } catch (EngineException e) {
                    // something else has already been printed
                    canSend_ = false;
                }
            }
            return canSend_;
        }

        @Override
        public boolean send(String message) {
            lastSent_ = System.nanoTime();
            return connection_.send(message);
        }

        @Override
        public boolean isThere() {
            if (!canSend() || (lastSent_ != 0 && System.nanoTime() - lastSent_ < CHECK_INTERVAL)) {
                return true;
            }
            lastSent_ = System.nanoTime();
            return connection_.comment("working");
        }

        @Override
        public void startSession(String id) {
            context_.setHeader("Mcp-Session-Id", id);
        }
    }
}
