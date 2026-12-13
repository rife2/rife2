/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples;

import org.junit.jupiter.api.Test;
import rife.test.MockConversation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelloCrudTest {
    @Test
    void verifyHelloCrudAsPartOfAllExamples() {
        var all = new HelloAll();
        var m = new MockConversation(all);
        var index = m.doRequest("/").getText();
        for (var path : new String[]{"shop/", "newsroom/admin/", "helpdesk/", "meetups/"}) {
            assertTrue(index.contains("<a href=\"http://localhost/" + path + "\">"), path);
        }

        all.crud.install();
        try {
            assertEquals("Overview · Corner Shop", m.doRequest("/shop/").getParsedHtml().getTitle());
            assertEquals("Overview · Helpdesk", m.doRequest("/helpdesk/").getParsedHtml().getTitle());
            assertEquals("Overview · Meetups", m.doRequest("/meetups/").getParsedHtml().getTitle());
            // the newsroom asks who you are first
            assertTrue(m.doRequest("/newsroom/admin/").getHeader("Location").endsWith("/newsroom/login"));
            // and every administration has styles of its own
            for (var style : new String[]{"/shop-style", "/newsroom-style", "/helpdesk-style", "/meetups-style"}) {
                assertTrue(m.doRequest(style).getText().contains(".crud-admin {"), style);
            }
        } finally {
            all.crud.remove();
        }
    }
}
