/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples;

import rife.authentication.credentialsmanagers.RoleUserAttributes;
import rife.authentication.elements.AuthConfig;
import rife.authentication.elements.Authenticated;
import rife.authentication.elements.Login;
import rife.authentication.elements.Logout;
import rife.authentication.sessionvalidators.MemorySessionValidator;
import rife.engine.Route;
import rife.engine.Router;
import rife.engine.Server;
import rife.engine.Site;
import rife.template.TemplateFactory;
import rife.tools.StringEncryptor;

public class HelloAuthentication extends Site {
    final MemorySessionValidator validator = new MemorySessionValidator();
    final AuthConfig config = new AuthConfig(validator);

    Route login;
    Route landing;
    Route logout;

    public void setup() {
        login = getPost("/login", new Login(config, TemplateFactory.HTML.get("HelloLogin")));
        group(new Router() {
            public void setup() {
                before(new Authenticated(config));

                landing = get("/authentication", c -> {
                    var t = c.template("HelloAuthenticated");
                    t.setValue("user", config.identityAttribute(c).getLogin());
                    c.print(t);
                });
                // a link from another site can't send a POST
                logout = post("/logout", new Logout(config, TemplateFactory.HTML.get("HelloLogout")));
            }
        });

        config
            .role("admin")
            .loginRoute(login)
            .landingRoute(landing);

        validator.getCredentialsManager()
            .addRole("admin")
            .addRole("editor")
            .addUser("testUser1", new RoleUserAttributes()
                .password("PBKDF2:600000:roZlScz9Pr5yssl1IeiGTg==:FRo1/be77KSeJqoLf6Cs/yNUyZG0Z6zCu+I1NyGr3c4=")) // testPassword1
            .addUser("testUser2", new RoleUserAttributes()
                .password("PBKDF2:600000:1x1WByoObjzPN2ir6nHZbA==:fPwHM4gzoDy+xsyEW65LAiMiPELWrpc9tFkzek5cH0E=")  // testPassword2
                .roles("admin", "editor"))
            .setPasswordEncryptor(StringEncryptor.PBKDF2);
    }

    public static void main(String[] args) {
        new Server().start(new HelloAuthentication());
    }
}