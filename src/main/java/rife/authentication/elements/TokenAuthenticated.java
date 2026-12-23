/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.elements;

import rife.authentication.AuthToken;
import rife.authentication.SessionAttributes;
import rife.authentication.SessionValidator;
import rife.authentication.TokenManager;
import rife.authentication.credentialsmanagers.IdentifiableUsersManager;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.credentialsmanagers.RoleUsersManager;
import rife.authentication.elements.exceptions.TokenAuthenticationException;
import rife.authentication.sessionvalidators.BasicSessionValidator;
import rife.authentication.sessionvalidators.MemorySessionValidator;
import rife.engine.Context;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Protects routes that are called by a program instead of a browser, with a
 * token that belongs to a user of the site.
 * <p>The program sends the token with every request, in an
 * {@code Authorization: Bearer} header. A request without a valid token is
 * answered with status 401, and one whose user isn't authorized with 403. It's
 * never redirected to a login page.
 * <pre>
 * group(new Router() {
 *     public void setup() {
 *         before(new TokenAuthenticated(auth, tokens));
 *         get("/api/orders", new ListOrders());
 *     }
 * });</pre>
 * <p>The identity of the user is available in the same way as on the pages,
 * with {@link AuthConfig#identityAttribute}.
 * <p>From the {@code AuthConfig}, this uses the session validator, the role
 * and the name of the identity attribute. A role that the pages require is
 * then required here too, use another {@code AuthConfig} if that isn't
 * intended. The other settings have no meaning here, a login route isn't
 * needed and the token is also required when the config doesn't enforce
 * authentication.
 * <p>The cookie of the pages is never accepted here. Place these routes
 * outside every router that has {@link Authenticated} or
 * {@link rife.engine.elements.CsrfProtected} in front.
 * <p>A session validator that isn't one of RIFE2's own has to implement
 * {@link SessionValidator#isUserAuthorized}, since the rules that it applies to
 * sessions would otherwise silently not apply to tokens.
 *
 * @see TokenManager
 * @since 1.11.0
 */
public class TokenAuthenticated extends Identified {
    private static final Pattern BEARER = Pattern.compile("(?i)bearer +([A-Za-z0-9._~+/-]+=*) *");
    private static final Set<Class<?>> OWN_VALIDATORS = Set.of(
        BasicSessionValidator.class, MemorySessionValidator.class, rife.authentication.sessionvalidators.databasedrivers.generic.class);

    private static final String TOKEN_ATTRIBUTE = AuthToken.class.getName();

    private final TokenManager tokens_;
    private volatile SessionValidator<?, ?, ?> checkedValidator_ = null;

    /**
     * Creates a new element that requires a token.
     *
     * @param config the authentication configuration to use
     * @param tokens the manager of the tokens
     * @throws TokenAuthenticationException when the session validator can't be
     *                                      used with tokens
     * @since 1.11.0
     */
    public TokenAuthenticated(AuthConfig config, TokenManager tokens) {
        super(config);
        if (null == config) throw new IllegalArgumentException("config can't be null");
        if (null == tokens) throw new IllegalArgumentException("tokens can't be null");

        tokens_ = tokens;
        checkValidator();
    }

    // the validator of a config can be replaced after this element was created
    private SessionValidator<?, ?, ?> checkValidator() {
        var validator = getAuthConfig().sessionValidator();
        if (null == validator) {
            throw new TokenAuthenticationException("The authentication config has no session validator.");
        }
        if (validator == checkedValidator_) {
            return validator;
        }

        if (!OWN_VALIDATORS.contains(validator.getClass())) {
            try {
                // a subclass that changes the rules for sessions has to do that for tokens too
                var type = validator.getClass();
                var rules = type.getMethod("isUserAuthorized", long.class, String.class).getDeclaringClass();
                if (rules == SessionValidator.class ||
                    !type.getMethod("validateSession", String.class, String.class, SessionAttributes.class).getDeclaringClass().isAssignableFrom(rules) ||
                    !type.getMethod("isAccessAuthorized", int.class).getDeclaringClass().isAssignableFrom(rules)) {
                    throw new TokenAuthenticationException("The session validator " + validator.getClass().getName() +
                                                           " has to implement isUserAuthorized(long userId, String role), so that its rules also apply to tokens.");
                }
            } catch (NoSuchMethodException e) {
                throw new TokenAuthenticationException("The session validator " + validator.getClass().getName() + " has no isUserAuthorized method.");
            }
        }
        checkedValidator_ = validator;
        return validator;
    }

    /**
     * Hook method that is called when a request is refused, whose
     * implementation can print another answer.
     * <p>The default implementation sets the status and, for 401, the
     * {@code WWW-Authenticate} header that the client needs. The route is never
     * reached afterwards.
     *
     * @param c      the context of the request
     * @param status {@code 401} when there's no valid token; or
     *               <p>{@code 403} when its user isn't authorized
     * @param error  {@code invalid_token} when there's a token that can't be
     *               used; or
     *               <p>{@code null} otherwise
     * @since 1.11.0
     */
    protected void refused(Context c, int status, String error) {
        c.setStatus(status);
        if (status == Context.SC_UNAUTHORIZED) {
            c.setHeader("WWW-Authenticate", error == null ? "Bearer" : "Bearer error=\"" + error + "\"");
            c.print("A valid token is required.");
        } else {
            c.print("The user of this token isn't authorized.");
        }
    }

    public void process(Context c)
    throws Exception {
        initializeIdentified(c);

        // an element for the pages may already have found the user of a cookie
        c.removeAttribute(Identified.class.getName());
        c.removeAttribute(getAuthConfig().identityAttributeName());

        var validator = checkValidator();
        if (getAuthConfig().role() != null && !(validator.getCredentialsManager() instanceof RoleUsersManager)) {
            throw new TokenAuthenticationException("The role '" + getAuthConfig().role() + "' is required, but the credentials manager has no roles.");
        }

        var header = c.header("Authorization");
        if (header == null || !header.trim().regionMatches(true, 0, "bearer", 0, 6)) {
            refuse(c, Context.SC_UNAUTHORIZED, null);
        }
        var identity = getIdentity(c);
        if (identity == null) {
            refuse(c, Context.SC_UNAUTHORIZED, "invalid_token");
        }
        if (!validator.isUserAuthorized(identity.getAttributes().getUserId(), getAuthConfig().role())) {
            refuse(c, Context.SC_FORBIDDEN, null);
        }

        c.setAttribute(Identified.class.getName(), this);
        c.setAttribute(getAuthConfig().identityAttributeName(), identity);
    }

    /**
     * Retrieves the token that a request arrived with, for instance to note
     * its name with what was changed.
     *
     * @param c the context of the request
     * @return the token; or
     * <p>{@code null} when this element isn't in front of the route
     * @since 1.11.0
     */
    public static AuthToken token(Context c) {
        return (AuthToken) c.attribute(TOKEN_ATTRIBUTE);
    }

    private void refuse(Context c, int status, String error) {
        refused(c, status, error);
        // stop the chain so the protected route doesn't run
        c.respond();
    }

    /**
     * Retrieves the user that the token of a request belongs to.
     * <p>This doesn't tell whether that user is authorized.
     *
     * @param c the context of the request
     * @return the identity of the user; or
     * <p>{@code null} when there's no valid token
     * @since 1.11.0
     */
    @Override
    public RoleUserIdentity getIdentity(Context c) {
        var header = c.header("Authorization");
        var matcher = header == null ? null : BEARER.matcher(header.trim());
        if (matcher == null || !matcher.matches()) {
            return null;
        }
        if (!(checkValidator().getCredentialsManager() instanceof IdentifiableUsersManager users)) {
            throw new TokenAuthenticationException("The credentials manager has to be an IdentifiableUsersManager to find the user of a token.");
        }

        var token = tokens_.getToken(matcher.group(1));
        if (token == null) {
            return null;
        }
        // the id of a removed user can have been given to another one
        var attributes = users.getAttributes(token.login());
        if (attributes == null || attributes.getUserId() != token.userId()) {
            return null;
        }
        c.setAttribute(TOKEN_ATTRIBUTE, token);
        return new RoleUserIdentity(token.login(), attributes);
    }
}
