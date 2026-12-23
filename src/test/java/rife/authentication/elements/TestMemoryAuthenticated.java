/*
 * Copyright 2001-2023 Geert Bevin (jdevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.elements;

import org.junit.jupiter.api.Test;
import rife.authentication.Credentials;
import rife.authentication.credentialsmanagers.RoleUserAttributes;
import rife.authentication.exceptions.RememberManagerException;
import rife.authentication.remembermanagers.MemoryRemember;
import rife.authentication.sessionmanagers.MemorySessions;
import rife.authentication.sessionvalidators.MemorySessionValidator;
import rife.engine.Site;
import rife.engine.exceptions.RedirectException;
import rife.template.Template;
import rife.template.TemplateFactory;
import rife.test.MockConversation;
import rife.test.MockResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestMemoryAuthenticated {
    @Test
    void testMemoryAuthenticatedBasic() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "guest");

        // other login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevin");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "jdevin");

        // invalid login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "invalid");
        form.setParameter("password", "invalid");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");
    }

    @Test
    void testMemoryAuthenticatedEncrypted() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guestencrypted");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "guestencrypted");

        // other login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevinencrypted");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "jdevinencrypted");

        // invalid login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "invalid");
        form.setParameter("password", "invalid");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");
    }

    @Test
    void testMemoryAuthenticatedRole() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        // missing role

        var response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");

        // login with role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevin");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/admin/landing");

        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "jdevin");

        // login without role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "johndoe");
        form.setParameter("password", "thepassofbass");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");

        // invalid login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "invalid");
        form.setParameter("password", "invalid");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");
    }

    @Test
    void testMemoryAuthenticatedRoleEncrypted() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        // missing role

        var response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guestencrypted");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");

        // login with role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevinencrypted");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/admin/landing");

        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "jdevinencrypted");

        // login without role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "johndoeencrypted");
        form.setParameter("password", "thepassofbass");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");

        // invalid login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/loginAdmin");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "invalid");
        form.setParameter("password", "invalid");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");
    }

    @Test
    void testMemoryAuthenticatedRole2() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        // missing role

        var response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");

        // login with role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevin");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/maint/landing");

        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "jdevin");

        // other login with role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "johndoe");
        form.setParameter("password", "thepassofbass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/maint/landing");

        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "johndoe");

        // invalid login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "invalid");
        form.setParameter("password", "invalid");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");
    }

    @Test
    void testMemoryAuthenticatedRole2Encrypted() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        // missing role

        var response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guestencrypted");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");

        // login with role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevinencrypted");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/maint/landing");

        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "jdevinencrypted");

        // other login with role

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "johndoeencrypted");
        form.setParameter("password", "thepassofbass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/maint/landing");

        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "johndoeencrypted");

        // invalid login

        conversation = new MockConversation(site);
        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        form = response.getParsedHtml().getFormWithName("credentials");
        assertEquals(response.getTemplate().getValue("errors:*"), "");
        form.setParameter("login", "invalid");
        form.setParameter("password", "invalid");
        response = form.submit();

        assertEquals(0, response.getNewCookieNames().size());
        assertEquals(1, response.getParsedHtml().getForms().size());
        assertNotEquals(response.getTemplate().getValue("errors:*"), "");
    }

    @Test
    void testMemoryAuthenticatedRoleIsolation() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        // missing role

        var response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");

        response = conversation.doRequest("http://localhost/loginMaint");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "johndoe");
        form.setParameter("password", "thepassofbass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/maint/landing");

        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "johndoe");

        // visit a section that requires another role

        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");
    }

    @Test
    void testMemoryAuthenticatedRoleIsolation2() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        // missing role

        var response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "guest");

        // visit a section that requires a role

        response = conversation.doRequest("http://localhost/admin/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginAdmin");

        response = conversation.doRequest("http://localhost/maint/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/loginMaint");
    }

    @Test
    void testMemoryAuthenticatedSessionDuration()
    throws Exception {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        site.validator.getSessionManager().setSessionDuration(1000);
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");

        response = conversation.doRequest("http://localhost/login");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "guest");

        Thread.sleep(2000);

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");
    }

    @Test
    void testMemoryAuthenticatedNotEnforce() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/notEnforced/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/notEnforced/username");
        assertEquals(response.getText(), "not logged in");

        response = conversation.doRequest("http://localhost/loginNotEnforced");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/notEnforced/landing");

        response = conversation.doRequest("http://localhost/notEnforced/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/notEnforced/username");
        assertEquals(response.getText(), "guest");

        // change to user login

        response = conversation.doRequest("http://localhost/loginNotEnforced");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevin");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/notEnforced/landing");

        response = conversation.doRequest("http://localhost/notEnforced/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/notEnforced/username");
        assertEquals(response.getText(), "jdevin");
    }

    @Test
    void testMemoryAuthenticatedLogoutTemplate() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/login");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "guest");

        // log out
        assertNotEquals(conversation.getCookieValue("authId"), "");
        response = conversation.doRequest("http://localhost/logout");
        assertEquals(response.getStatus(), 200);
        assertTrue(response.getText().contains("Logged out"));
        assertNull(conversation.getCookieValue("authId"));

        // verify user is logged out
        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");
    }

    @Test
    void testMemoryAuthenticatedLogoutBefore() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/login");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/landing");

        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getText(), "Landing");
        response = conversation.doRequest("http://localhost/username");
        assertEquals(response.getText(), "guest");

        // log out
        assertNotEquals(conversation.getCookieValue("authId"), "");
        response = conversation.doRequest("http://localhost/beforelogout");
        assertEquals(response.getStatus(), 200);
        assertEquals(response.getText(), "logged out");
        assertNull(conversation.getCookieValue("authId"));

        // verify user is logged out
        response = conversation.doRequest("http://localhost/landing");
        assertEquals(response.getStatus(), 302);
        assertEquals(response.getHeader("Location"), "http://localhost/login");
    }

    @Test
    void testMemoryAuthenticatedFilteredTagsNotEnforced() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/notEnforced/template");
        assertEquals(response.getText().trim(), """
            not authenticated
            not matching login1
            not matching login3
            not matching role1
            not matching role2
            not matching role3""");
    }

    @Test
    void testMemoryAuthenticatedFilteredTags() {
        MemoryAuthenticatedSite site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);

        var response = conversation.doRequest("http://localhost/login");
        var form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);

        response = conversation.doRequest("http://localhost/template");
        assertEquals(response.getText().trim(), """
            authenticated
            matching login1
            not matching login3
            not matching role1
            not matching role2
            not matching role3
            """ + conversation.getCookieValue("authId"));

        response = conversation.doRequest("http://localhost/login");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "jdevin");
        form.setParameter("password", "yeolpass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);

        response = conversation.doRequest("http://localhost/template");
        assertEquals(response.getText().trim(), """
            authenticated
            matching login2
            not matching login3
            matching role1
            matching role2
            not matching role3
            """ + conversation.getCookieValue("authId"));

        response = conversation.doRequest("http://localhost/login");
        form = response.getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "johndoe");
        form.setParameter("password", "thepassofbass");
        response = form.submit();

        assertEquals("authId", response.getNewCookieNames().get(0));
        assertEquals(0, response.getParsedHtml().getForms().size());
        assertEquals(response.getStatus(), 302);

        response = conversation.doRequest("http://localhost/template");
        assertEquals(response.getText().trim(), """
            authenticated
            not matching login1
            not matching login3
            not matching role1
            matching role2
            not matching role3
            """ + conversation.getCookieValue("authId"));
    }

    @Test
    void testASessionCanBeStartedFromCode() {
        var site = new MemoryAuthenticatedSite();
        var conversation = new MockConversation(site);
        var response = conversation.doRequest("http://localhost/signin?login=guest");
        assertEquals(List.of("authId"), response.getNewCookieNames());
        assertEquals(302, response.getStatus());
        assertEquals("http://localhost/landing", response.getHeader("Location"));
        assertEquals("Landing", conversation.doRequest("http://localhost/landing").getText());
        assertEquals("guest", conversation.doRequest("http://localhost/username").getText());
        assertTrue(response.getNewCookies().get(0).isHttpOnly());
    }

    // like for a user who's blocked
    private static AuthConfig refusingConfig() {
        var validator = new MemorySessionValidator() {
            @Override
            public boolean isAccessAuthorized(int id) {
                return false;
            }
        };
        validator.getCredentialsManager().addUser("guest", new RoleUserAttributes("guestpass"));
        return new AuthConfig(validator);
    }

    private static String loginErrors(Login login) {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                route("/login", login);
            }
        });
        var form = conversation.doRequest("/login").getParsedHtml().getFormWithName("credentials");
        form.setParameter("login", "guest");
        form.setParameter("password", "guestpass");
        var response = form.submit();
        assertEquals(200, response.getStatus());
        return response.getTemplate().getValue("errors:*");
    }

    @Test
    void testAUserWithoutASessionIsToldAtTheLogin() {
        assertFalse(loginErrors(new Login(refusingConfig(), TemplateFactory.HTML.get("authentication.login"))).isBlank());
        // a login element can have its own message
        assertEquals("Blocked", loginErrors(new Login(refusingConfig(), TemplateFactory.HTML.get("authentication.login")) {
            @Override
            protected void sessionCreationError(Template template, Credentials credentials) {
                template.setValue("errors:*", "Blocked");
            }
        }));
    }

    private static class BlockingSite extends Site {
        boolean blocked = false;
        boolean redirecting = false;
        final MemorySessions sessions = new MemorySessions();
        String rememberId = null;
        final MemoryRemember remember = new MemoryRemember() {
            @Override
            public String createRememberId(long userId)
            throws RememberManagerException {
                return rememberId = super.createRememberId(userId);
            }
        };
        final AuthConfig config;
        final AuthConfig adminConfig;

        BlockingSite() {
            var validator = new MemorySessionValidator() {
                @Override
                public boolean isAccessAuthorized(int id) {
                    return super.isAccessAuthorized(id) && !blocked;
                }
            };
            validator.setSessionManager(sessions);
            validator.setRememberManager(remember);
            validator.getCredentialsManager().addRole("admin");
            validator.getCredentialsManager().addUser("guest", new RoleUserAttributes("guestpass"));
            config = new AuthConfig(validator);
            adminConfig = new AuthConfig(validator).role("admin");
        }

        public void setup() {
            var login = route("/login", new Login(config, TemplateFactory.HTML.get("authentication.loginRemember")) {
                @Override
                protected void sessionCreationError(Template template, Credentials credentials) {
                    if (redirecting) {
                        throw new RedirectException("/details");
                    }
                    super.sessionCreationError(template, credentials);
                }
            });
            before(new Identified(config));
            var who = get("/who", c -> c.print(config.identityAttribute(c) == null ? "nobody" : config.identityAttribute(c).getLogin()));
            get("/start", c -> c.print(config.startSession(c, 0, true) != null));
            config.loginRoute(login).landingRoute(who);
            adminConfig.loginRoute(route("/adminLogin", new Login(adminConfig, TemplateFactory.HTML.get("authentication.loginRemember")))).landingRoute(who);
            get("/adminStart", c -> c.print(adminConfig.startSession(c, 0, true) != null));
        }

        MockResponse login(MockConversation conversation) {
            var form = conversation.doRequest("/login").getParsedHtml().getFormWithName("credentials");
            form.setParameter("login", "guest");
            form.setParameter("password", "guestpass");
            form.setParameter("remember", "true");
            return form.submit();
        }
    }

    private static void assertNothingStays(BlockingSite site, MockConversation conversation) {
        assertEquals(0, site.sessions.countSessions());
        assertNotNull(site.rememberId);
        assertEquals(-1, site.remember.getRememberedUserId(site.rememberId));
        assertEquals("nobody", conversation.doRequest("/who").getText());
        assertTrue(conversation.getCookieValue("authId") == null || conversation.getCookieValue("authId").isEmpty());
        assertTrue(conversation.getCookieValue("rememberId") == null || conversation.getCookieValue("rememberId").isEmpty());
    }

    @Test
    void testARefusedUserKeepsNoSession() {
        var site = new BlockingSite();
        site.blocked = true;
        var conversation = new MockConversation(site);
        var response = site.login(conversation);
        assertEquals(200, response.getStatus());
        assertNothingStays(site, conversation);

        // a page for a first login needs the session
        site.redirecting = true;
        assertEquals(302, site.login(conversation).getStatus());
        assertEquals(1, site.sessions.countSessions());
        assertEquals("guest", conversation.doRequest("/who").getText());
    }

    @Test
    void testARefusedUserIsNoLongerRemembered() {
        var site = new BlockingSite();
        var conversation = new MockConversation(site);
        assertEquals(302, site.login(conversation).getStatus());
        assertEquals("guest", conversation.doRequest("/who").getText());
        site.sessions.eraseAllSessions();

        site.blocked = true;
        var response = conversation.doRequest("/login");
        assertEquals(200, response.getStatus());
        assertNothingStays(site, conversation);
    }

    @Test
    void testARefusedUserCantBeLoggedInFromCode() {
        var site = new BlockingSite();
        var conversation = new MockConversation(site);
        site.blocked = true;
        var response = conversation.doRequest("/start");
        assertEquals("false", response.getText());
        assertNothingStays(site, conversation);

        // nor without the role
        site.blocked = false;
        assertEquals("false", conversation.doRequest("/adminStart").getText());
        assertNothingStays(site, conversation);

        assertEquals("true", conversation.doRequest("/start").getText());
        assertEquals(1, site.sessions.countSessions());
        assertEquals("guest", conversation.doRequest("/who").getText());

        // the earlier login stays
        var auth_id = conversation.getCookieValue("authId");
        assertEquals("false", conversation.doRequest("/adminStart").getText());
        assertEquals(auth_id, conversation.getCookieValue("authId"));
        assertEquals(1, site.sessions.countSessions());
        assertEquals("guest", conversation.doRequest("/who").getText());
    }

    @Test
    void testAUserWithoutTheRoleStaysLoggedInElsewhere() {
        var site = new BlockingSite();
        var conversation = new MockConversation(site);
        site.login(conversation);
        assertEquals(200, conversation.doRequest("/adminLogin").getStatus());
        assertEquals("guest", conversation.doRequest("/who").getText());
        assertEquals(0, site.remember.getRememberedUserId(conversation.getCookieValue("rememberId")));

        site.sessions.eraseAllSessions();
        site.blocked = true;
        assertEquals(200, conversation.doRequest("/adminLogin").getStatus());
        assertNothingStays(site, conversation);
    }

    @Test
    void testAValidatorThatFailsLeavesNoSession() {
        var sessions = new MemorySessions();
        var validator = new MemorySessionValidator() {
            @Override
            public boolean isAccessAuthorized(int id) {
                throw new IllegalStateException();
            }
        };
        validator.setSessionManager(sessions);
        var config = new AuthConfig(validator);
        var conversation = new MockConversation(new Site() {
            public void setup() {
                get("/start", c -> {
                    assertThrows(IllegalStateException.class, () -> config.startSession(c, 0, false));
                    c.print("done");
                });
            }
        });
        assertEquals("done", conversation.doRequest("/start").getText());
        assertEquals(0, sessions.countSessions());
    }
}
