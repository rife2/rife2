/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import rife.Version;
import rife.config.RifeConfig;
import rife.engine.exceptions.DeferException;
import rife.engine.exceptions.RedirectException;
import rife.ioc.HierarchicalProperties;
import rife.template.TemplateFactory;
import rife.tools.ExceptionFormattingUtils;
import rife.tools.ExceptionUtils;
import rife.tools.StringUtils;

import java.util.logging.Logger;

/**
 * Main entry class into the RIFE2 web engine, used both by the servlet engine and
 * the out of container testing API.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.0
 */
public class Gate {
    private Site site_ = null;
    private Throwable initException_ = null;
    private boolean destroyed_ = false;
    private boolean usesReloadEndpoint_ = false;

    /**
     * Set up the gate with the provided {@code Site}.
     *
     * @param properties the parent hierarchical properties
     * @param site the site that will handle the requests
     * @since 1.0
     */
    public void setup(HierarchicalProperties properties, Site site) {
        site.properties_.setParent(properties);
        site_ = site;

        // set up before the site, so that a page showing a setup error still reloads after the fix
        usesReloadEndpoint_ = site.acquireReloadEndpoint() != null;

        if (!site.deployed_) {
            try {
                site_.setup();
                site_.deploy();
            } catch (Throwable e) {
                try {
                    handleSiteInitException(e);
                } catch (Throwable rethrown) {
                    // the site never came up, so nothing else will tear the endpoint down
                    closeReloadEndpoint();
                    throw rethrown;
                }
            }
        }
        UploadSettings.cleanDirectories(site);
    }

    /**
     * Tears down the gate and the associated {@code Site}, calling
     * {@code destroy()} on the site and on all its grouped routers.
     * <p>Tearing down a gate that has already been torn down has no
     * additional effect, the {@code destroy()} methods are only called
     * once.
     *
     * @since 1.6.1
     */
    public void destroy() {
        synchronized (this) {
            if (destroyed_) {
                return;
            }
            destroyed_ = true;
        }
        try {
            if (site_ != null) {
                site_.shutdown();
            }
        } finally {
            closeReloadEndpoint();
        }
    }

    /**
     * Retrieves the {@code Site} of this gate.
     * @return this gate's site
     * @since 1.6.1
     */
    public Site getSite() {
        return site_;
    }

    /**
     * Indicates whether the site of this gate runs under the {@link Reloader},
     * which reloads the browser when the application's files change.
     * @return {@code true} if the site runs under the reloader; or
     * {@code false} otherwise
     * @since 1.11.0
     */
    public boolean isReloading() {
        return site_ != null && site_.reloadEndpoint() != null;
    }

    /**
     * Indicates whether a request whose address ends in one of the
     * {@linkplain RifeConfig.EngineConfig#getPassThroughSuffixes()
     * pass-through suffixes} goes to a route nevertheless, because the router
     * of the route that matches it uses {@link PassThrough#AFTER_ROUTES}.
     *
     * @param method  the HTTP method of the request
     * @param gateUrl the part of the URL that corresponds to the root of the gate, typically the webapp context URL
     * @param url     the path of the request, including the {@code gateUrl}
     * @return {@code true} if the request has to be handled by this gate; or
     * <p>{@code false} if it's passed through
     * @see Router#passThrough(PassThrough)
     * @since 1.11.1
     */
    public boolean hasRouteBeforePassThrough(String method, String gateUrl, String url) {
        if (null == site_ || !site_.hasPassThroughAfterRoutes_ || !url.startsWith(gateUrl)) {
            return false;
        }

        RequestMethod request_method;
        try {
            request_method = RequestMethod.valueOf(method);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return site_.hasRouteBeforePassThrough(request_method, stripPathParameters(url.substring(gateUrl.length())));
    }

    /**
     * Handle the web request with the provided arguments.
     *
     * @param gateUrl    the part of the URL that corresponds to the root of the gate, typically the webapp context URL
     * @param elementUrl the part of the URL after the gateUrl that will be resolved to find the execution element
     * @param request    the request instance of this web request
     * @param response   the response instance of this web request
     * @return {@code true} if the request was successfully handled; or
     * {@code false} otherwise
     * @since 1.0
     */
    public boolean handleRequest(String gateUrl, String elementUrl, Request request, Response response) {
        // check if the gateUrl hasn't been overridden by a webapp context path configuration parameter
        final var webapp_context_path = RifeConfig.engine().getWebappContextPath();
        if (webapp_context_path != null) {
            gateUrl = webapp_context_path;
        }

        // ensure a valid element url
        if (null == elementUrl ||
            elementUrl.isEmpty()) {
            elementUrl = "/";
        }

        // strip away the optional path parameters
        elementUrl = stripPathParameters(elementUrl);

        var reload_endpoint = site_.reloadEndpoint();
        if (reload_endpoint != null &&
            ReloadEndpoint.PATH.equals(elementUrl)) {
            try {
                if (!reload_endpoint.connect(new Context(gateUrl, site_, request, response, null))) {
                    response.close();
                }
            } catch (Throwable e) {
                // for instance a servlet container that doesn't support asynchronous requests,
                // answering with an error stops the browser from reconnecting in a loop
                Logger.getLogger("rife.engine").warning("Couldn't establish the reload connection\n" + ExceptionUtils.getExceptionStackTrace(e));
                response.setStatus(503);
                response.close();
            }
            return true;
        }

        // Handle the request
        // check if an exception occurred during the initialization
        if (initException_ != null) {
            var context = new Context(gateUrl, site_, request, response, null);
            handleRequestException(initException_, context);
            injectReloadScript(context, response);
            response.close();
            return true;
        }

        // Set up the element request and process it.
        var match = site_.findRouteForRequest(request, elementUrl);
        // If no element was found, don't continue executing the gate logic.
        // This could allow a next filter in the chain to be executed.
        if (null == match) {
            return false;
        }

        request.setUploadSettings(match.route().router().uploadSettings_);
        var context = new Context(gateUrl, site_, request, response, match);
        // the context reads the body, during which the request can be cancelled
        if (response instanceof SiteResponse site_response && site_response.isCancelled()) {
            return true;
        }
        try {
            context.process();
            if (!isDetached(response)) {
                // an element-controlled SSE connection ends when the element
                // returns
                var sse_connection = context.sseConnection();
                if (sse_connection != null) {
                    sse_connection.close();
                }
                injectReloadScript(context, response);
                response.close();
            }
        } catch (RedirectException e) {
            var sse_connection = sseConnection(context, response);
            if (sse_connection != null) {
                // a committed event stream can't be redirected,
                // end the connection instead
                sse_connection.close();
            } else if (e.getStatus() != 0) {
                response.clearBuffer();
                response.setStatus(e.getStatus());
                response.setHeader("Location", e.getUrl());
            } else {
                response.sendRedirect(e.getUrl());
            }
        } catch (DeferException e) {
            var sse_connection = sseConnection(context, response);
            if (sse_connection != null) {
                // a committed event stream can't be deferred to other
                // filters, end the connection and consider the request
                // handled
                sse_connection.close();
                return true;
            }
            return false;
        } catch (Throwable e) {
            // nobody is waiting for the response of a cancelled request, the
            // failure of the element is only how it noticed that
            if (response instanceof SiteResponse site_response && site_response.isCancelled()) {
                return true;
            }

            var sse_connection = sseConnection(context, response);
            if (sse_connection != null) {
                // an error response can't be rendered into a committed event
                // stream, log the exception and end the connection
                if (RifeConfig.engine().getLogEngineExceptions()) {
                    var message = "Error on host " + host(context.request());
                    Logger.getLogger("rife.engine").severe(message + "\n" + ExceptionUtils.getExceptionStackTrace(e));
                }
                sse_connection.close();
            } else {
                handleRequestException(e, context);
                injectReloadScript(context, response);
                response.close();
            }
        }

        return true;
    }

    private void closeReloadEndpoint() {
        if (usesReloadEndpoint_ &&
            site_ != null) {
            usesReloadEndpoint_ = false;
            site_.releaseReloadEndpoint();
        }
    }

    private void injectReloadScript(Context context, Response response) {
        var reload_endpoint = site_.reloadEndpoint();
        if (reload_endpoint != null) {
            reload_endpoint.inject(context, response);
        }
    }

    private static boolean isDetached(Response response) {
        return response instanceof AbstractResponse abstract_response &&
            abstract_response.isDetached();
    }

    private static SseConnection sseConnection(Context context, Response response) {
        if (response instanceof AbstractResponse abstract_response &&
            abstract_response.detachedConnection() != null) {
            return abstract_response.detachedConnection();
        }
        return context.sseConnection();
    }

    private void handleSiteInitException(Throwable exception) {
        // ensure the later init exceptions don't overwrite earlier ones
        if (null == initException_) {
            if (RifeConfig.engine().getPrettyEngineExceptions()) {
                initException_ = exception;
                if (RifeConfig.engine().getLogEngineExceptions()) {
                    Logger.getLogger("rife.engine").severe("Error while initializing site\n" + ExceptionUtils.getExceptionStackTrace(exception));
                }
            } else {
                if (exception instanceof RuntimeException) {
                    throw (RuntimeException) exception;
                } else {
                    throw new RuntimeException(exception);
                }
            }
        }
    }

    private void handleRequestException(Throwable exception, Context c) {
        var message = "Error on host " + host(c.request());
        if (RifeConfig.engine().getLogEngineExceptions()) {
            Logger.getLogger("rife.engine").severe(message + "\n" + ExceptionUtils.getExceptionStackTrace(exception));
        }

        c.engineException(exception);

        Router router = site_;
        if (c.route() != null && c.route().router() != null) {
            router = c.route().router();
        }

        var exception_route = router.getExceptionRoute();
        if (exception_route != null) {
            try {
                c.processElement(exception_route);
                return;
            } catch (Exception ignored) {
            }
        }

        if (!RifeConfig.engine().getPrettyEngineExceptions()) {
            c.engineException(exception);

            if (exception instanceof RuntimeException) {
                throw (RuntimeException) exception;
            } else {
                throw new RuntimeException(message, exception);
            }
        }

        printExceptionDetails(exception, c.response());
    }

    private void printExceptionDetails(Throwable exception, Response response) {
        response.clearBuffer();
        response.setStatus(Context.SC_INTERNAL_SERVER_ERROR);

        TemplateFactory template_factory = null;
        if (response.isContentTypeSet()) {
            var content_type = response.getContentType();
            if (content_type.startsWith("text/xml") ||
                content_type.startsWith("application/xhtml+xml")) {
                template_factory = TemplateFactory.XML;
                response.setContentType("text/xml");
            }
        }
        if (null == template_factory) {
            template_factory = TemplateFactory.HTML;
            response.setContentType("text/html");
        }

        // pretty exception formatting and outputting instead of the default servlet
        // engine's formatting
        var template = template_factory.get("errors.rife.engine_error");
        template.setValue("exceptions", ExceptionFormattingUtils.formatExceptionStackTrace(exception, template));
        template.setValue("RIFE_VERSION", template.getEncoder().encode(Version.getVersion()));

        response.print(template.getContent());
    }

    // a site runner without a port has none to show
    private static String host(Request request) {
        var port = request.getServerPort();
        return request.getServerName() + (port < 0 ? "" : ":" + port) + request.getContextPath();
    }

    // every segment can have path parameters, like /a;x=1/b
    static String stripPathParameters(String url) {
        if (url.indexOf(';') == -1) {
            return url;
        }

        var segments = StringUtils.split(url, "/");
        for (var i = 0; i < segments.size(); i++) {
            var segment = segments.get(i);
            var parameters_index = segment.indexOf(';');
            if (parameters_index != -1) {
                segments.set(i, segment.substring(0, parameters_index));
            }
        }
        return String.join("/", segments);
    }
}
