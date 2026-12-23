/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.elements;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.authentication.CredentialsManager;
import rife.authentication.RememberManager;
import rife.authentication.SessionAttributes;
import rife.authentication.credentialsmanagers.MemoryUsers;
import rife.authentication.credentialsmanagers.RoleUserAttributes;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.elements.exceptions.TokenAuthenticationException;
import rife.authentication.sessionmanagers.MemorySessions;
import rife.authentication.sessionvalidators.BasicSessionValidator;
import rife.authentication.sessionvalidators.DatabaseSessionValidatorFactory;
import rife.authentication.sessionvalidators.MemorySessionValidator;
import rife.authentication.tokenmanagers.DatabaseTokensFactory;
import rife.authentication.tokenmanagers.MemoryTokens;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.engine.Context;
import rife.engine.RequestMethod;
import rife.engine.Router;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rife.test.MockResponse;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestTokenAuthenticated {
    private final MemorySessionValidator validator_ = new MemorySessionValidator();
    private final MemoryTokens tokens_ = new MemoryTokens();
    private final List<String> ran_ = new ArrayList<>();
    private final MemoryUsers users_ = validator_.getCredentialsManager();

    @BeforeEach
    void setup() {
        users_.addRole("admin");
        users_.addUser("annette", new RoleUserAttributes().password("secret").role("admin"));
        users_.addUser("bertrand", new RoleUserAttributes("secret"));
    }

    private RoleUserIdentity user(String login) {
        return new RoleUserIdentity(login, users_.getAttributes(login));
    }

    private Site site(TokenAuthenticated element) {
        return new Site() {
            public void setup() {
                group(new Router() {
                    public void setup() {
                        before(element);
                        route("/api", c -> {
                            var identity = element.getAuthConfig().identityAttribute(c);
                            ran_.add(identity.getLogin());
                            c.print(identity.getLogin());
                        });
                        get("/tags", c -> c.print(c.template("filtered_tags_auth")));
                    }
                });
            }
        };
    }

    private static MockResponse call(MockConversation conversation, String authorization) {
        var request = new MockRequest().method(RequestMethod.POST);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return conversation.doRequest("/api", request);
    }

    private void assertRefused(int status, String authenticate, MockResponse response) {
        assertEquals(status, response.getStatus());
        assertEquals(authenticate, response.getHeader("WWW-Authenticate"));
        assertEquals(List.of(), ran_);
    }

    @Test
    void testTokens()
    throws Exception {
        var conversation = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator_), tokens_)));
        var token = tokens_.createToken(user("annette"), "Laptop", Duration.ofDays(1));

        for (var none : new String[]{null, "Basic YW5uYTpzZWNyZXQ=", "", token}) {
            assertRefused(401, "Bearer", call(conversation, none));
        }
        for (var wrong : List.of("Bearer", "Bearer ", "Bearer a b", "Bearer unknown", "Bearer " + token + "a", "Bearer \u00e9", "Bearer" + token)) {
            assertRefused(401, "Bearer error=\"invalid_token\"", call(conversation, wrong));
        }
        assertEquals("annette", call(conversation, "Bearer " + token).getText());
        assertEquals("annette", call(conversation, "bearer  " + token + " ").getText());

        ran_.clear();
        assertRefused(401, "Bearer", conversation.doRequest("/api?access_token=" + token + "&token=" + token));
        assertRefused(401, "Bearer", conversation.doRequest("/api", new MockRequest().method(RequestMethod.OPTIONS)
            .header("Origin", "https://other.example").header("Access-Control-Request-Headers", "authorization")));

        tokens_.eraseUserTokens(users_.getUserId("annette"));
        assertRefused(401, "Bearer error=\"invalid_token\"", call(conversation, "Bearer " + token));
        tokens_.setTokenPurgeFrequency(0);
        var expired = tokens_.createToken(user("annette"), "Laptop", Duration.ofMillis(1));
        Thread.sleep(5);
        assertRefused(401, "Bearer error=\"invalid_token\"", call(conversation, "Bearer " + expired));
    }

    @Test
    void testATokenIsAlwaysRequired() {
        var config = new AuthConfig(validator_).enforceAuthentication(false);
        assertRefused(401, "Bearer", call(new MockConversation(site(new TokenAuthenticated(config, tokens_))), null));
    }

    @Test
    void testRoles() {
        var conversation = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator_).role("admin"), tokens_)));
        assertRefused(403, null, call(conversation, "Bearer " + tokens_.createToken(user("bertrand"), "a", null)));
        assertRefused(401, "Bearer", call(conversation, null));

        var token = tokens_.createToken(user("annette"), "a", null);
        assertEquals("annette", call(conversation, "Bearer " + token).getText());
        ran_.clear();
        users_.updateUser("annette", new RoleUserAttributes(users_.getUserId("annette"), "secret"));
        assertRefused(403, null, call(conversation, "Bearer " + token));
    }

    @Test
    void testRemovedUsers() {
        var conversation = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator_), tokens_)));
        var id = users_.getUserId("annette");
        var token = tokens_.createToken(user("annette"), "a", null);
        users_.removeUser("annette");
        assertRefused(401, "Bearer error=\"invalid_token\"", call(conversation, "Bearer " + token));
        // somebody else got the login
        users_.addUser("annette", new RoleUserAttributes(id + 100, "secret"));
        assertRefused(401, "Bearer error=\"invalid_token\"", call(conversation, "Bearer " + token));
    }

    @Test
    void testTheCookieOfThePagesDoesntCount() {
        var config = new AuthConfig(validator_);
        var tokenized = new TokenAuthenticated(config, tokens_) {
            protected void refused(Context c, int status, String error) {
                assertNull(config.identityAttribute(c));
                assertNull(Identified.getIdentifiedElementInRequest(c));
                super.refused(c, status, error);
            }
        };
        var site = new Site() {
            public void setup() {
                config.loginRoute(get("/login", c -> c.print("login")));
                get("/start", c -> config.startSession(c, users_.getUserId("bertrand"), false));
                group(new Router() {
                    public void setup() {
                        before(new Identified(config));
                        get("/page", c -> c.print(config.identityAttribute(c).getLogin()));
                        group(new Router() {
                            public void setup() {
                                before(tokenized);
                                route("/api", c -> {
                                    ran_.add("api");
                                    c.print(config.identityAttribute(c).getLogin() + " " + (Identified.getIdentifiedElementInRequest(c) == tokenized));
                                });
                            }
                        });
                    }
                });
            }
        };
        var conversation = new MockConversation(site);
        conversation.doRequest("/start");
        assertEquals("bertrand", conversation.doRequest("/page").getText());
        assertRefused(401, "Bearer", call(conversation, null));
        assertEquals("annette true", call(conversation, "Bearer " + tokens_.createToken(user("annette"), "a", null)).getText());
    }

    @Test
    void testRefusedCanBeReplaced() {
        var conversation = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator_).role("admin"), tokens_) {
            protected void refused(Context c, int status, String error) {
                c.setStatus(status);
                c.print("{\"status\": " + status + ", \"error\": " + error + "}");
            }
        }));
        var response = call(conversation, null);
        assertRefused(401, null, response);
        assertEquals("{\"status\": 401, \"error\": null}", response.getText());
        assertEquals("{\"status\": 401, \"error\": invalid_token}", call(conversation, "Bearer a").getText());
        assertEquals("{\"status\": 403, \"error\": null}", call(conversation, "Bearer " + tokens_.createToken(user("bertrand"), "a", null)).getText());
    }

    @Test
    void testTheTokenOfARequest() {
        var auth = new AuthConfig(validator_);
        var element = new TokenAuthenticated(auth, tokens_);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/page", c -> c.print(String.valueOf(TokenAuthenticated.token(c))));
                group(new Router() {
                    public void setup() {
                        before(element);
                        get("/api", c -> c.print(TokenAuthenticated.token(c).name()));
                    }
                });
            }
        });
        var request = new MockRequest().header("Authorization", "Bearer " + tokens_.createToken(user("annette"), "cli", null));
        assertEquals("cli", conversation.doRequest("/api", request).getText());
        assertEquals("null", conversation.doRequest("/page").getText());
    }

    @Test
    void testAuthTags() {
        var conversation = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator_), tokens_)));
        var response = conversation.doRequest("/tags", new MockRequest().header("Authorization", "Bearer " + tokens_.createToken(user("annette"), "a", null)));
        assertEquals(200, response.getStatus());
        assertTrue(response.getText().contains("\nmatching role1"), response.getText());
    }

    static class BlockingValidator extends BasicSessionValidator<MemoryUsers, MemorySessions, RememberManager> {
        public int validateSession(String authId, String authData, SessionAttributes attributes) {
            return SESSION_INVALID;
        }
    }

    static class CompleteValidator extends BlockingValidator {
        public boolean isUserAuthorized(long userId, String role) {
            return super.isUserAuthorized(userId, role) && !"bertrand".equals(getCredentialsManager().getLogin(userId));
        }
    }

    @Test
    void testAValidatorOfTheSiteHasToKnowAboutTokens() {
        var blocking = new BlockingValidator();
        blocking.setCredentialsManager(users_);
        var message = assertThrows(TokenAuthenticationException.class, () -> new TokenAuthenticated(new AuthConfig(blocking), tokens_)).getMessage();
        assertTrue(message.contains("BlockingValidator") && message.contains("isUserAuthorized"), message);
        // also when it adds nothing that can be seen
        assertThrows(TokenAuthenticationException.class, () -> new TokenAuthenticated(new AuthConfig(new MemorySessionValidator() {}), tokens_));
        assertThrows(TokenAuthenticationException.class, () -> new TokenAuthenticated(new AuthConfig(null), tokens_));

        var complete = new CompleteValidator();
        complete.setCredentialsManager(users_);
        // rules that are added in a subclass don't count for tokens either
        var stricter = List.of(
            new CompleteValidator() {
                public int validateSession(String authId, String authData, SessionAttributes attributes) {
                    return SESSION_INVALID;
                }
            },
            new CompleteValidator() {
                public boolean isAccessAuthorized(int id) {
                    return false;
                }
            });
        for (var validator : stricter) {
            assertThrows(TokenAuthenticationException.class, () -> new TokenAuthenticated(new AuthConfig(validator), tokens_));
        }

        // a subclass of one that has the method is fine
        var derived = new CompleteValidator() {};
        derived.setCredentialsManager(users_);
        for (var validator : List.of(complete, derived)) {
            ran_.clear();
            var conversation = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator), tokens_)));
            assertRefused(403, null, call(conversation, "Bearer " + tokens_.createToken(user("bertrand"), "a", null)));
            assertEquals("annette", call(conversation, "Bearer " + tokens_.createToken(user("annette"), "a", null)).getText());
        }
        assertThrows(IllegalArgumentException.class, () -> new TokenAuthenticated(null, tokens_));
        assertThrows(IllegalArgumentException.class, () -> new TokenAuthenticated(new AuthConfig(validator_), null));
    }

    private static void assertFails(MockConversation conversation, String token, String message) {
        var response = call(conversation, "Bearer " + token);
        assertEquals(500, response.getStatus());
        assertTrue(response.getText().contains(message), response.getText());
    }

    @Test
    void testAValidatorThatIsReplacedIsCheckedAgain() {
        var config = new AuthConfig(validator_);
        var conversation = new MockConversation(site(new TokenAuthenticated(config, tokens_)));
        var token = tokens_.createToken(user("annette"), "a", null);
        assertEquals("annette", call(conversation, "Bearer " + token).getText());
        ran_.clear();
        config.sessionValidator(new BlockingValidator());
        assertFails(conversation, token, "isUserAuthorized");
        assertEquals(List.of(), ran_);
    }

    @Test
    void testCredentialsManagersThatCantBeUsed() {
        var token = tokens_.createToken(user("annette"), "a", null);
        CredentialsManager without = credentials -> 1;
        var validator = new BasicSessionValidator<CredentialsManager, MemorySessions, RememberManager>();
        validator.setCredentialsManager(without);
        assertFails(new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator), tokens_))), token, "IdentifiableUsersManager");
        assertFails(new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator).role("admin"), tokens_))), token, "has no roles");
        assertEquals(List.of(), ran_);
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testDatabase(Datasource datasource) {
        var validator = DatabaseSessionValidatorFactory.instance(datasource);
        var users = validator.getCredentialsManager();
        var tokens = DatabaseTokensFactory.instance(datasource);
        users.install();
        tokens.install();
        try {
            users.addRole("admin");
            users.addUser("annette", new RoleUserAttributes().password("secret").role("admin"));
            users.addUser("bertrand", new RoleUserAttributes("secret"));
            var anna = tokens.createToken(new RoleUserIdentity("annette", users.getAttributes("annette")), "a", Duration.ofDays(1));
            var bert = tokens.createToken(new RoleUserIdentity("bertrand", users.getAttributes("bertrand")), "b", null);
            var all = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator), tokens)));
            var admins = new MockConversation(site(new TokenAuthenticated(new AuthConfig(validator).role("admin"), tokens)));
            assertRefused(403, null, call(admins, "Bearer " + bert));
            assertEquals("bertrand", call(all, "Bearer " + bert).getText());
            assertEquals("annette", call(admins, "Bearer " + anna).getText());

            // another user that's added afterwards doesn't get the token
            ran_.clear();
            users.removeUser("bertrand");
            users.addUser("carlotta", new RoleUserAttributes("secret"));
            assertRefused(401, "Bearer error=\"invalid_token\"", call(all, "Bearer " + bert));
        } finally {
            tokens.remove();
            users.remove();
        }
    }
}
