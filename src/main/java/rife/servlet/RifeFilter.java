/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.servlet;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import rife.config.RifeConfig;
import rife.database.Datasource;
import rife.engine.Gate;
import rife.engine.Site;
import rife.engine.exceptions.InvalidFormException;
import rife.engine.exceptions.MultipartFileErrorException;
import rife.engine.exceptions.MultipartFileTooBigException;
import rife.engine.exceptions.MultipartFilesTooBigException;
import rife.engine.exceptions.MultipartInvalidUploadDirectoryException;
import rife.engine.exceptions.MultipartRequestException;
import rife.ioc.HierarchicalProperties;
import rife.scheduler.Scheduler;
import rife.tools.FileUtils;

import java.io.IOException;

/**
 * Servlet filter implementation that initializes a RIFE2 site and handles
 * servlet requests and responses.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.0
 */
public class RifeFilter implements Filter {
    public static String RIFE_SITE_CLASS_NAME = "rifeSiteClass";

    private final Gate gate_ = new Gate();
    private String gateUrl_ = null;

    /**
     * This method can be overridden to set up hierarchical properties
     * for your RIFE2 filter implementation without being limited by
     * the servlet API filter parameters only being strings.
     * <p>
     * By default, this method does nothing.
     *
     * @param properties the properties to set up
     * @since 1.1
     */
    public void setupProperties(HierarchicalProperties properties) {
        // no-op
    }

    /**
     * Initialize the filter without a {@code web.xml} filter config, for example
     * for RIFE2's embedded web server
     *
     * @param properties the properties to use for the site
     * @param site       the site to use for the requests
     * @since 1.1
     */
    public final void init(HierarchicalProperties properties, Site site) {
        setupProperties(properties);
        gate_.setup(properties, site);
    }

    @Override
    public final void init(FilterConfig config)
    throws ServletException {
        var classloader = getClass().getClassLoader();

        // set up the properties
        var properties = new HierarchicalProperties().parent(HierarchicalProperties.createSystemInstance());

        var context = config.getServletContext();
        var names = context.getInitParameterNames();
        String name;
        while (names.hasMoreElements()) {
            name = names.nextElement();
            properties.put(name, context.getInitParameter(name));
        }

        names = config.getInitParameterNames();
        while (names.hasMoreElements()) {
            name = names.nextElement();
            properties.put(name, config.getInitParameter(name));
        }

        // create the site instance
        var site_classname = config.getInitParameter(RIFE_SITE_CLASS_NAME);
        if (site_classname != null) {
            try {
                var site_class = classloader.loadClass(site_classname);
                setupProperties(properties);
                gate_.setup(properties, (Site) site_class.getDeclaredConstructor().newInstance());
            } catch (Throwable e) {
                throw new ServletException(e);
            }
        }
    }

    @Override
    public final void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
    throws IOException, ServletException {
        if (request instanceof HttpServletRequest http_servlet_request &&
            response instanceof HttpServletResponse http_servlet_response) {
            try {
                var request_uri = http_servlet_request.getRequestURI();
                var extension = FileUtils.getExtension(request_uri);

                // create the servlet path
                if (null == gateUrl_) {
                    var context_path = http_servlet_request.getContextPath();

                    // ensure a valid context path
                    if (context_path != null &&
                        !context_path.equals(".") &&
                        !context_path.equals("/")) {
                        gateUrl_ = context_path;
                    } else {
                        gateUrl_ = "";
                    }
                }

                // check if the url matches one of the pass-through suffixes
                var pass_through = extension != null &&
                    RifeConfig.engine().getPassThroughSuffixes().contains(extension) &&
                    !gate_.hasRouteBeforePassThrough(http_servlet_request.getMethod(), gateUrl_, request_uri);

                // if not passed through, handle the request
                if (!pass_through) {
                    final var element_url = request_uri.substring(gateUrl_.length());
                    final var http_request = new HttpRequest(http_servlet_request);
                    final var http_response = new HttpResponse(http_request, http_servlet_response);
                    try {
                        http_request.init();
                        if (gate_.handleRequest(gateUrl_, element_url, http_request, http_response)) {
                            return;
                        }
                    } catch (InvalidFormException | MultipartRequestException e) {
                        // the upload directory and its files are the site's own
                        // problem, the rest is what the request sent
                        if (e instanceof MultipartInvalidUploadDirectoryException ||
                            e instanceof MultipartFileErrorException) {
                            throw e;
                        }
                        // the parameters are read before anything is written
                        http_servlet_response.sendError(e instanceof MultipartFileTooBigException || e instanceof MultipartFilesTooBigException ?
                            HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE : HttpServletResponse.SC_BAD_REQUEST);
                        return;
                    } finally {
                        http_request.closeFiles();
                    }
                }
            } catch (Throwable e) {
                throw new ServletException(e);
            }
        }

        // the browser reuses a cached static file when it reloads, unless it's told to check it first
        if (gate_.isReloading() &&
            response instanceof HttpServletResponse servlet_response) {
            servlet_response.setHeader("Cache-Control", "no-cache");
        }

        chain.doFilter(request, response);
    }

    @Override
    public final void destroy() {
        try {
            gate_.destroy();
        } finally {
            Scheduler.stopAllActiveSchedulers();
            Datasource.closeAllActiveDatasources();
        }
    }
}
