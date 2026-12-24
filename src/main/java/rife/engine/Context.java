/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import rife.config.RifeConfig;
import rife.continuations.ContinuationConfigRuntime;
import rife.continuations.ContinuationContext;
import rife.continuations.exceptions.ContinuationsNotActiveException;
import rife.continuations.exceptions.PauseException;
import rife.engine.exceptions.*;
import rife.forms.FormBuilder;
import rife.ioc.HierarchicalProperties;
import rife.servlet.ServletUtils;
import rife.template.Template;
import rife.template.TemplateFactory;
import rife.template.exceptions.TemplateException;
import rife.tools.ArrayUtils;
import rife.tools.BeanUtils;
import rife.tools.StringUtils;
import rife.json.Json;
import rife.tools.exceptions.BeanUtilsException;
import rife.validation.ConstrainedUtils;
import rife.validation.Validated;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.beans.PropertyDescriptor;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * This class provides the context for the current HTTP request.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.0
 */
public class Context {
    public static final boolean DEFAULT_BOOLEAN = false;
    public static final int DEFAULT_INTEGER = 0;
    public static final long DEFAULT_LONG = 0L;
    public static final double DEFAULT_DOUBLE = 0.0d;
    public static final float DEFAULT_FLOAT = 0.0f;

    /**
     * Status code (304) indicating that a conditional GET operation found that the resource was available and not modified.
     */
    public static final int SC_NOT_MODIFIED = 304;

    /**
     * Status code (301) indicating that the resource has permanently moved to the location in the response.
     *
     * @since 1.11.0
     */
    public static final int SC_MOVED_PERMANENTLY = 301;

    /**
     * Status code (308) indicating that the resource has permanently moved to the location in the response,
     * and that the request method must not change.
     *
     * @since 1.11.0
     */
    public static final int SC_PERMANENT_REDIRECT = 308;


    /**
     * Status code (401) indicating that the request needs authentication.
     *
     * @since 1.11.0
     */
    public static final int SC_UNAUTHORIZED = 401;


    /**
     * Status code (403) indicating the server understood the request but refused to fulfill it.
     */
    public static final int SC_FORBIDDEN = 403;


    /**
     * Status code (500) indicating an error inside the HTTP server which prevented it from fulfilling the request.
     */
    public static final int SC_INTERNAL_SERVER_ERROR = 500;

    private final String gateUrl_;
    private final Site site_;
    private final Request request_;
    private final Response response_;
    private final RouteMatch routeMatch_;
    private final Map<String, String[]> parametersIn_;
    private Map<String, String[]> parametersOut_;
    private Throwable engineException_;

    private Route processedRoute_ = null;
    private SseConnection sseConnection_ = null;
    private String csrfToken_ = null;
    private String csrfIdentity_ = null;
    private Set<String> variedHeaders_ = null;
    private Map<String, LinkedHashMap<String, Object>> hxTriggers_ = null;
    private Element processedElement_ = null;

    Context(String gateUrl, Site site, Request request, Response response, RouteMatch routeMatch) {
        gateUrl_ = gateUrl;
        site_ = site;
        request_ = request;
        response_ = response;
        routeMatch_ = routeMatch;

        var params = new LinkedHashMap<>(request_.getParameters());
        if (routeMatch_ != null) {
            if (routeMatch_.route().pathInfoHandling().type() == PathInfoType.MAP) {
                for (var mapping : routeMatch_.route().pathInfoHandling().mappings()) {
                    var matcher = mapping.matcher(pathInfo());
                    if (matcher.matches()) {
                        var parameters = mapping.parameters();
                        var groups = mapping.groups();
                        for (var i = 0; i < parameters.size(); i++) {
                            params.put(parameters.get(i), new String[]{matcher.group(groups.get(i))});
                        }
                        break;
                    }
                }
            }
        }
        parametersIn_ = params;
        parametersOut_ = null;
    }

    void process() {
        if (routeMatch_ == null) {
            return;
        }

        if (RifeConfig.engine().getGlobalNoCacheHeaders()) {
            preventCaching();
        }

        var route = routeMatch_.route();

        try {
            // establishing an SSE connection ends the element chain, since
            // the output of later elements would corrupt the event stream
            for (var before_route : route.router().before_) {
                processElement(before_route);
                if (sseConnection_ != null) {
                    return;
                }
            }

            processElement(route);

            for (var after_route : route.router().after_) {
                if (sseConnection_ != null) {
                    return;
                }
                processElement(after_route);
            }
        } catch (RespondException ignored) {
            // processing is over, just send the current response
        } catch (PauseException e) {
            handlePause(e);
        } catch (Exception e) {
            throw new EngineException(e);
        }
    }

    void processElement(Route route)
    throws Exception {
        parametersOut_ = null;

        // try to set up a continuation context and try to
        // retrieve the element instance that belongs to it
        var element = setupContinuationContext(route);

        // if not element can be obtained from a continuation,
        // get a new instance from the route
        if (element == null) {
            element = route.obtainElementInstance(this);
        }

        route.prepareElementInstance(element, this);

        processedRoute_ = route;
        processedElement_ = element;
        response_.setLastElement(element);

        // process the element with this context
        var resumed_context = ContinuationContext.getActiveContext();
        var paused = false;
        try {
            element.process(this);
        } catch (NextException ignored) {
            // this element is done processing
            // move on to the next one
        } catch (PauseException e) {
            paused = true;
            throw e;
        } finally {
            if (!paused) {
                // a finished execution can't be resumed, links on its last
                // page start the element again from a new instance
                if (resumed_context != null &&
                    resumed_context.getContinuable() == element) {
                    site_.continuationManager_.removeContext(resumed_context.getId());
                }
            }
            route.finalizeElementInstance(element, this);
            ContinuationConfigRuntime.clearActiveConfigRuntime();
            ContinuationContext.clearActiveContext();
        }
    }

    private Element setupContinuationContext(Route route)
    throws Exception {
        // continuations are only supported on element class routes, not element instance routes
        if (route instanceof RouteInstance) {
            return null;
        }

        Element element = null;

        // only the element that a continuation belongs to resumes it, resuming
        // gives it a new id, which would hide it from that element when
        // a before route resumes it first
        var resume_id = parameter(SpecialParameters.CONT_ID);
        var existing_context = site_.continuationManager_.getContext(resume_id);
        if (existing_context != null &&
            existing_context.getContinuable() != null &&
            route.getElementClass() == existing_context.getContinuable().getClass()) {
            var continuation_context = site_.continuationManager_.resumeContext(resume_id);
            if (continuation_context != null) {
                ContinuationContext.setActiveContext(continuation_context);
                updatedTemplatesInContinuation(continuation_context);

                element = (Element) continuation_context.getContinuable();
            }
        }

        ContinuationConfigRuntime.setActiveConfigRuntime(site_.continuationManager_.getConfigRuntime());

        return element;
    }

    private void updatedTemplatesInContinuation(ContinuationContext continuationContext)
    throws Exception {
        var local_stack = continuationContext.getLocalStack();
        for (int i = 0; i < local_stack.getReferenceStackSize(); ++i) {
            var reference = local_stack.getReference(i);
            if (reference instanceof Template t) {
                t.removeGeneratedValues();
                t.setAttribute(Context.class.getName(), this);
            }
        }
        var local_vars = continuationContext.getLocalVars();
        for (int i = 0; i < local_vars.getReferenceStackSize(); ++i) {
            var reference = local_vars.getReference(i);
            if (reference instanceof Template t) {
                t.removeGeneratedValues();
                t.setAttribute(Context.class.getName(), this);
            }
        }

        var continuable = continuationContext.getContinuable();
        Class klass = continuable.getClass();
        while (klass != null && klass != Element.class) {
            for (var field : klass.getDeclaredFields()) {
                field.setAccessible(true);

                if (Modifier.isStatic(field.getModifiers()) ||
                    Modifier.isFinal(field.getModifiers()) ||
                    Modifier.isTransient(field.getModifiers())) {
                    continue;
                }

                if (Template.class.isAssignableFrom(field.getType())) {
                    var t = (Template) field.get(continuable);
                    t.removeGeneratedValues();
                    t.setAttribute(Context.class.getName(), this);
                }
            }

            klass = klass.getSuperclass();
        }
    }

    private void handlePause(PauseException e) {
        // register context
        var continuation_context = e.getContext();
        site_.continuationManager_.addContext(continuation_context);
    }

    Route processedRoute() {
        return processedRoute_;
    }

    Element processedElement() {
        return processedElement_;
    }

    void engineException(Throwable exception) {
        engineException_ = exception;
    }

    /**
     * The active site this context is executing in.
     *
     * @return the currently active site
     * @since 1.0
     */
    public Site site() {
        return site_;
    }

    /**
     * The request of this context.
     * <p>
     * Most request methods have direct counterparts in the context for
     * easier and more convenient usage.
     *
     * @return this context's request
     * @since 1.0
     */
    public Request request() {
        return request_;
    }

    /**
     * The response of this context.
     * <p>
     * Most response methods have direct counterparts in the context for
     * easier and more convenient usage.
     *
     * @return this context's response
     * @since 1.0
     */
    public Response response() {
        return response_;
    }

    /**
     * The pathinfo that was captured or matched.
     * <p>
     * The slash separated between the route path in the pathinfo will
     * have been stripped already.
     *
     * @return the captured or matching pathinfo; or
     * {@code null} if no pathinfo was captured or matched
     * @since 1.0
     */
    public String pathInfo() {
        if (routeMatch_ != null && routeMatch_.pathInfo() != null) {
            return routeMatch_.pathInfo();
        }

        return null;
    }

    /**
     * The route of this context.
     *
     * @return this context's route; or
     * {@code null} if the context doesn't belong to a specific route
     * @since 1.0
     */
    public Route route() {
        if (routeMatch_ == null) {
            return null;
        }
        return routeMatch_.route();
    }

    /**
     * The router in which this context's route was defined.
     *
     * @return this context's route's router; or
     * {@code null} if the context doesn't belong to a specific route
     * @since 1.0
     */
    public Router router() {
        var route = route();
        if (route == null) {
            return null;
        }
        return route.router();
    }

    /**
     * The hierarchical properties accessible to this context.
     *
     * @return this context's hierarchical properties; or
     * {@code null} if those properties can't be found
     * @since 1.0
     */
    public HierarchicalProperties properties() {
        var router = router();
        if (router == null) {
            return null;
        }
        return router.properties();
    }

    /**
     * Retrieve a property from this context's {@code HierarchicalProperties}.
     * An empty value is returned as it's stored, use {@link #hasProperty}
     * to check that it's set.
     *
     * @return the requested property; or {@code null} if it doesn't exist
     * @since 1.0
     */
    public Object property(String name) {
        var properties = properties();
        if (null == properties) {
            return null;
        }
        return properties.getValue(name);
    }

    /**
     * Checks whether a property in this context's {@code HierarchicalProperties}
     * has a value. A property with an empty value counts as not set, like it
     * does for {@link HierarchicalProperties#getValueString(String, String)}.
     *
     * @return {@code true} if the property has a value; or {@code false} otherwise
     * @see HierarchicalProperties#hasValue
     * @since 1.0
     */
    public boolean hasProperty(String name) {
        var properties = properties();
        if (null == properties) {
            return false;
        }
        return properties.hasValue(name);
    }

    /**
     * Returns a collection of the names in this context's {@code HierarchicalProperties}.
     *
     * @return the requested collection of names
     * @since 1.0
     */
    public Collection<String> propertyNames() {
        var properties = properties();
        if (null == properties) {
            return Collections.emptyList();
        }
        return properties.getNames();
    }

    /**
     * Pauses the execution of the element and creates a new continuation.
     * <p>The next request will resume exactly at the same location with a
     * completely restored call stack and variable stack.
     *
     * @since 1.0
     */
    public final void pause() {
        // this is deliberately empty since the continuation support
        // rewrites method calls to pause
        throw new ContinuationsNotActiveException();
    }

    /**
     * Indicates whether a continuation identifier is available
     *
     * @return {@code true} when a continuation identifier is available; or
     * <p>{@code false} otherwise
     * @since 1.0
     */
    public boolean hasContinuationId() {
        return ContinuationContext.getActiveContextId() != null;
    }

    /**
     * Returns the unique identifier of the current continuation.
     *
     * @return the unique identifier of the current continuation; or
     * <p>{@code null} if no continuation is active
     * @since 1.0
     */
    public String continuationId() {
        return ContinuationContext.getActiveContextId();
    }

    /**
     * Prints the string representation of an object to the request text
     * output. The string representation will be created through a
     * {@code String.valueOf(value)} call.
     *
     * @param object the object that will be output
     * @throws EngineException           if an error occurs during the output
     *                                   of the content
     * @throws SseOutputRefusedException when an SSE connection has been
     *                                   established for this request
     * @see #print(Template)
     * @since 1.0
     */
    public void print(Object object)
    throws EngineException {
        ensureNoSseConnection();
        response_.print(object);
    }

    /**
     * Prints an object to the response as JSON.
     * <p>If no response content type was set yet, it will be
     * {@code application/json}. The status of the response stays what it is,
     * so an error can have a body too:
     * <pre>c.setStatus(404);
     * c.printJson(Map.of("error", "There's no such product"));</pre>
     *
     * @param value the object to print, anything that
     *              {@link Json#toString(Object)} accepts, like beans, records,
     *              maps and collections of them
     * @throws EngineException           if an error occurs during the output
     *                                   of the content
     * @throws SseOutputRefusedException when an SSE connection has been
     *                                   established for this request
     * @see #print(Object)
     * @since 1.11.0
     */
    public void printJson(Object value)
    throws EngineException {
        ensureNoSseConnection();
        var json = Json.toString(value);
        if (!response_.isContentTypeSet()) {
            response_.setContentType("application/json");
        }
        response_.print(json);
    }

    private void ensureNoSseConnection() {
        if (sseConnection_ != null) {
            throw new SseOutputRefusedException();
        }
    }

    /**
     * Prints a template to the response.
     * <p>If no response content type was set yet, the template's content
     * type will be used.
     * <p>Printing a template will automatically process all the filtered
     * tags.
     * <p>Printing a template instead of the string representation of its
     * content has many advantages, the biggest one being that the out-of-container
     * testing API will have access to this template instance, allowing you
     * to assert of value content, instead of having to parse a response.
     *
     * @param template the template to print, nothing is printed when it's
     *                 {@code null}
     * @throws TemplateException          if an error occurs while processing
     *                                    the template
     * @throws EngineException            if an error occurs during the output
     *                                    of the content
     * @throws SseOutputRefusedException  when an SSE connection has been
     *                                    established for this request
     * @see #processTemplate(Template)
     * @since 1.0
     */
    public void print(Template template)
    throws TemplateException {
        if (prepareForPrint(template)) {
            // print the element contents with the auto-generated values
            response_.print(template);
        }
    }

    /**
     * Processes the filtered tags of a template, like printing it would,
     * without printing it.
     * <p>This fills in the values that the engine provides, like
     * {@code route:}, {@code webapp:}, {@code context:} and {@code param:}
     * tags. You need this when a template is embedded in another one as a
     * value, since its content is generated at that moment and only the
     * template that is printed is processed otherwise:
     * <pre>board.setValue("card", c.processTemplate(card));
     *
     * for (var item : items) {
     *     card.setValue("title", item.title());
     *     board.appendValue("cards", c.processTemplate(card));
     * }</pre>
     * <p>The response isn't touched, its content type isn't set either.
     * Processing the same template again only fills in the values that
     * aren't set yet.
     *
     * @param template the template to process
     * @return the provided template; or
     * <p>{@code null} if the provided template was {@code null}
     * @throws TemplateException if an error occurs while processing the template
     * @see #print(Template)
     * @since 1.11.0
     */
    public Template processTemplate(Template template)
    throws TemplateException {
        if (null == template) {
            return null;
        }

        if (!template.hasAttribute(Context.class.getName())) {
            template.setAttribute(Context.class.getName(), this);
        }

        new EngineTemplateProcessor(this, template).processTemplate();

        return template;
    }

    private boolean prepareForPrint(Template template)
    throws TemplateException {
        ensureNoSseConnection();

        if (null == template) {
            return false;
        }

        processTemplate(template);

        if (!response_.isContentTypeSet()) {
            var content_type = template.getDefaultContentType();
            if (null == content_type) {
                content_type = RifeConfig.engine().getDefaultContentType();
            }

            response_.setContentType(content_type);
        }

        return true;
    }

    /**
     * Prints a single named block of a template to the response.
     * <p>The filtered tags of the template (values, routes, application and
     * context tags) will be processed like with {@link #print(Template)},
     * but only the content of the requested block will be written out. This
     * makes it easy to send HTML fragments to htmx and other hypermedia
     * libraries.
     * <p>If you want to serve the full page on a normal request and only a
     * block on an htmx request, you should use {@link #printHtmxFragment}
     * instead. It makes that choice for you and, unlike a plain {@link
     * #isHxRequest()} check, it still serves the full page when htmx restores
     * a page from its history. Use this method when you specifically want a
     * block, for instance for an htmx out-of-band update. Give the root
     * element of the block an {@code hx-swap-oob} attribute in the template
     * and print it after the main content, so that htmx swaps it in where it
     * belongs.
     * <pre>c.print(mainTemplate);          // the primary swap
     * c.printBlock(mainTemplate, "cartBadge"); // an hx-swap-oob block, updated too</pre>
     *
     * @param template the template whose block should be printed
     * @param blockId  the id of the block to print
     * @throws TemplateException          if an error occurs while processing
     *                                    the template
     * @throws EngineException            if an error occurs during the output
     * @throws SseOutputRefusedException  when an SSE connection has been
     *                                    established for this request
     * @see #printHtmxFragment
     * @see #print(Template)
     * @since 1.10
     */
    public void printBlock(Template template, String blockId)
    throws TemplateException {
        if (prepareForPrint(template)) {
            response_.printBlock(template, blockId);
        }
    }

    /**
     * Prints a template as a full page or as one of its blocks, depending on
     * whether the request came from htmx.
     * <p>This makes it possible for one element to serve both with a single
     * call: on a normal request the entire template will be printed with
     * {@link #print(Template)}, and on an {@link #isHxRequest() htmx request}
     * only the named block will be printed with {@link #printBlock}. When you
     * pair it with a block value ({@code <!--bv blockId-->}), the same element
     * handles the full page and the fragment without any branching of its own:
     * <pre>get("/books", c -&gt; {
     *     var t = c.template("books");
     *     // ... fill it ...
     *     c.printHtmxFragment(t, "list");   // full page normally, just the list to htmx
     * });</pre>
     * <p>An htmx {@link #isHxHistoryRestoreRequest() history restoration
     * request} will always get the full page, since htmx replaces the whole
     * document when it restores from history and a fragment would break the
     * back and forward navigation.
     * <p>Since the response differs depending on these headers, this method
     * also adds {@code HX-Request} and {@code HX-History-Restore-Request} to
     * the {@code Vary} header of the response, so that a cache never serves
     * the full page to an htmx request or the other way around. That's why
     * it's better to use this method than your own {@link #isHxRequest()}
     * check, you can't forget about history restoration or the {@code Vary}
     * header.
     *
     * @param template the template to print
     * @param blockId  the id of the block to send on an htmx request
     * @throws TemplateException          if an error occurs while processing
     *                                    the template
     * @throws EngineException            if an error occurs during the output
     * @throws SseOutputRefusedException  when an SSE connection has been
     *                                    established for this request
     * @see #isHxRequest()
     * @see #printBlock
     * @see #print(Template)
     * @see #varyOn
     * @since 1.10
     */
    public void printHtmxFragment(Template template, String blockId)
    throws TemplateException {
        // the response differs on both headers, so a cache has to take them
        // into account, and here it's always correct to vary on them
        varyOn("HX-Request", "HX-History-Restore-Request");
        if (isHxRequest() && !isHxHistoryRestoreRequest()) {
            printBlock(template, blockId);
        } else {
            print(template);
        }
    }

    /**
     * Retrieves the context that was stored in a template attribute.
     * <p>Each template that was obtained through a context, automatically
     * has the context store itself in the template as an attribute.
     * This convenience method makes it easy to retrieve that context
     * elsewhere.
     *
     * @return the current context stored in a template attribute.
     * @since 1.8.0
     */
    public static Context fromTemplate(Template template) {
        return (Context)template.getAttribute(Context.class.getName());
    }

    /**
     * Instantiates an HTML template with the name corresponding to the
     * identifier of this route's element.
     * <p>For lambda elements, this will be the path of the route and
     * for class elements this will be the shortened uncapitalized name
     * of the class.
     *
     * @return the HTML template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #template(String)
     * @see #template(String, String)
     * @since 1.0
     */
    public Template template()
    throws TemplateException {
        if (routeMatch_ == null) {
            return null;
        }
        return template(routeMatch_.route().defaultElementId(), null);
    }

    /**
     * Instantiates an HTML template with a given name.
     *
     * @param name the template name
     * @return the HTML template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #template
     * @see #template(String, String)
     * @since 1.0
     */
    public Template template(String name)
    throws TemplateException {
        return template(name, null);
    }

    /**
     * Instantiates an HTML template with a given name and encoding.
     *
     * @param name     the template name
     * @param encoding the template's encoding
     * @return the HTML template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #template(String)
     * @see #template(String, String)
     * @since 1.0
     */
    public Template template(String name, String encoding)
    throws TemplateException {
        if (null == name) throw new IllegalArgumentException("name can't be null.");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty.");

        var template = TemplateFactory.HTML.get(name, encoding);
        template.setAttribute(Context.class.getName(), this);
        return template;
    }

    /**
     * Instantiates a TXT template with the name corresponding to the
     * identifier of this route's element.
     * <p>For lambda elements, this will be the path of the route and
     * for class elements this will be the shortened uncapitalized name
     * of the class.
     *
     * @return the TXT template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateTxt(String)
     * @see #templateTxt(String, String)
     * @since 1.0
     */
    public Template templateTxt()
    throws TemplateException {
        return templateTxt(routeMatch_.route().defaultElementId(), null);
    }

    /**
     * Instantiates a TXT template with a given name.
     *
     * @param name the template name
     * @return the TXT template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateTxt
     * @see #templateTxt(String, String)
     * @since 1.0
     */
    public Template templateTxt(String name)
    throws TemplateException {
        return templateTxt(name, null);
    }

    /**
     * Instantiates a TXT template with a given name and encoding.
     *
     * @param name     the template name
     * @param encoding the template's encoding
     * @return the TXT template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateTxt(String)
     * @see #templateTxt(String, String)
     * @since 1.0
     */
    public Template templateTxt(String name, String encoding)
    throws TemplateException {
        if (null == name) throw new IllegalArgumentException("name can't be null.");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty.");

        var template = TemplateFactory.TXT.get(name, encoding);
        template.setAttribute(Context.class.getName(), this);
        return template;
    }

    /**
     * Instantiates an XML template with the name corresponding to the
     * identifier of this route's element.
     * <p>For lambda elements, this will be the path of the route and
     * for class elements this will be the shortened uncapitalized name
     * of the class.
     *
     * @return the XML template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateXml(String)
     * @see #templateXml(String, String)
     * @since 1.0
     */
    public Template templateXml()
    throws TemplateException {
        return templateXml(routeMatch_.route().defaultElementId(), null);
    }

    /**
     * Instantiates an XML template with a given name.
     *
     * @param name the template name
     * @return the XML template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateXml
     * @see #templateXml(String, String)
     * @since 1.0
     */
    public Template templateXml(String name)
    throws TemplateException {
        return templateXml(name, null);
    }

    /**
     * Instantiates an XML template with a given name and encoding.
     *
     * @param name     the template name
     * @param encoding the template's encoding
     * @return the XML template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateXml(String)
     * @see #templateXml(String, String)
     * @since 1.0
     */
    public Template templateXml(String name, String encoding)
    throws TemplateException {
        if (null == name) throw new IllegalArgumentException("name can't be null.");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty.");

        var template = TemplateFactory.XML.get(name, encoding);
        template.setAttribute(Context.class.getName(), this);
        return template;
    }

    /**
     * Instantiates an JSON template with the name corresponding to the
     * identifier of this route's element.
     * <p>For lambda elements, this will be the path of the route and
     * for class elements this will be the shortened uncapitalized name
     * of the class.
     *
     * @return the JSON template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateJson(String)
     * @see #templateJson(String, String)
     * @since 1.0
     */
    public Template templateJson()
    throws TemplateException {
        return templateJson(routeMatch_.route().defaultElementId(), null);
    }

    /**
     * Instantiates an JSON template with a given name.
     *
     * @param name the template name
     * @return the JSON template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateJson
     * @see #templateJson(String, String)
     * @since 1.0
     */
    public Template templateJson(String name)
    throws TemplateException {
        return templateJson(name, null);
    }

    /**
     * Instantiates an JSON template with a given name and encoding.
     *
     * @param name     the template name
     * @param encoding the template's encoding
     * @return the JSON template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateJson(String)
     * @see #templateJson(String, String)
     * @since 1.0
     */
    public Template templateJson(String name, String encoding)
    throws TemplateException {
        if (null == name) throw new IllegalArgumentException("name can't be null.");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty.");

        var template = TemplateFactory.JSON.get(name, encoding);
        template.setAttribute(Context.class.getName(), this);
        return template;
    }

    /**
     * Instantiates an SVG template with the name corresponding to the
     * identifier of this route's element.
     * <p>For lambda elements, this will be the path of the route and
     * for class elements this will be the shortened uncapitalized name
     * of the class.
     *
     * @return the SVG template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateSvg(String)
     * @see #templateSvg(String, String)
     * @since 1.0
     */
    public Template templateSvg()
    throws TemplateException {
        return templateSvg(routeMatch_.route().defaultElementId(), null);
    }

    /**
     * Instantiates an SVG template with a given name.
     *
     * @param name the template name
     * @return the SVG template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateSvg
     * @see #templateSvg(String, String)
     * @since 1.0
     */
    public Template templateSvg(String name)
    throws TemplateException {
        return templateSvg(name, null);
    }

    /**
     * Instantiates an SVG template with a given name and encoding.
     *
     * @param name     the template name
     * @param encoding the template's encoding
     * @return the SVG template if it was found.
     * @throws TemplateException when an error occurred instantiating the template
     * @see #templateSvg(String)
     * @see #templateSvg(String, String)
     * @since 1.0
     */
    public Template templateSvg(String name, String encoding)
    throws TemplateException {
        if (null == name) throw new IllegalArgumentException("name can't be null.");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty.");

        var template = TemplateFactory.SVG.get(name, encoding);
        template.setAttribute(Context.class.getName(), this);
        return template;
    }

    /**
     * Retrieves the URL portion that corresponds to the entrance gate
     * of the RIFE2 web engine, this is usually equivalent with the HTTP request
     * context path.
     *
     * @return the URL of the web engine gate
     * @since 1.0
     */
    public String gateUrl() {
        return gateUrl_;
    }

    /**
     * Returns the root URL of the server that is running this web
     * applications.
     * <p>This includes the protocol, the server name and the server port, for
     * example: {@code http://www.somehost.com:8080}.
     *
     * @param port the server port to use, or
     *             {@code -1} to use the sane port as the active request
     * @return the server's root url
     * @since 1.0
     */
    public String serverRootUrl(int port) {
        return request_.getServerRootUrl(port);
    }

    /**
     * Returns the root URL of this web application.
     * <p>This includes the protocol, the server name and the server port, and
     * the gate URL.
     *
     * @return this web application's root URL
     * @since 1.0
     */
    public String webappRootUrl() {
        return webappRootUrl(-1);
    }

    /**
     * Returns the root URL of this web application.
     * <p>This includes the protocol, the server name and the server port, and
     * the gate URL.
     *
     * @param port the server port to use, or
     *             {@code -1} to use the sane port as the active request
     * @return this web application's root URL
     * @since 1.0
     */
    public String webappRootUrl(int port) {
        var webapp_root = new StringBuilder();
        webapp_root.append(serverRootUrl(port));
        var gate_url = gateUrl();
        if (!gate_url.startsWith("/")) {
            webapp_root.append('/');
        }
        webapp_root.append(gate_url);
        if (!gate_url.isEmpty() &&
            !gate_url.endsWith("/")) {
            webapp_root.append('/');
        }

        return webapp_root.toString();
    }

    /**
     * Start building a URL towards a particular route.
     * <p>
     * The result is a {@see UrlBuilder} instance that can be used for
     * further customization of the URL, if needed.
     *
     * @param route the target route
     * @return an instance of {@see UrlBuilder}
     * @since 1.0
     */
    public UrlBuilder urlFor(Route route) {
        return new UrlBuilder(this, route);
    }

    /**
     * Retrieves the exception that was triggered during the RIFE2 web
     * engine execution.
     *
     * @return the triggered exception; or
     * <p>{@code null} if no exception was triggered
     * @since 1.0
     */
    public Throwable engineException() {
        return engineException_;
    }

    /**
     * Sets a select box option, a radio button or a checkbox to selected or
     * checked.
     * <p>This method delegates all logic to the {@link
     * rife.forms.FormBuilder#selectParameter(Template, String, String[])}
     * method of the provided template instance.
     *
     * @param template the template instance where the selection should happen
     * @param name     the name of the parameter
     * @param values   the values that should be selected or checked
     * @return a list with the identifiers of the template values that have
     * been set, this is never {@code null}, when no values are set an
     * empty list is returned
     * @see FormBuilder
     * @see FormBuilder#selectParameter
     * @since 1.0
     */
    public Collection<String> selectParameter(Template template, String name, String[] values) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");
        if (null == name) throw new IllegalArgumentException("name can't be null.");
        if (name.isEmpty()) throw new IllegalArgumentException("name can't be empty.");

        var form_builder = template.getFormBuilder();
        if (null == form_builder) {
            return Collections.emptyList();
        }

        return form_builder.selectParameter(template, name, values);
    }

    /**
     * Generates a form that corresponds to a bean instance.
     *
     * @param template     the template instance where the generation should
     *                     happen
     * @param beanInstance the instance of the bean that should be used to
     *                     generate the form
     * @see FormBuilder
     * @see #generateForm(Template, Object, String)
     * @see #generateEmptyForm(Template, Class, String)
     * @see #removeForm(Template, Class)
     * @since 1.0
     */
    public void generateForm(Template template, Object beanInstance) {
        generateForm(template, beanInstance, null);
    }

    /**
     * Generates a form that corresponds to a bean instance.
     * <p>This method delegates all logic to the {@link
     * rife.forms.FormBuilder#generateForm(Template, Object, Map, String)}
     * method of the provided template instance.
     *
     * @param template     the template instance where the generation should
     *                     happen
     * @param beanInstance the instance of the bean that should be used to
     *                     generate the form
     * @param prefix       the prefix that will be prepended to all bean property
     *                     names
     * @see FormBuilder
     * @see #generateEmptyForm(Template, Class, String)
     * @see #removeForm(Template, Class)
     * @since 1.0
     */
    public void generateForm(Template template, Object beanInstance, String prefix) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");
        if (null == beanInstance) throw new IllegalArgumentException("beanInstance can't be null.");

        var form_builder = template.getFormBuilder();
        if (null == form_builder) {
            return;
        }
        try {
            form_builder.removeForm(template, beanInstance.getClass(), prefix);
            form_builder.generateForm(template, beanInstance, null, prefix);
        } catch (BeanUtilsException e) {
            throw new EngineException(e);
        }
    }

    /**
     * Generates a form that corresponds to an empty instance of a bean class.
     *
     * @param template  the template instance where the generation should
     *                  happen
     * @param beanClass the class of the bean that should be used to generate
     *                  the form
     * @see FormBuilder
     * @see #generateForm(Template, Object, String)
     * @see #generateEmptyForm(Template, Class, String)
     * @see #removeForm(Template, Class)
     * @since 1.0
     */
    public void generateEmptyForm(Template template, Class beanClass) {
        generateEmptyForm(template, beanClass, null);
    }

    /**
     * Generates a form that corresponds to an empty instance of a bean class.
     * <p>An '<em>empty</em>' instance is an object that has been created by
     * calling the default constructor of the bean class, without making any
     * additional changes to it afterward.
     * <p>This method delegates all logic to the {@link
     * rife.forms.FormBuilder#generateForm(Template, Class, Map, String)}
     * method of the provided template instance.
     *
     * @param template  the template instance where the generation should
     *                  happen
     * @param beanClass the class of the bean that should be used to generate
     *                  the form
     * @param prefix    the prefix that will be prepended to all bean property
     *                  names
     * @see FormBuilder
     * @see #generateForm(Template, Object, String)
     * @see #removeForm(Template, Class)
     * @since 1.0
     */
    public void generateEmptyForm(Template template, Class beanClass, String prefix) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");
        if (null == beanClass) throw new IllegalArgumentException("beanClass can't be null.");

        var form_builder = template.getFormBuilder();
        if (null == form_builder) {
            return;
        }
        try {
            form_builder.removeForm(template, beanClass, prefix);
            form_builder.generateForm(template, beanClass, null, prefix);
        } catch (BeanUtilsException e) {
            throw new EngineException(e);
        }
    }

    /**
     * Removes a generated form, leaving the builder value tags empty again as
     * if this form had never been generated.
     *
     * @param template  the template instance where the form should be removed
     *                  from
     * @param beanClass the class of the bean that should be used to remove
     *                  the form
     * @see FormBuilder
     * @see #generateForm(Template, Object, String)
     * @see #generateEmptyForm(Template, Class, String)
     * @see #removeForm(Template, Class)
     * @since 1.0
     */
    public void removeForm(Template template, Class beanClass) {
        removeForm(template, beanClass, null);
    }

    /**
     * Removes a generated form, leaving the builder value tags empty again as
     * if this form had never been generated.
     * <p>This method delegates all logic to the {@link
     * FormBuilder#removeForm(Template, Class, String)}
     * method of the provided template instance.
     *
     * @param template  the template instance where the form should be removed
     *                  from
     * @param beanClass the class of the bean that should be used to remove
     *                  the form
     * @param prefix    the prefix that will be prepended to all bean property
     *                  names
     * @see FormBuilder
     * @see #generateForm(Template, Object, String)
     * @see #generateEmptyForm(Template, Class, String)
     * @since 1.0
     */
    public void removeForm(Template template, Class beanClass, String prefix) {
        if (null == template) throw new IllegalArgumentException("template can't be null.");
        if (null == beanClass) throw new IllegalArgumentException("beanClass can't be null.");

        var form_builder = template.getFormBuilder();
        if (null == form_builder) {
            return;
        }
        try {
            form_builder.removeForm(template, beanClass, prefix);
        } catch (BeanUtilsException e) {
            throw new EngineException(e);
        }
    }

    /**
     * Interrupts the execution in RIFE2 completely and defers it to the
     * servlet container.
     * <p>If RIFE2 is being run as a filter, it will execute the next filter in
     * the chain.
     * <p>If RIFE2 is being run as a servlet, the status code {@code 404: Not
     * Found} will be sent to the client.
     *
     * @throws DeferException an exception that is used to immediately interrupt the execution, don't
     *                        catch this exception
     * @since 1.0
     */
    public void defer()
    throws DeferException {
        throw new DeferException();
    }

    /**
     * Interrupts the execution in this element and redirects the client to
     * another URL.
     *
     * @param url the URL to which the request will be redirected, {@code String.valueOf()}
     *            will be called with this object, so a variety of types can be used
     * @throws RedirectException an exception that is used to immediately interrupt the execution, don't
     *                           catch this exception
     * @since 1.0
     */
    public void redirect(Object url)
    throws RedirectException {
        throw new RedirectException(url);
    }

    /**
     * Interrupts the execution in this element and redirects the client to
     * another URL.
     *
     * @param route the route to which the request will be redirected
     * @throws RedirectException an exception that is used to immediately interrupt the execution, don't
     *                           catch this exception
     * @since 1.0
     */
    public void redirect(Route route)
    throws RedirectException {
        throw new RedirectException(urlFor(route));
    }

    /**
     * Interrupts the execution in this element and permanently redirects the
     * client to another URL.
     * <p>The response status is 301 for {@code GET} and {@code HEAD} requests
     * and 308 for other request methods, so that their method is kept.
     * Clients and search engines remember permanent redirects, only use them
     * for locations that won't change back.
     *
     * @param url the URL to which the request will be redirected, {@code String.valueOf()}
     *            will be called with this object, so a variety of types can be used
     * @throws RedirectException an exception that is used to immediately interrupt the execution, don't
     *                           catch this exception
     * @since 1.11.0
     */
    public void redirectPermanent(Object url)
    throws RedirectException {
        throw new RedirectException(url, permanentRedirectStatus());
    }

    /**
     * Interrupts the execution in this element and permanently redirects the
     * client to another route.
     * <p>The response status is 301 for {@code GET} and {@code HEAD} requests
     * and 308 for other request methods, so that their method is kept.
     * Clients and search engines remember permanent redirects, only use them
     * for locations that won't change back.
     *
     * @param route the route to which the request will be redirected
     * @throws RedirectException an exception that is used to immediately interrupt the execution, don't
     *                           catch this exception
     * @since 1.11.0
     */
    public void redirectPermanent(Route route)
    throws RedirectException {
        throw new RedirectException(urlFor(route), permanentRedirectStatus());
    }

    // 301 lets clients turn other methods into GET
    private int permanentRedirectStatus() {
        var method = method();
        return method == RequestMethod.GET || method == RequestMethod.HEAD ? SC_MOVED_PERMANENTLY : SC_PERMANENT_REDIRECT;
    }

    /**
     * Interrupts the execution in this element, stops processing any other
     * element, and sends the current response directly to the client.
     *
     * @throws RespondException an exception that is used to immediately interrupt the execution, don't
     *                          catch this exception
     * @since 1.0
     */
    public void respond() {
        throw new RespondException();
    }

    /**
     * Interrupts the execution in this element, moving processing on to the
     * next element in the before/route/after chain
     *
     * @throws NextException an exception that is used to immediately interrupt the execution, don't
     *                       catch this exception
     * @since 1.0
     */
    public void next() {
        throw new NextException();
    }

    /**
     * Sets up the current response to prevent all caching of the response by
     * the client.
     *
     * @since 1.0
     */
    public void preventCaching() {
        ServletUtils.preventCaching(response_);
    }

    /**
     * Returns the HTTP {@code RequestMethod} with which this context's request was made.
     *
     * @return the {@code RequestMethod} of this context's request
     * @since 1.0
     */
    public RequestMethod method() {
        return request_.getMethod();
    }

    /**
     * Retrieves the parameters that were sent to this context.
     *
     * @return a {@code Map} with all the parameter names and values
     * @since 1.0
     */
    public Map<String, String[]> parameters() {
        return parametersIn_;
    }

    /**
     * Checks whether a value has been provided to a parameter.
     *
     * @param name the name of the parameter
     * @return {@code true} if the parameter has a value; or
     * <p>{@code false} otherwise
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public boolean hasParameterValue(String name) {
        return parameters().containsKey(name);
    }

    /**
     * Checks whether a parameter is empty.
     *
     * @param name the name of the parameter
     * @return {@code true} if the parameter is empty; or
     * <p>{@code false} otherwise
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public boolean isParameterEmpty(String name) {
        var parameter = parameter(name);
        return null == parameter ||
            parameter.isBlank();
    }

    /**
     * Retrieves the value of a parameter.
     *
     * @param name the name of the parameter
     * @return the value of the parameter; or
     * <p>{@code null} if no value is present for this parameter
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public String parameter(String name) {
        var parameters = parameters().get(name);
        if (null == parameters) {
            return null;
        }
        return parameters[0];
    }

    /**
     * Retrieves the value of a parameter and returns a default value if no
     * parameter value is present
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present
     * @return the parameter value; or
     * <p>the default value if no parameter value is present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public String parameter(String name, String defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }

        return value;
    }

    /**
     * Retrieves the names of all the parameters that are present.
     *
     * @return the list with the parameter names
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @since 1.0
     */
    public Set<String> parameterNames() {
        return parameters().keySet();
    }

    /**
     * Retrieves the values of a parameter.
     *
     * @param name the name of the parameter
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterNames()
     * @since 1.0
     */
    public String[] parameterValues(String name) {
        return parameters().get(name);
    }

    /**
     * Retrieves the value of a parameter and converts it to a boolean.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code false} if no parameter value is present or if the
     * parameter value is not a valid boolean
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public boolean parameterBoolean(String name) {
        return parameterBoolean(name, DEFAULT_BOOLEAN);
    }

    /**
     * Retrieves the value of a parameter and converts it to a boolean, using
     * a default value if no parameter value is present.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present
     * @return the converted parameter value; or
     * <p>the default value if no parameter value is present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public boolean parameterBoolean(String name, boolean defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }

        return StringUtils.convertToBoolean(value);
    }

    /**
     * Retrieves the value of a parameter and converts it to an integer.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code 0} if no parameter value is present or if the parameter
     * value is not a valid integer
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public int parameterInt(String name) {
        return parameterInt(name, DEFAULT_INTEGER);
    }

    /**
     * Retrieves the value of a parameter and converts it to an integer, using
     * a default value if no parameter value is present.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present
     * @return the converted parameter value; or
     * <p>the default value if no parameter value is present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public int parameterInt(String name, int defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a parameter and converts it to a long.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code 0L} if no parameter value is present or if the parameter
     * value is not a valid long
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public long parameterLong(String name) {
        return parameterLong(name, DEFAULT_LONG);
    }

    /**
     * Retrieves the value of a parameter and converts it to a long, using a
     * default value if no parameter value is present.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present
     * @return the converted parameter value; or
     * <p>the default value if no parameter value is present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public long parameterLong(String name, long defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a parameter and converts it to a double.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code 0.0d} if no parameter value is present or if the
     * parameter value is not a valid double
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public double parameterDouble(String name) {
        return parameterDouble(name, DEFAULT_DOUBLE);
    }

    /**
     * Retrieves the value of a parameter and converts it to a double, using a
     * default value if no parameter value is present.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present
     * @return the converted parameter value; or
     * <p>the default value if no parameter value is present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public double parameterDouble(String name, double defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a parameter and converts it to a float.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code 0.0f} if no parameter value is present or if the
     * parameter value is not a valid float
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public float parameterFloat(String name) {
        return parameterFloat(name, DEFAULT_FLOAT);
    }

    /**
     * Retrieves the value of a parameter and converts it to a float, using a
     * default value if no parameter value is present.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present
     * @return the converted parameter value; or
     * <p>the default value if no parameter value is present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public float parameterFloat(String name, float defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a parameter and converts it to a date.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code null} if no parameter value is present or it isn't a date
     * @see #parameterLocalDate(String, LocalDate)
     * @since 1.11.0
     */
    public LocalDate parameterLocalDate(String name) {
        return parameterLocalDate(name, null);
    }

    /**
     * Retrieves the value of a parameter and converts it to a date, using a
     * default value if no parameter value is present.
     * <p>The value has to be in the ISO format, like {@code 2026-12-24}, which
     * is what a browser sends for a {@code date} field of a form.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present or it isn't a date
     * @return the converted parameter value; or
     * <p>the default value
     * @see #parameterLocalDate(String)
     * @since 1.11.0
     */
    public LocalDate parameterLocalDate(String name, LocalDate defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a parameter and converts it to a date with a time.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code null} if no parameter value is present or it isn't a date with a time
     * @see #parameterLocalDateTime(String, LocalDateTime)
     * @since 1.11.0
     */
    public LocalDateTime parameterLocalDateTime(String name) {
        return parameterLocalDateTime(name, null);
    }

    /**
     * Retrieves the value of a parameter and converts it to a date with a time, using a
     * default value if no parameter value is present.
     * <p>The value has to be in the ISO format, like {@code 2026-12-24T18:30}, which
     * is what a browser sends for a {@code datetime-local} field of a form.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present or it isn't a date with a time
     * @return the converted parameter value; or
     * <p>the default value
     * @see #parameterLocalDateTime(String)
     * @since 1.11.0
     */
    public LocalDateTime parameterLocalDateTime(String name, LocalDateTime defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a parameter and converts it to a time.
     *
     * @param name the name of the parameter
     * @return the converted parameter value; or
     * <p>{@code null} if no parameter value is present or it isn't a time
     * @see #parameterLocalTime(String, LocalTime)
     * @since 1.11.0
     */
    public LocalTime parameterLocalTime(String name) {
        return parameterLocalTime(name, null);
    }

    /**
     * Retrieves the value of a parameter and converts it to a time, using a
     * default value if no parameter value is present.
     * <p>The value has to be in the ISO format, like {@code 18:30}, which
     * is what a browser sends for a {@code time} field of a form.
     *
     * @param name         the name of the parameter
     * @param defaultValue the default value that will be used when no
     *                     parameter value is present or it isn't a time
     * @return the converted parameter value; or
     * <p>the default value
     * @see #parameterLocalTime(String)
     * @since 1.11.0
     */
    public LocalTime parameterLocalTime(String name, LocalTime defaultValue) {
        var value = parameter(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return LocalTime.parse(value);
        } catch (DateTimeParseException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the values of a parameter as an array of integers.
     *
     * @param name the name of the parameter
     * @return an integer array with all the parameter values; or
     * <p>{@code null} if no parameter values are present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public int[] parameterInts(String name) {
        return ArrayUtils.createIntArray(parameterValues(name));
    }

    /**
     * Retrieves the values of a parameter as an array of longs.
     *
     * @param name the name of the parameter
     * @return a long array with all the parameter values; or
     * <p>{@code null} if no parameter values are present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public long[] parameterLongs(String name) {
        return ArrayUtils.createLongArray(parameterValues(name));
    }

    /**
     * Retrieves the values of a parameter as an array of floats.
     *
     * @param name the name of the parameter
     * @return a float array with all the parameter values; or
     * <p>{@code null} if no parameter values are present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public float[] parameterFloats(String name) {
        return ArrayUtils.createFloatArray(parameterValues(name));
    }

    /**
     * Retrieves the values of a parameter as an array of doubles.
     *
     * @param name the name of the parameter
     * @return a double array with all the parameter values; or
     * <p>{@code null} if no parameter values are present
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public double[] parameterDoubles(String name) {
        return ArrayUtils.createDoubleArray(parameterValues(name));
    }

    private static <BeanType> BeanType getNewBeanInstance(Class<BeanType> beanClass)
    throws EngineException {
        BeanType bean_instance;

        try {
            bean_instance = beanClass.getDeclaredConstructor().newInstance();
        } catch (InstantiationException | NoSuchMethodException | InvocationTargetException e) {
            throw new EngineException("Can't instantiate a bean with class '" + beanClass.getName() + "'.", e);
        } catch (IllegalAccessException e) {
            throw new EngineException("No permission to instantiate a bean with class '" + beanClass.getName() + "'.", e);
        }

        return bean_instance;
    }

    /**
     * Creates an instance of a bean and populates the properties
     * with the parameter values.
     * <p>This bean is not serialized or de-serialized, each property
     * corresponds to a parameter and is individually sent by the client.
     *
     * @param beanClass the class of the bean
     * @return the populated bean instance
     * @see #parametersBean(Class, String)
     * @see #parametersBean(Object)
     * @see #parametersBean(Object, String)
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public <BeanType> BeanType parametersBean(Class<BeanType> beanClass)
    throws EngineException {
        return parametersBean(beanClass, null);
    }

    /**
     * Creates an instance of a bean and populates the properties
     * with the parameter values, taking the provided prefix into account.
     * <p>This bean is not serialized or de-serialized, each property
     * corresponds to a parameter and is individually sent by the client.
     *
     * @param beanClass the class of the bean
     * @param prefix    the prefix that will be put in front of each property
     *                  name
     * @return the populated bean instance
     * @see #parametersBean(Class)
     * @see #parametersBean(Object)
     * @see #parametersBean(Object, String)
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public <BeanType> BeanType parametersBean(Class<BeanType> beanClass, String prefix)
    throws EngineException {
        assert beanClass != null;

        var bean_instance = getNewBeanInstance(beanClass);

        try {
            var bean_properties = BeanUtils.getUppercasedBeanProperties(beanClass);

            String[] parameter_values;

            for (var parameter_name : parameterNames()) {
                parameter_values = parameterValues(parameter_name);
                if (parameter_values != null &&
                    parameter_values.length > 0) {
                    BeanUtils.setUppercasedBeanProperty(parameter_name, parameter_values, prefix, bean_properties, bean_instance, null);
                }
            }

            for (var uploaded_file_name : fileNames()) {
                var file = file(uploaded_file_name);
                BeanUtils.setUppercasedBeanProperty(uploaded_file_name, file, prefix, bean_properties, bean_instance);
            }
        } catch (BeanUtilsException e) {
            throw new EngineException(e);
        }

        return bean_instance;
    }

    /**
     * Fills the properties of an existing bean with the parameter values.
     *
     * @param bean the bean instance that will be filled
     * @see #parametersBean(Class)
     * @see #parametersBean(Class, String)
     * @see #parametersBean(Object, String)
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public void parametersBean(Object bean)
    throws EngineException {
        parametersBean(bean, null);
    }

    /**
     * Fills the properties of an existing bean with the parameter values that were sent,
     * taking the provided prefix into account.
     * <p>A parameter that is present with an empty value will reset the
     * property to the value of a new bean instance, while an absent
     * parameter will leave the property untouched.
     *
     * @param bean   the bean instance that will be filled
     * @param prefix the prefix that will be put in front of each property
     *               name
     * @see #parametersBean(Class)
     * @see #parametersBean(Class, String)
     * @see #parametersBean(Object)
     * @see #hasParameterValue(String)
     * @see #isParameterEmpty(String)
     * @see #parameter(String)
     * @see #parameter(String, String)
     * @see #parameterValues(String)
     * @see #parameterNames()
     * @since 1.0
     */
    public void parametersBean(Object bean, String prefix)
    throws EngineException {
        if (null == bean) {
            return;
        }

        try {
            var bean_properties = BeanUtils.getUppercasedBeanProperties(bean.getClass());

            String[] parameter_values;

            Object empty_bean = null;

            for (var parameter_name : parameterNames()) {
                parameter_values = parameterValues(parameter_name);
                if (null == empty_bean &&
                    (null == parameter_values ||
                        parameter_values[0].isEmpty())) {
                    empty_bean = getNewBeanInstance(bean.getClass());
                }

                BeanUtils.setUppercasedBeanProperty(parameter_name, parameter_values, prefix, bean_properties, bean, empty_bean);
            }

            for (var uploaded_file_name : fileNames()) {
                var file = file(uploaded_file_name);
                BeanUtils.setUppercasedBeanProperty(uploaded_file_name, file, prefix, bean_properties, bean);
            }
        } catch (BeanUtilsException e) {
            throw new EngineException(e);
        }
    }

    // the values of a property whose form field didn't send a parameter, a
    // boolean is a checkbox that browsers don't send when it isn't checked so
    // it becomes false, and null resets the others from a new bean instance
    private String[] absentParameterValues(String parameterName, String prefix, Map<String, PropertyDescriptor> beanProperties) {
        var property_name = parameterName;
        if (prefix != null) {
            if (!property_name.startsWith(prefix)) {
                return null;
            }
            property_name = property_name.substring(prefix.length());
        }

        var property = beanProperties.get(property_name.toUpperCase(Locale.ROOT));
        if (property != null) {
            var type = property.getPropertyType();
            if (boolean.class == type || Boolean.class == type) {
                return new String[]{"false"};
            }
        }

        return null;
    }

    /**
     * Creates an instance of a bean and populates the properties of one of
     * its validation groups with the parameter values that were sent.
     * <p>This does the same as {@link #parametersBean(Object, String, String)},
     * but with a newly created bean instance.
     *
     * @param beanClass the class of the bean
     * @param prefix    the prefix that will be put in front of each property
     *                  name, or {@code null}
     * @param group     the name of the validation group whose properties
     *                  will be populated
     * @return the populated bean instance
     * @see #parametersBean(Object, String, String)
     * @since 1.10
     */
    public <BeanType> BeanType parametersBean(Class<BeanType> beanClass, String prefix, String group)
    throws EngineException {
        assert beanClass != null;

        var bean_instance = getNewBeanInstance(beanClass);
        parametersBean(bean_instance, prefix, group);
        return bean_instance;
    }

    /**
     * Fills the properties of a validation group of an existing bean with
     * the parameter values that were sent.
     * <p>The validation group declares which properties are part of the
     * form. Only those properties will be populated, and a property whose
     * parameter is absent will be reset instead of keeping its current
     * value. A boolean property becomes {@code false}, since browsers don't
     * send checkboxes that aren't checked, and the other properties are
     * reset to the value of a new bean instance. This means that a restored
     * bean reflects exactly what the form submitted, while the properties
     * outside of the group keep their current values.
     * <p>A property with a {@code file} constraint will only be assigned from
     * file uploads, while the other properties will only be assigned from
     * regular parameter values. A file property is left untouched when no
     * file was uploaded, so an empty file input will never clear the stored
     * content.
     * <p>Since every property of the group is expected to be part of the
     * form, a group should only contain the properties that are actually
     * submitted. Controls that the browser doesn't send, like disabled ones,
     * and partial submissions of the form of a group will reset the
     * properties that didn't arrive.
     *
     * @param bean   the bean instance that will be filled
     * @param prefix the prefix that will be put in front of each property
     *               name, or {@code null}
     * @param group  the name of the validation group whose properties will
     *               be populated
     * @see #parametersBean(Class, String, String)
     * @since 1.10
     */
    public void parametersBean(Object bean, String prefix, String group)
    throws EngineException {
        if (null == group) throw new IllegalArgumentException("group can't be null.");
        if (null == bean) {
            return;
        }

        if (!(bean instanceof Validated validated)) {
            throw new EngineException("The bean class '" + bean.getClass().getName() + "' doesn't support validation groups");
        }
        var validation_group = validated.getGroup(group);
        if (null == validation_group) {
            throw new EngineException("The bean class '" + bean.getClass().getName() + "' doesn't contain the validation group '" + group + "'");
        }

        var group_properties = validation_group.getPropertyNames();
        if (null == group_properties) {
            return;
        }

        parametersBean(bean, prefix, group_properties);
    }

    /**
     * Fills a selection of the properties of an existing bean with the
     * parameter values that were sent.
     * <p>Only the provided properties will be populated, and a property
     * whose parameter is absent will be reset instead of keeping its current
     * value. A boolean property becomes {@code false}, since browsers don't
     * send checkboxes that aren't checked, and the other properties are
     * reset to the value of a new bean instance. This means that a restored
     * bean reflects exactly what the form submitted, while the properties
     * that aren't provided keep their current values.
     * <p>A property with a {@code file} constraint will only be assigned from
     * file uploads, while the other properties will only be assigned from
     * regular parameter values. A file property is left untouched when no
     * file was uploaded, so an empty file input will never clear the stored
     * content.
     * <p>Since every provided property is expected to be part of the form,
     * you should only provide the ones that are actually submitted. Controls
     * that the browser doesn't send, like disabled ones, and partial
     * submissions will reset the properties that didn't arrive.
     *
     * @param bean       the bean instance that will be filled
     * @param prefix     the prefix that will be put in front of each
     *                   property name, or {@code null}
     * @param properties the names of the properties that will be populated
     * @see #parametersBean(Object, String, String)
     * @since 1.10
     */
    public void parametersBean(Object bean, String prefix, Collection<String> properties)
    throws EngineException {
        if (null == properties) throw new IllegalArgumentException("properties can't be null.");
        if (null == bean) {
            return;
        }

        if (properties.isEmpty()) {
            return;
        }

        var constrained = ConstrainedUtils.makeConstrainedInstance(bean);

        try {
            var bean_properties = BeanUtils.getUppercasedBeanProperties(bean.getClass());

            Object empty_bean = null;

            // the provided names don't have to use the case of the bean's
            // properties, or even be properties of the bean, so they're first
            // resolved to the bean's own names, this prevents two names of the
            // same property from filling it in and emptying it again
            var selected = new LinkedHashSet<PropertyDescriptor>();
            for (var property_name : properties) {
                if (null == property_name ||
                    property_name.isEmpty()) {
                    continue;
                }
                var descriptor = bean_properties.get(property_name.toUpperCase(Locale.ROOT));
                if (descriptor != null) {
                    selected.add(descriptor);
                }
            }

            for (var descriptor : selected) {
                var canonical_name = descriptor.getName();
                var parameter_name = (null == prefix ? canonical_name : prefix + canonical_name);
                var constrained_property = constrained == null ? null : constrained.getConstrainedProperty(canonical_name);

                // a file property is only filled in from uploads, the other
                // properties only from regular parameters
                if (constrained_property != null &&
                    constrained_property.isFile()) {
                    // an empty file input still sends an upload part, only a
                    // part with a filename is an actual upload, otherwise the
                    // stored content stays untouched
                    UploadedFile uploaded = null;
                    var uploaded_files = files(parameter_name);
                    if (uploaded_files != null) {
                        for (var candidate : uploaded_files) {
                            if (candidate != null &&
                                candidate.getName() != null) {
                                uploaded = candidate;
                                break;
                            }
                        }
                    }
                    if (uploaded != null) {
                        BeanUtils.setUppercasedBeanProperty(parameter_name, uploaded, prefix, bean_properties, bean);
                    }
                    continue;
                }

                var parameter_values = parameterValues(parameter_name);
                if (null == parameter_values) {
                    parameter_values = absentParameterValues(parameter_name, prefix, bean_properties);
                }

                if (null == empty_bean &&
                    (null == parameter_values ||
                        0 == parameter_values.length ||
                        null == parameter_values[0] ||
                        parameter_values[0].isEmpty())) {
                    empty_bean = getNewBeanInstance(bean.getClass());
                }

                BeanUtils.setUppercasedBeanProperty(parameter_name, parameter_values, prefix, bean_properties, bean, empty_bean);
            }
        } catch (BeanUtilsException e) {
            throw new EngineException(e);
        }
    }

    /**
     * Retrieves the body of this context's request as a string.
     *
     * @return the string of the request body
     * @see #bodyAsBytes()
     * @since 1.0
     */
    public String body() {
        return request_.getBody();
    }

    /**
     * Retrieves the body of this context's request as a byte array.
     *
     * @return the byte array of the request body
     * @see #body()
     * @since 1.0
     */
    public byte[] bodyAsBytes() {
        return request_.getBodyAsBytes();
    }

    /**
     * Retrieves the list of uploaded file names.
     *
     * @return the set of uploaded file names
     * @see #hasFile(String)
     * @see #isFileEmpty(String)
     * @see #file(String)
     * @see #files(String)
     * @since 1.0
     */
    public Set<String> fileNames() {
        return files().keySet();
    }

    /**
     * Checks if an uploaded file wasn't sent or if it is empty.
     *
     * @param name the name of the file
     * @see #fileNames()
     * @see #hasFile(String)
     * @see #file(String)
     * @see #files(String)
     * @since 1.0
     */
    public boolean isFileEmpty(String name) {
        var file = file(name);
        return null == file ||
            null == file.getFile() ||
            0 == file.getFile().length();
    }

    /**
     * Retrieves the files that were uploaded in this context.
     * <p>Temporary files are deleted when the request ends.
     *
     * @return a {@code Map} with all the uploaded files
     * @see #hasFile(String)
     * @see #file(String)
     * @see #files(String)
     * @since 1.0
     */
    public Map<String, UploadedFile[]> files() {
        if (request_.getFiles() == null) {
            return Collections.emptyMap();
        }

        return request_.getFiles();
    }

    /**
     * Checks if a particular file has been uploaded in this context.
     *
     * @param name the name of the file
     * @return {@code true} if the file was uploaded; or
     * <p>{@code false} otherwise
     * @see #files()
     * @see #file(String)
     * @see #files(String)
     * @since 1.0
     */
    public boolean hasFile(String name) {
        return request_.hasFile(name);
    }

    /**
     * Retrieves an uploaded file.
     * <p>Temporary files are deleted when the request ends.
     *
     * @param name the name of the file
     * @return the uploaded file; or
     * <p>{@code null} if no file was uploaded
     * @see #files()
     * @see #hasFile(String)
     * @see #files(String)
     * @since 1.0
     */
    public UploadedFile file(String name) {
        return request_.getFile(name);
    }

    /**
     * Retrieves all files that have been uploaded for a particular name.
     * <p>Temporary files are deleted when the request ends.
     *
     * @param name the name of the file
     * @return the uploaded files; or
     * <p>{@code null} if no files were uploaded for that name
     * @see #files()
     * @see #hasFile(String)
     * @see #file(String)
     * @since 1.0
     */
    public UploadedFile[] files(String name) {
        return request_.getFiles(name);
    }

    /**
     * Checks whether the request brought a cookie.
     * <p>A cookie that's added to the response isn't seen here: it goes to
     * the client and comes back with its next request.
     *
     * @param name the name of the cookie
     * @return {@code true} if the cookie was present; or
     * <p>{@code false} otherwise
     * @see #cookieValue(String)
     * @see #cookieValues()
     * @since 1.0
     */
    public boolean hasCookie(String name) {
        return request_.hasCookie(name);
    }

    /**
     * Retrieves the names of the cookies that the request brought.
     *
     * @return a list of strings with the cookie names
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public List<String> cookieNames() {
        var names = new ArrayList<String>();

        if (request_.getCookies() != null) {
            for (var cookie : request_.getCookies()) {
                names.add(cookie.getName());
            }
        }

        return names;
    }

    /**
     * Retrieves the value of a cookie that the request brought.
     * <p>A cookie that's added to the response isn't seen here: it goes to
     * the client and comes back with its next request.
     *
     * @param name the name of the cookie
     * @return the value of the cookie; or
     * <p>{@code null} if no such cookie is present
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public String cookieValue(String name) {
        if (!request_.hasCookie(name)) {
            return null;
        }
        return request_.getCookie(name).getValue();
    }

    /**
     * Retrieves the names and values of the cookies that the request brought.
     *
     * @return a new map of all the current cookies names with their values
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @since 1.0
     */
    public Map<String, String> cookieValues() {
        Map<String, String> result = new HashMap<>();

        if (request_.getCookies() != null) {
            for (var entry : request_.getCookies()) {
                result.put(entry.getName(), entry.getValue());
            }
        }

        return result;
    }

    /**
     * Retrieves the value of a cookie that the request brought, using a
     * default value as fallback.
     *
     * @param name         the name of the cookie
     * @param defaultValue the default value that will be used when no cookie
     *                     value is present
     * @return the cookie value; or
     * <p>the default value if no cookie value is present
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public String cookieValue(String name, String defaultValue) {
        var value = cookieValue(name);
        if (value == null) {
            return defaultValue;
        }
        return value;
    }

    /**
     * Retrieves the value of a named cookie and converts it to a boolean.
     *
     * @param name the name of the cookie
     * @return the converted cookie value; or
     * <p>{@code false} if no cookie value is present or if the cookie
     * value is not a valid boolean
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public boolean cookieBoolean(String name) {
        return cookieBoolean(name, DEFAULT_BOOLEAN);
    }

    /**
     * Retrieves the value of a named cookie and converts it to a boolean,
     * using a default value if no input value is present.
     *
     * @param name         the name of the cookie
     * @param defaultValue the default value that will be used when no cookie
     *                     value is present
     * @return the converted cookie value; or
     * <p>the default value if no cookie value is present
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public boolean cookieBoolean(String name, boolean defaultValue) {
        var value = cookieValue(name);
        if (value == null) {
            return defaultValue;
        }

        return StringUtils.convertToBoolean(value);
    }

    /**
     * Retrieves the value of a named cookie and converts it to an integer.
     *
     * @param name the name of the cookie
     * @return the converted cookie value; or
     * <p>{@code 0} if no cookie value is present or if the cookie value
     * is not a valid integer
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public int cookieInt(String name) {
        return cookieInt(name, DEFAULT_INTEGER);
    }

    /**
     * Retrieves the value of a named cookie and converts it to an integer,
     * using a default value if no input value is present.
     *
     * @param name         the name of the cookie
     * @param defaultValue the default value that will be used when no cookie
     *                     value is present
     * @return the converted cookie value; or
     * <p>the default value if no cookie value is present
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public int cookieInt(String name, int defaultValue) {
        var value = cookieValue(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a named cookie and converts it to a long.
     *
     * @param name the name of the cookie
     * @return the converted cookie value; or
     * <p>{@code 0L} if no cookie value is present or if the cookie value
     * is not a valid long
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public long cookieLong(String name) {
        return cookieLong(name, DEFAULT_LONG);
    }

    /**
     * Retrieves the value of a named cookie and converts it to a long, using
     * a default value if no input value is present.
     *
     * @param name         the name of the cookie
     * @param defaultValue the default value that will be used when no cookie
     *                     value is present
     * @return the converted cookie value; or
     * <p>the default value if no cookie value is present
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public long cookieLong(String name, long defaultValue) {
        var value = cookieValue(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a named cookie and converts it to a double.
     *
     * @param name the name of the cookie
     * @return the converted cookie value; or
     * <p>{@code 0.0d} if no cookie value is present or if the cookie
     * value is not a valid double
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public double cookieDouble(String name) {
        return cookieDouble(name, DEFAULT_DOUBLE);
    }

    /**
     * Retrieves the value of a named cookie and converts it to a double,
     * using a default value if no input value is present.
     *
     * @param name         the name of the cookie
     * @param defaultValue the default value that will be used when no cookie
     *                     value is present
     * @return the converted cookie value; or
     * <p>the default value if no cookie value is present
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public double cookieDouble(String name, double defaultValue) {
        var value = cookieValue(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Retrieves the value of a named cookie and converts it to a float.
     *
     * @param name the name of the cookie
     * @return the converted cookie value; or
     * <p>{@code 0.0}f if no cookie value is present or if the cookie
     * value is not a valid float
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public float cookieFloat(String name) {
        return cookieFloat(name, DEFAULT_FLOAT);
    }

    /**
     * Retrieves the value of a named cookie and converts it to a float, using
     * a default value if no input value is present.
     *
     * @param name         the name of the cookie
     * @param defaultValue the default value that will be used when no cookie
     *                     value is present
     * @return the converted cookie value; or
     * <p>the default value if no cookie value is present
     * @see #cookieNames()
     * @see #hasCookie(String)
     * @see #cookieValue(String)
     * @see #cookieValue(String, String)
     * @see #cookieValues()
     * @since 1.0
     */
    public float cookieFloat(String name, float defaultValue) {
        var value = cookieValue(name);
        if (value == null) {
            return defaultValue;
        }
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }


    /**
     * Returns the value of the named attribute.
     *
     * @param name the name of the attribute
     * @return an Object containing the value of the attribute; or
     * <p>{@code null} if the attribute does not exist
     * @see #hasAttribute
     * @see #attributeNames
     * @see #removeAttribute
     * @see #setAttribute
     * @since 1.0
     */
    public Object attribute(String name) {
        return request_.getAttribute(name);
    }

    /**
     * Checks if a request attribute exists.
     *
     * @param name a {@code String} specifying the name of the attribute
     *             <p>{@code false} otherwise
     * @see #attribute
     * @see #attributeNames
     * @see #removeAttribute
     * @see #setAttribute
     * @since 1.0
     */
    public boolean hasAttribute(String name) {
        return request_.hasAttribute(name);
    }

    /**
     * Returns a list of attribute names available to this request.
     *
     * @return a list of strings containing the names of the request's attributes; or
     * <p>an empty list if not attributes are present
     * @see #attribute
     * @see #hasAttribute
     * @see #removeAttribute
     * @see #setAttribute
     * @since 1.0
     */
    public List<String> attributeNames() {
        return Collections.list(request_.getAttributeNames());
    }

    /**
     * Removes an attribute from this request. This method is not generally needed as
     * attributes only persist as long as the request is being handled.
     *
     * @param name the name of the attribute to remove
     * @see #attribute
     * @see #hasAttribute
     * @see #attributeNames
     * @see #setAttribute
     * @since 1.0
     */
    public void removeAttribute(String name) {
        request_.removeAttribute(name);
    }

    /**
     * Stores an attribute in this request. Attributes are reset between requests.
     * <p>Attribute names should follow the same conventions as package names.
     * If the object passed in is {@code null}, the effect is the same as calling
     * {@code removeAttribute}.
     *
     * @param name   the name of the attribute to set
     * @param object the object to store
     * @see #attribute
     * @see #hasAttribute
     * @see #attributeNames
     * @see #removeAttribute
     * @since 1.0
     */
    public void setAttribute(String name, Object object) {
        request_.setAttribute(name, object);
    }

    /**
     * Returns the name of the character encoding used in the body of this request.
     *
     * @return a {@code String} containing the name of the character encoding; or
     * <p>{@code null} if the request does not specify a character encoding
     * @since 1.0
     */
    public String characterEncoding() {
        return request_.getCharacterEncoding();
    }

    /**
     * Returns the MIME type of the body of the request, or null if the type is not known.
     *
     * @return a {@code String} containing the name of the MIME type of the request; or
     * {@code null} if the type is not known
     * @since 1.0
     */
    public String contentType() {
        return request_.getContentType();
    }

    /**
     * Returns the value of the specified request header as a String.
     *
     * @param name the case-insensitive name of the header
     * @return a {@code String} with the value of the requested header; or
     * {@code null} if the request does not have a header of that name
     * @see #headerDate
     * @see #headerInt
     * @see #headerNames
     * @see #headers
     * @since 1.0
     */
    public String header(String name) {
        return request_.getHeader(name);
    }

    /**
     * Returns the value of the specified request header as a long value that
     * represents a date. Use this method with headers that contain dates,
     * such as If-Modified-Since.
     *
     * @param name the case-insensitive name of the header
     * @return a long value representing the date specified in the header expressed
     * as the number of milliseconds since January 1, 1970 GMT; or
     * <p>{@code -1} if the named header was not included with the request
     * @throws IllegalArgumentException if the header can't be converted to a date
     * @see #header
     * @see #headerInt
     * @see #headerNames
     * @see #headers
     * @since 1.0
     */
    public long headerDate(String name) {
        return request_.getDateHeader(name);
    }

    /**
     * Returns the value of the specified request header as an int.
     *
     * @param name the case-insensitive name of the header
     * @return an integer expressing the value of the request header; or
     * <p>{@code -1} if the request doesn't have a header of this name
     * @throws NumberFormatException if the header value can't be converted to an int
     * @see #header
     * @see #headerDate
     * @see #headerNames
     * @see #headers
     * @since 1.0
     */
    public int headerInt(String name) {
        return request_.getIntHeader(name);
    }

    /**
     * Returns a list of all the header names in the request.
     *
     * @return a list of all the header names sent with this request;
     * <p>if the request has no headers, an empty list will be returned
     * @see #header
     * @see #headerDate
     * @see #headerInt
     * @see #headers
     * @since 1.0
     */
    public List<String> headerNames() {
        return Collections.list(request_.getHeaderNames());
    }

    /**
     * Returns all the values of the specified request header as a list
     * of {@code String} objects.
     * <p>Some headers, such as {@code Accept-Language} can be sent by clients
     * as several headers each with a different value rather than sending the
     * header as a comma separated list.
     *
     * @param name the case-insensitive name of the header
     * @return a list containing the values of the requested header;
     * <p>itf the request does not have any headers of that name an empty list will be returned
     * @see #header
     * @see #headerDate
     * @see #headerInt
     * @see #headerNames
     * @since 1.0
     */
    public List<String> headers(String name) {
        return Collections.list(request_.getHeaders(name));
    }

    /**
     * Returns the preferred {@code Locale} that the client will accept content in,
     * based on the {@code Accept-Language} header.
     * <p>If the client request doesn't provide an Accept-Language header, this method
     * returns the default locale for the server.
     *
     * @return the preferred Locale for the client
     * @since 1.0
     */
    public Locale locale() {
        return request_.getLocale();
    }

    /**
     * Returns a list of {@code Locale} objects indicating, in decreasing order
     * starting with the preferred locale, the locales that are acceptable to the
     * client based on the {@code Accept-Language}} header.
     * <p>If the client request doesn't provide an Accept-Language header, this method
     * returns a list containing one Locale, the default locale for the server.
     *
     * @return a list of preferred Locale objects for the client
     * @since 1.0
     */
    public List<Locale> locales() {
        return Collections.list(request_.getLocales());
    }

    /**
     * Returns the Internet Protocol (IP) address of the client or last proxy
     * that sent the request.
     *
     * @return a String containing the IP address of the client that sent the request
     * @since 1.0
     */
    public String remoteAddr() {
        return request_.getRemoteAddr();
    }

    /**
     * Returns the login of the user making this request.
     * <p>Whether the username is sent with each subsequent request depends on the
     * browser and type of authentication.
     *
     * @return a String specifying the login of the user making this request; or
     * {@code null} if the user login is not known
     * @since 1.0
     */
    public String remoteUser() {
        return request_.getRemoteUser();
    }

    /**
     * Returns the fully qualified name of the client or the last proxy that
     * sent the request. If the engine cannot or chooses not to resolve the hostname
     * (to improve performance), this method returns the dotted-string form of the IP
     * address.
     *
     * @return a String containing the fully qualified name of the client
     * @since 1.0
     */
    public String remoteHost() {
        return request_.getRemoteHost();
    }

    /**
     * Returns the current session associated with this request, or if the request does not have a session, creates one.
     *
     * @return the {@code Session} associated with this request
     * @see #session(boolean)
     * @since 1.0
     */
    public Session session() {
        return session(true);
    }

    /**
     * Returns the current {@code Session} associated with this request or, if there is no current session and
     * {@code create} is true, returns a new session.
     *
     * <p>
     * If {@code create} is {@code false} and the request has no valid {@code Session}, this method
     * returns {@code null}.
     *
     * @param create {@code true} to create a new session for this request if necessary; {@code false} to return
     *               {@code null} if there's no current session
     * @return the {@code Session} associated with this request or {@code null} if {@code create} is
     * {@code false} and the request has no valid session
     * @since 1.0
     */
    public Session session(boolean create) {
        var session = request_.getSession(create);
        if (session == null) {
            return null;
        }
        return new Session(session);
    }

    /**
     * Returns the port number to which the request was sent.
     *
     * @return an integer specifying the port number
     * @since 1.0
     */
    public int serverPort() {
        return request_.getServerPort();
    }

    /**
     * Returns the name and version of the protocol the request uses in the
     * form protocol/majorVersion.minorVersion, for example, HTTP/1.1.
     *
     * @return a String containing the protocol name and version number
     * @since 1.0
     */
    public String protocol() {
        return request_.getProtocol();
    }

    /**
     * Returns the name of the scheme used to make this request.
     * <p>When a proxy root URL is configured, this is the scheme of that URL.
     *
     * @return the name of the scheme used to make this request
     * @see rife.config.RifeConfig.EngineConfig#setProxyRootUrl
     * @since 1.0
     */
    public String scheme() {
        return request_.getScheme();
    }

    /**
     * Returns the host name of the server to which the request was sent.
     *
     * @return the name of the server
     * @since 1.0
     */
    public String serverName() {
        return request_.getServerName();
    }

    /**
     * Returns the portion of the request URI that indicates the context of the request.
     * The context path always comes first in a request URI. The path starts with a "/"
     * character but does not end with a "/" character. For servlets in the default (root)
     * context, this method returns "". The container does not decode this string.
     *
     * @return the portion of the request URI that indicates the context of the request
     * @since 1.0
     */
    public String contextPath() {
        return request_.getContextPath();
    }

    /**
     * Returns a boolean indicating whether this request was made using a secure channel,
     * such as HTTPS.
     * <p>When a proxy root URL is configured, this indicates whether that URL uses HTTPS.
     *
     * @return a boolean indicating whether the request was made using a secure channel
     * @see rife.config.RifeConfig.EngineConfig#setProxyRootUrl
     * @since 1.0
     */
    public boolean secure() {
        return request_.isSecure();
    }

    /**
     * Enables or disables the response text buffer. By default, it is
     * enabled.
     * <p>Disabling an enabled text buffer, flushes the already buffered
     * content first.
     * <p>If the text buffer is disabled, text content will be sent
     * immediately to the client, this can decrease performance. Unless you
     * need to stream content in real time, it's best to leave the text buffer
     * enabled. It will be flushed and sent in one go at the end of the
     * request.
     *
     * @param enabled {@code true} to enable the text buffer; or
     *                <p>{@code false} to disable it
     * @see #textBufferEnabled()
     * @see #flush()
     * @see #clearBuffer()
     * @since 1.0
     */
    public void enableTextBuffer(boolean enabled) {
        response_.enableTextBuffer(enabled);
    }

    /**
     * Indicates whether the response text buffer is enabled or disabled.
     *
     * @return {@code true} if the text buffer is enabled; or
     * <p>{@code false} if it is disabled
     * @see #enableTextBuffer(boolean)
     * @see #flush()
     * @see #clearBuffer()
     * @since 1.0
     */
    public boolean textBufferEnabled() {
        return response_.isTextBufferEnabled();
    }

    /**
     * Clears the text buffer is it's enabled.
     * <p>If the text buffer is disabled, this method does nothing.
     *
     * @since 1.0
     */
    public void clearBuffer() {
        response_.clearBuffer();
    }

    /**
     * Forces all the streamed content to be output to the client.
     * <p>If the text buffer is enabled, this will flush its content to the
     * output stream first.
     *
     * @since 1.0
     */
    public void flush() {
        response_.flush();
    }

    /**
     * Returns an output stream suitable for writing binary data in the response.
     * <p>When possible and applicable, this output stream will automatically handle
     * gzip encoding.
     *
     * @return an {@code OutputStream} for binary data output
     * @since 1.0
     */
    public OutputStream outputStream()
    throws EngineException {
        return response_.getOutputStream();
    }

    /**
     * Turns the response into a server-sent events (SSE) stream that remains
     * under the control of this element.
     * <p>The response is prepared for event streaming and the headers are
     * immediately sent to the client. The connection stays open for as long
     * as this element is executing, so the element typically sends events in
     * a loop until {@link SseConnection#isOpen()} indicates that the client
     * has disconnected.
     *
     * @return the SSE connection for this response
     * @throws SseConnectionAlreadyEstablishedException when an SSE
     *                                                  connection has
     *                                                  already been
     *                                                  established for this
     *                                                  request
     * @throws SseConnectionAfterOutputException        when response content
     *                                                  has already been
     *                                                  produced
     * @see SseConnection
     * @see #sse(SseBroadcaster)
     * @since 1.10
     */
    public SseConnection sse()
    throws EngineException {
        return establishSseConnection(null);
    }

    /**
     * Turns the response into a server-sent events (SSE) stream that is
     * detached from this element and registered with a broadcaster.
     * <p>The response is prepared for event streaming and the headers are
     * immediately sent to the client. The element returns immediately while
     * the connection stays open, and events are pushed to it afterwards
     * through the broadcaster, from anywhere in the application.
     *
     * @param broadcaster the broadcaster this connection will be
     *                    registered with
     * @return the SSE connection for this response
     * @throws SseConnectionAlreadyEstablishedException when an SSE
     *                                                  connection has
     *                                                  already been
     *                                                  established for this
     *                                                  request
     * @throws SseConnectionAfterOutputException        when response content
     *                                                  has already been
     *                                                  produced
     * @see SseConnection
     * @see SseBroadcaster
     * @since 1.10
     */
    public SseConnection sse(SseBroadcaster broadcaster)
    throws EngineException {
        if (null == broadcaster) throw new IllegalArgumentException("broadcaster can't be null");

        return establishSseConnection(broadcaster);
    }

    /**
     * Ensures that a CSRF token is established for this request, generating
     * a new one and setting its cookie when the browser doesn't have one
     * yet, or when its token isn't signed for the user that's logged in, as
     * described in {@link #ensureCsrfToken(String)}.
     * <p>Once a token is active for a request, the {@code route:inputs:}
     * filtered tag adds it to the forms it generates, and the token is
     * available on its own through the {@code context:csrfToken} template
     * value, for the headers that JavaScript sends. The
     * {@link rife.engine.elements.CsrfProtected} element calls this on the
     * pages that display protected forms.
     * <p>This doesn't return the token, use {@link #csrfToken()} to obtain
     * its value.
     *
     * @see #csrfToken()
     * @see rife.engine.elements.CsrfProtected
     * @since 1.10
     */
    public void ensureCsrfToken() {
        if (csrfToken_ != null) {
            return;
        }

        var cookie_name = RifeConfig.engine().getCsrfCookieName();
        var token = cookieValue(cookie_name);
        if (!isCurrentCsrfToken(token)) {
            var bytes = new byte[32];
            site_.csrfRandom_.nextBytes(bytes);
            token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            var secret = RifeConfig.engine().getSecret();
            if (secret != null && csrfIdentity_ != null) {
                token = token + "." + signCsrfToken(secret, token, csrfIdentity_);
            }
            addCookie(new CookieBuilder(cookie_name, token)
                .path("/")
                .secure(secure())
                .httpOnly(true)
                .sameSite(SameSite.LAX));
        }

        csrfToken_ = token;
    }

    /**
     * Ensures that a CSRF token is established for this request, like
     * {@link #ensureCsrfToken()} does, and binds it to the user with the
     * provided identity.
     * <p>When {@code RifeConfig.engine()} has a
     * {@linkplain rife.config.RifeConfig.EngineConfig#setSecret(String) secret},
     * the token of a user that's logged in will be signed for that user, so
     * that a token that was planted in the browser by someone else can't be
     * used. The browser gets a new token when the user logs in or out, and
     * the token of the identity is used for the rest of this request. Since
     * the new token is given out when a page is loaded, a page that was
     * loaded before the user logged in can't submit its forms afterwards.
     *
     * @param identity the identity of the user that's logged in, like the
     *                 value of its authentication cookie; or {@code null}
     *                 when nobody is logged in
     * @see #verifyCsrfToken(String)
     * @see rife.engine.elements.CsrfProtected
     * @since 1.11.0
     */
    public void ensureCsrfToken(String identity) {
        bindCsrfIdentity(identity);
        ensureCsrfToken();
    }

    private void bindCsrfIdentity(String identity) {
        if (identity != null && identity.isEmpty()) {
            identity = null;
        }
        if (!Objects.equals(identity, csrfIdentity_)) {
            csrfIdentity_ = identity;
            csrfToken_ = null;
        }
    }

    // a token is current when it's signed for the user that's logged in,
    // and it isn't signed anymore once nobody is logged in
    private boolean isCurrentCsrfToken(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }

        var secret = RifeConfig.engine().getSecret();
        if (null == secret) {
            return true;
        }

        var separator = token.indexOf('.');
        if (null == csrfIdentity_) {
            return separator == -1;
        }

        return separator != -1 &&
               MessageDigest.isEqual(signCsrfToken(secret, token.substring(0, separator), csrfIdentity_).getBytes(StandardCharsets.UTF_8),
                                     token.substring(separator + 1).getBytes(StandardCharsets.UTF_8));
    }

    private static String signCsrfToken(String secret, String nonce, String identity) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            var signature = mac.doFinal((nonce + "." + identity).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Retrieves the CSRF token of the browser that performs this request,
     * establishing one with {@link #ensureCsrfToken()} when the browser
     * doesn't have a current one yet. The same token is returned for the
     * rest of this request.
     *
     * @return the CSRF token of this browser
     * @see #ensureCsrfToken()
     * @see rife.engine.elements.CsrfProtected
     * @since 1.10
     */
    public String csrfToken() {
        ensureCsrfToken();
        return csrfToken_;
    }

    /**
     * Indicates whether a CSRF token is available for this request, either
     * because one was already established while processing it, or because
     * the browser sent its token cookie.
     * <p>Unlike {@link #csrfToken()} this method will not create a token, so
     * that you can decide whether to include the token without creating one
     * for browsers that don't have it yet. The {@code route:inputs:} filtered
     * tag uses it to add the token to the forms of the pages where it's
     * active.
     *
     * @return {@code true} when a CSRF token is available; or
     * <p>{@code false} otherwise
     * @see #csrfToken()
     * @since 1.10
     */
    public boolean hasCsrfToken() {
        if (csrfToken_ != null) {
            return true;
        }

        var cookie = cookieValue(RifeConfig.engine().getCsrfCookieName());
        return cookie != null && !cookie.isEmpty();
    }

    /**
     * Verifies that this request provides the CSRF token of the browser
     * that performs it.
     * <p>The token is looked up in the request parameter and in the request
     * header that {@code RifeConfig.engine()} configures, in that order.
     *
     * @throws CsrfTokenMissingException when the browser has no token
     *                                   cookie, or when the request
     *                                   provides no token
     * @throws CsrfTokenInvalidException when the provided token doesn't
     *                                   correspond to the token cookie
     * @see rife.engine.elements.CsrfProtected
     * @since 1.10
     */
    public void verifyCsrfToken() {
        var expected = cookieValue(RifeConfig.engine().getCsrfCookieName());
        if (expected == null || expected.isEmpty()) {
            throw new CsrfTokenMissingException("this browser has no CSRF token cookie");
        }

        var provided = parameter(RifeConfig.engine().getCsrfParameterName());
        if (provided == null || provided.isEmpty()) {
            provided = header(RifeConfig.engine().getCsrfHeaderName());
        }
        if (provided == null || provided.isEmpty()) {
            throw new CsrfTokenMissingException("the request provides neither the '" +
                RifeConfig.engine().getCsrfParameterName() + "' parameter nor the '" +
                RifeConfig.engine().getCsrfHeaderName() + "' header");
        }

        // a constant-time comparison, so that the token can't be guessed
        // by measuring how long the verification takes
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                                   provided.getBytes(StandardCharsets.UTF_8))) {
            throw new CsrfTokenInvalidException();
        }

        // a token that's the same in the cookie and in the request can
        // still have been planted, unless it's signed for the user
        if (csrfIdentity_ != null && !isCurrentCsrfToken(provided)) {
            throw new CsrfTokenInvalidException();
        }
    }

    /**
     * Verifies that this request provides the CSRF token of the browser
     * that performs it, like {@link #verifyCsrfToken()} does, and that the
     * token is bound to the user with the provided identity.
     * <p>When {@code RifeConfig.engine()} has a
     * {@linkplain rife.config.RifeConfig.EngineConfig#setSecret(String) secret}
     * and a user is logged in, the token has to be signed for that user.
     * Without a secret, or when nobody is logged in, this verifies the token
     * like {@link #verifyCsrfToken()}.
     *
     * @param identity the identity of the user that's logged in, like the
     *                 value of its authentication cookie; or {@code null}
     *                 when nobody is logged in
     * @throws CsrfTokenMissingException when the browser has no token
     *                                   cookie, or when the request
     *                                   provides no token
     * @throws CsrfTokenInvalidException when the provided token doesn't
     *                                   correspond to the token cookie, or
     *                                   isn't signed for the user
     * @see #ensureCsrfToken(String)
     * @see rife.engine.elements.CsrfProtected
     * @since 1.11.0
     */
    public void verifyCsrfToken(String identity) {
        bindCsrfIdentity(identity);
        verifyCsrfToken();
    }

    SseConnection sseConnection() {
        return sseConnection_;
    }

    private SseConnection establishSseConnection(SseBroadcaster broadcaster) {
        if (sseConnection_ != null) {
            throw new SseConnectionAlreadyEstablishedException();
        }

        if (response_ instanceof AbstractResponse abstract_response &&
            abstract_response.hasOutputStarted()) {
            throw new SseConnectionAfterOutputException();
        }

        var connection = new SseConnection(this, broadcaster != null);
        sseConnection_ = connection;
        // a connection that couldn't be established isn't registered
        if (broadcaster != null &&
            connection.isOpen()) {
            broadcaster.register(connection);
        }
        return connection;
    }

    /**
     * Sets the content type of the response being sent to the client.
     * <p>A text type without a charset gets {@code charset=UTF-8} added, a
     * binary type is sent as it is. Text that is printed is encoded with the
     * charset of the content type, or with UTF-8 if it has none.
     *
     * @param contentType the MIME type of the content
     * @since 1.0
     */
    public void setContentType(String contentType) {
        response_.setContentType(contentType);
    }

    /**
     * Sets the length of the content body in the response.
     *
     * @param length an integer specifying the length of the content being
     *               returned to the client
     * @since 1.0
     */
    public void setContentLength(int length) {
        response_.setContentLength(length);
    }

    /**
     * Sets the locale of the response.
     *
     * @param locale the locale of the response
     * @since 1.0
     */
    public void setLocale(Locale locale) {
        response_.setLocale(locale);
    }

    Map<String, String[]> parametersOut() {
        if (parametersOut_ == null) {
            return Collections.emptyMap();
        }
        return parametersOut_;
    }

    /**
     * Sets a named parameter value for URL generation with {@link #urlFor}
     * or the `route:` filtered template value tags.
     * <p>
     * The parameter value will be converted to a string array.
     * <p>
     * Setting parameters acts on a different collection than incoming request
     * parameters and is used for RIFE2 state-related features like URL generation.
     *
     * @param name  the name of the parameter to set
     * @param value the value of the parameter
     * @see #urlFor
     * @see #setParametersBean(Object)
     * @see #setParametersBean(Object, String)
     * @see #removeParameter
     * @since 1.0
     */
    public void setParameter(String name, Object value) {
        if (parametersOut_ == null) {
            parametersOut_ = new HashMap<>();
        }
        parametersOut_.put(name, ArrayUtils.createStringArray(value, null));
    }

    /**
     * Sets named parameters values from bean properties for URL generation
     * with {@link #urlFor} or the `route:` filtered template value tags.
     *
     * @param bean the bean whose properties will be set as parameters
     * @see #urlFor
     * @see #setParameter
     * @see #setParametersBean(Object, String)
     * @see #removeParameter
     * @since 1.0
     */
    public void setParametersBean(Object bean) {
        setParametersBean(bean, null);
    }


    /**
     * Sets named parameters values from bean properties for URL generation
     * with {@link #urlFor} or the `route:` filtered template value tags.
     *
     * @param bean   the bean whose properties will be set as parameters
     * @param prefix the prefix that will be added to the parameter names
     * @see #urlFor
     * @see #setParameter
     * @see #setParametersBean(Object)
     * @see #removeParameter
     * @since 1.0
     */
    public void setParametersBean(Object bean, String prefix) {
        if (parametersOut_ == null) {
            parametersOut_ = new HashMap<>();
        }

        try {
            BeanUtils.processPropertyValues(bean, null, null, prefix, (propertyName, descriptor, propertyValue, constrainedProperty) -> {
                if (propertyValue != null) {
                    parametersOut_.put(propertyName, ArrayUtils.createStringArray(propertyValue, constrainedProperty));
                }
            });
        } catch (BeanUtilsException e) {
            throw new EngineException(e);
        }
    }

    /**
     * Removes a name parameter that was previously set.
     *
     * @param name the name of the parameter to remove
     * @see #urlFor
     * @see #setParameter
     * @see #setParametersBean(Object)
     * @see #setParametersBean(Object, String)
     * @since 1.0
     */
    public void removeParameter(String name) {
        if (parametersOut_ == null) {
            return;
        }

        parametersOut_.remove(name);
    }

    /**
     * Adds the {@code Cookie} created by a {@code CookieBuilder} to the response.
     * This method can be called multiple times to set more than one cookie.
     *
     * @param builder the {@code CookieBuilder} to use for building the {@code Cookie}
     * @since 1.0
     */
    public void addCookie(CookieBuilder builder) {
        response_.addCookie(builder.cookie());
    }

    /**
     * Removes a cookie with path {@code "/"}.
     *
     * @param name name of the cookie
     * @since 1.0
     */
    public void removeCookie(String name) {
        removeCookie("/", name);
    }

    /**
     * Removes a cookie with given path and name.
     *
     * @param path path of the cookie
     * @param name name of the cookie
     * @since 1.0
     */
    public void removeCookie(String path, String name) {
        addCookie(new CookieBuilder(name, "").path(path).maxAge(0));
    }

    /**
     * Sets a response header with the given name and value.
     * <p>If the header had already been set, the new value overwrites the previous one.
     *
     * @param name  the name of the header
     * @param value the additional header value
     * @since 1.0
     */
    public void setHeader(String name, String value) {
        response_.setHeader(name, value);
    }

    /**
     * Adds a response header with the given name and value.
     * <p>This method allows response headers to have multiple values.
     *
     * @param name  the name of the header
     * @param value the additional header value
     * @since 1.0
     */
    public void addHeader(String name, String value) {
        response_.addHeader(name, value);
    }

    /**
     * Adds a response header with the given name and date-value. The date is specified in terms of milliseconds since the epoch.
     * <p>If the header had already been set, the new value overwrites the previous one.
     *
     * @param name the name of the header to set
     * @param date the additional date value
     * @since 1.0
     */
    public void setDateHeader(String name, long date) {
        response_.setDateHeader(name, date);
    }

    /**
     * Adds a response header with the given name and date-value. The date is specified in terms of milliseconds since the epoch.
     * <p>This method allows response headers to have multiple values.
     *
     * @param name the name of the header to set
     * @param date the additional date value
     * @since 1.0
     */
    public void addDateHeader(String name, long date) {
        response_.addDateHeader(name, date);
    }

    /**
     * Adds a response header with the given name and integer value.
     * <p>If the header had already been set, the new value overwrites the previous one.
     *
     * @param name  the name of the header
     * @param value the assigned integer value
     * @since 1.0
     */
    public void setHeader(String name, int value) {
        response_.setIntHeader(name, value);
    }

    /**
     * Adds a response header with the given name and integer value.
     * <p>This method allows response headers to have multiple values.
     *
     * @param name  the name of the header
     * @param value the assigned integer value
     * @since 1.0
     */
    public void addHeader(String name, int value) {
        response_.addIntHeader(name, value);
    }

    /**
     * Sets the status code for the response.
     *
     * @param statusCode the status code
     * @since 1.0
     */
    public void setStatus(int statusCode) {
        response_.setStatus(statusCode);
    }

    // ---------------------------------------------------------------------
    // htmx integration
    //
    // the request accessors read the HX-* headers that htmx sends, so that an
    // element can tell an htmx request apart from a full page load and adapt
    // its response. The response methods set the HX-* headers that htmx acts
    // on and can generate their URLs from routes, so that history URLs and
    // redirects keep working when you change your routes. None of this ties
    // RIFE2 to htmx, these are plain header reads and writes
    // ---------------------------------------------------------------------

    /**
     * Indicates whether the current request was issued by htmx.
     * <p>This reads the {@code HX-Request} header that htmx sets on every
     * request it makes. This method will only read the header without any
     * side effects, so you can freely use it for logging or for decisions
     * that don't change the output.
     * <p>To serve a fragment to htmx and the full page otherwise, you should
     * use {@link #printHtmxFragment} instead, which makes that choice, takes
     * care of the {@link #isHxHistoryRestoreRequest() history restoration}
     * case and declares the {@code Vary} header for you. Only branch on this
     * method yourself when that doesn't fit, and then declare the dependency
     * with {@link #varyOn varyOn("HX-Request")}, since a shared cache could
     * otherwise serve the fragment to a browser or the full page to htmx.
     *
     * @return {@code true} when this is an htmx request; or
     * <p>{@code false} otherwise
     * @see #printHtmxFragment
     * @see #varyOn
     * @see #printBlock
     * @since 1.10
     */
    public boolean isHxRequest() {
        return "true".equals(header("HX-Request"));
    }

    /**
     * Indicates whether the current request was made by an htmx-boosted link
     * or form, reading the {@code HX-Boosted} header.
     * <p>This method will only read the header without having any side
     * effects. When the response depends on it, you should declare that with
     * {@link #varyOn varyOn("HX-Boosted")} so that a cache keeps a boosted
     * response apart from an ordinary one.
     *
     * @return {@code true} when this is an htmx-boosted request; or
     * <p>{@code false} otherwise
     * @see #varyOn
     * @since 1.10
     */
    public boolean isHxBoosted() {
        return "true".equals(header("HX-Boosted"));
    }

    /**
     * Indicates whether the current request is htmx restoring a page from its
     * history after a cache miss, reading the
     * {@code HX-History-Restore-Request} header.
     * <p>Such a request expects the whole page instead of a fragment, since
     * htmx replaces the entire document when it restores from history, which
     * means that a fragment would corrupt the back and forward navigation.
     * {@link #printHtmxFragment} will serve the full page for you. If you
     * branch between a fragment and a page yourself with {@link
     * #isHxRequest()}, you should guard that branch with this method too,
     * since a history restore that carries the same parameters as a fragment
     * request would otherwise receive a fragment. This method will only read
     * the header without having any side effects.
     *
     * @return {@code true} when this is an htmx history-restoration request; or
     * <p>{@code false} otherwise
     * @see #printHtmxFragment
     * @see #isHxRequest()
     * @since 1.10
     */
    public boolean isHxHistoryRestoreRequest() {
        return "true".equals(header("HX-History-Restore-Request"));
    }

    /**
     * Retrieves the {@code id} of the element that triggered an htmx request,
     * from the {@code HX-Trigger} request header.
     *
     * @return the triggering element's id, or {@code null} if absent
     * @since 1.10
     */
    public String hxTriggerId() {
        return header("HX-Trigger");
    }

    /**
     * Retrieves the {@code name} of the element that triggered an htmx request,
     * from the {@code HX-Trigger-Name} request header.
     *
     * @return the triggering element's name, or {@code null} if absent
     * @since 1.10
     */
    public String hxTriggerName() {
        return header("HX-Trigger-Name");
    }

    /**
     * Retrieves the {@code id} of the target element of an htmx request, from
     * the {@code HX-Target} request header.
     *
     * @return the target element's id, or {@code null} if absent
     * @since 1.10
     */
    public String hxTarget() {
        return header("HX-Target");
    }

    /**
     * Retrieves the browser's current URL at the time of the htmx request, from
     * the {@code HX-Current-URL} request header.
     *
     * @return the current URL, or {@code null} if absent
     * @since 1.10
     */
    public String hxCurrentUrl() {
        return header("HX-Current-URL");
    }

    /**
     * Retrieves the user's response to an {@code hx-prompt}, from the
     * {@code HX-Prompt} request header.
     *
     * @return the prompt response, or {@code null} if absent
     * @since 1.10
     */
    public String hxPrompt() {
        return header("HX-Prompt");
    }

    /**
     * Tells htmx to do a client-side redirect to a new location without a
     * full page reload, by setting the {@code HX-Location} response header.
     *
     * @param url the location to navigate to
     * @see #hxLocation(HxLocation)
     * @since 1.10
     */
    public void hxLocation(String url) {
        setHeader("HX-Location", url);
    }

    /**
     * Tells htmx to do a client-side redirect to a route without a full page
     * reload, by setting the {@code HX-Location} response header.
     *
     * @param route the route to navigate to
     * @see #hxLocation(HxLocation)
     * @since 1.10
     */
    public void hxLocation(Route route) {
        setHeader("HX-Location", urlFor(route).toString());
    }

    /**
     * Tells htmx to do a client-side redirect with navigation context, by
     * setting the {@code HX-Location} response header to its JSON form.
     * <p>The {@link HxLocation} argument carries the context of the
     * navigation, like the target to swap into or the swap style:
     * <pre>c.hxLocation(new HxLocation(books).target("#main").swap("outerHTML"));</pre>
     * <p>A location without any context is sent as the plain URL, the same
     * as {@link #hxLocation(String)}.
     *
     * @param location the location to navigate to, with its context
     * @since 1.10
     */
    public void hxLocation(HxLocation location) {
        if (null == location) throw new IllegalArgumentException("location can't be null");

        setHeader("HX-Location", location.headerValue(this));
    }

    /**
     * Tells htmx to do a full-page redirect, by setting the
     * {@code HX-Redirect} response header.
     *
     * @param url the location to redirect to
     * @since 1.10
     */
    public void hxRedirect(String url) {
        setHeader("HX-Redirect", url);
    }

    /**
     * Tells htmx to do a full-page redirect to a route, by setting the
     * {@code HX-Redirect} response header.
     *
     * @param route the route to redirect to
     * @since 1.10
     */
    public void hxRedirect(Route route) {
        setHeader("HX-Redirect", urlFor(route).toString());
    }

    /**
     * Tells htmx to refresh the whole page, by setting the {@code HX-Refresh}
     * response header.
     *
     * @since 1.10
     */
    public void hxRefresh() {
        setHeader("HX-Refresh", "true");
    }

    /**
     * Tells htmx to push a new URL into the browser history, by setting the
     * {@code HX-Push-Url} response header.
     *
     * @param url the URL to push
     * @since 1.10
     */
    public void hxPushUrl(String url) {
        setHeader("HX-Push-Url", url);
    }

    /**
     * Tells htmx to push a route's URL into the browser history by setting
     * the {@code HX-Push-Url} response header.
     * <p>Since the URL is generated from the route, it will survive renaming
     * and refactoring.
     *
     * @param route the route whose URL to push
     * @since 1.10
     */
    public void hxPushUrl(Route route) {
        setHeader("HX-Push-Url", urlFor(route).toString());
    }

    /**
     * Tells htmx not to push a URL into the browser history for this
     * response, by setting the {@code HX-Push-Url} response header to
     * {@code false}.
     * <p>This suppresses the history entry that an {@code hx-push-url}
     * attribute or a boosted element would otherwise record.
     *
     * @see #hxPushUrl(String)
     * @since 1.10
     */
    public void hxNoPushUrl() {
        setHeader("HX-Push-Url", "false");
    }

    /**
     * Tells htmx to replace the current URL in the browser history, by
     * setting the {@code HX-Replace-Url} response header.
     *
     * @param url the replacement URL
     * @since 1.10
     */
    public void hxReplaceUrl(String url) {
        setHeader("HX-Replace-Url", url);
    }

    /**
     * Tells htmx to replace the current URL in the browser history with a
     * route's URL, by setting the {@code HX-Replace-Url} response header.
     *
     * @param route the route whose URL replaces the current one
     * @since 1.10
     */
    public void hxReplaceUrl(Route route) {
        setHeader("HX-Replace-Url", urlFor(route).toString());
    }

    /**
     * Tells htmx not to replace the current URL in the browser history for
     * this response, by setting the {@code HX-Replace-Url} response header
     * to {@code false}.
     * <p>This suppresses the URL replacement that an {@code hx-replace-url}
     * attribute would otherwise perform.
     *
     * @see #hxReplaceUrl(String)
     * @since 1.10
     */
    public void hxNoReplaceUrl() {
        setHeader("HX-Replace-Url", "false");
    }

    /**
     * Tells htmx to swap the response into a different target than the
     * triggering element's, by setting the {@code HX-Retarget} response
     * header to a CSS selector.
     *
     * @param cssSelector the CSS selector of the new target
     * @since 1.10
     */
    public void hxRetarget(String cssSelector) {
        setHeader("HX-Retarget", cssSelector);
    }

    /**
     * Tells htmx to change how the response is swapped in, by setting the
     * {@code HX-Reswap} response header to an {@code hx-swap} value such as
     * {@code outerHTML} or {@code beforeend}.
     *
     * @param swapStyle the swap style to use
     * @since 1.10
     */
    public void hxReswap(String swapStyle) {
        setHeader("HX-Reswap", swapStyle);
    }

    /**
     * Tells htmx to select only part of the response for swapping, by setting
     * the {@code HX-Reselect} response header to a CSS selector.
     *
     * @param cssSelector the CSS selector to select from the response
     * @since 1.10
     */
    public void hxReselect(String cssSelector) {
        setHeader("HX-Reselect", cssSelector);
    }

    /**
     * Triggers a client-side event as soon as the response is received, by
     * adding it to the {@code HX-Trigger} response header.
     * <p>Each call adds its event to the same header, so that independent
     * pieces of code can trigger their own events without overwriting each
     * other. A single event without a payload is sent as its plain name. As
     * soon as there are several events or a payload, or when the name has
     * characters outside of ASCII, the header will use the JSON object form
     * of htmx instead. An event without a payload then gets a {@code null}
     * detail, and the characters outside of ASCII are escaped. Triggering the same event again replaces its
     * payload.
     *
     * @param event the name of the event to trigger
     * @since 1.10
     */
    public void hxTrigger(String event) {
        addHxTrigger("HX-Trigger", event, HX_NO_DATA);
    }

    /**
     * Triggers a client-side event with a data payload as soon as the
     * response is received, by adding it to the {@code HX-Trigger} response
     * header.
     * <p>The payload is converted to JSON with RIFE2's own {@link Json}
     * support, so that records, beans, maps and collections all work without
     * an extra dependency. Each call adds its event to the header, like with
     * {@link #hxTrigger(String)}.
     *
     * @param event the name of the event to trigger
     * @param data  the payload delivered as the event's detail
     * @since 1.10
     */
    public void hxTrigger(String event, Object data) {
        addHxTrigger("HX-Trigger", event, data);
    }

    /**
     * Triggers a client-side event after the settle step, by adding it to the
     * {@code HX-Trigger-After-Settle} response header.
     * <p>Calls accumulate like {@link #hxTrigger(String)}, separately from
     * the other trigger headers.
     *
     * @param event the name of the event to trigger
     * @since 1.10
     */
    public void hxTriggerAfterSettle(String event) {
        addHxTrigger("HX-Trigger-After-Settle", event, HX_NO_DATA);
    }

    /**
     * Triggers a client-side event with a data payload after the settle step,
     * by adding it to the {@code HX-Trigger-After-Settle} response header.
     * <p>Calls accumulate like {@link #hxTrigger(String)}, separately from
     * the other trigger headers.
     *
     * @param event the name of the event to trigger
     * @param data  the payload delivered as the event's detail
     * @since 1.10
     */
    public void hxTriggerAfterSettle(String event, Object data) {
        addHxTrigger("HX-Trigger-After-Settle", event, data);
    }

    /**
     * Triggers a client-side event after the swap step, by adding it to the
     * {@code HX-Trigger-After-Swap} response header.
     * <p>Calls accumulate like {@link #hxTrigger(String)}, separately from
     * the other trigger headers.
     *
     * @param event the name of the event to trigger
     * @since 1.10
     */
    public void hxTriggerAfterSwap(String event) {
        addHxTrigger("HX-Trigger-After-Swap", event, HX_NO_DATA);
    }

    /**
     * Triggers a client-side event with a data payload after the swap step,
     * by adding it to the {@code HX-Trigger-After-Swap} response header.
     * <p>Calls accumulate like {@link #hxTrigger(String)}, separately from
     * the other trigger headers.
     *
     * @param event the name of the event to trigger
     * @param data  the payload delivered as the event's detail
     * @since 1.10
     */
    public void hxTriggerAfterSwap(String event, Object data) {
        addHxTrigger("HX-Trigger-After-Swap", event, data);
    }

    /**
     * Declares that the response depends on one or more request headers, by
     * adding each of them to the {@code Vary} header of the response, so that
     * a cache keeps the responses that differ on those headers apart.
     * <p>You should use this method whenever the response depends on a
     * request header that you read, for instance when you branch on {@link
     * #isHxRequest()} or {@link #isHxBoosted()} to serve different content.
     * The htmx accessors don't add to the {@code Vary} header themselves, so
     * that reading a header for logging, or for a decision that doesn't
     * change the output, never splits up a cache. {@link #printHtmxFragment}
     * declares its own {@code Vary} header, which means that you only need
     * this method when you do the branching yourself. Each name is added at
     * most once per request, so calling this again with the same header
     * doesn't have any effect.
     *
     * @param headers the request header names the response varies on
     * @see #isHxRequest()
     * @see #printHtmxFragment
     * @since 1.10
     */
    public void varyOn(String... headers) {
        if (variedHeaders_ == null) {
            // header names are case-insensitive, so they're deduplicated
            // that way too, the first spelling is the one written to Vary
            variedHeaders_ = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        }
        for (var header : headers) {
            if (variedHeaders_.add(header)) {
                addHeader("Vary", header);
            }
        }
    }

    // marks an event that was added without a payload, which isn't the
    // same as an event with a null payload
    private static final Object HX_NO_DATA = new Object();

    // adds an event to a trigger header and writes the whole header again,
    // so that independent hxTrigger calls don't overwrite each other
    private void addHxTrigger(String headerName, String event, Object data) {
        if (hxTriggers_ == null) {
            hxTriggers_ = new HashMap<>();
        }
        var events = hxTriggers_.computeIfAbsent(headerName, k -> new LinkedHashMap<>());
        events.put(event, data);
        setHeader(headerName, hxTriggerHeaderValue(events));
    }

    private static String hxTriggerHeaderValue(Map<String, Object> events) {
        if (1 == events.size()) {
            var single = events.entrySet().iterator().next();
            // a single event without a payload stays a plain event name
            if (HX_NO_DATA == single.getValue() && isAsciiHeaderValue(single.getKey())) {
                return single.getKey();
            }
        }

        // several events or a payload use the JSON object form of htmx,
        // Json converts each payload, also the beans and records that are
        // nested in maps, collections and arrays
        var value = new StringBuilder("{");
        for (var event : events.entrySet()) {
            if (value.length() > 1) {
                value.append(',');
            }
            value.append(Json.toString(event.getKey()));
            value.append(':');
            value.append(Json.toString(HX_NO_DATA == event.getValue() ? null : event.getValue()));
        }
        return asciiHeaderJson(value.append('}').toString());
    }

    static boolean isAsciiHeaderValue(String value) {
        for (var i = 0; i < value.length(); i++) {
            if (value.charAt(i) > '\u007e') {
                return false;
            }
        }
        return true;
    }

    // browsers decode header bytes as ISO-8859-1, and JSON only allows
    // non-ASCII characters inside strings, where an escape is equivalent
    static String asciiHeaderJson(String json) {
        if (isAsciiHeaderValue(json)) {
            return json;
        }

        var result = new StringBuilder(json.length() + 16);
        for (var i = 0; i < json.length(); i++) {
            var c = json.charAt(i);
            if (c > '\u007e') {
                result.append(String.format("\\u%04x", (int) c));
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }
}
