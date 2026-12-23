/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.authentication.AuthToken;
import rife.authentication.TokenManager;
import rife.authentication.credentialsmanagers.RoleUserAttributes;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.exceptions.TokenManagerException;
import rife.config.RifeConfig;
import rife.database.Datasource;
import rife.database.DbQueryManager;
import rife.database.RowProcessor;
import rife.database.TestDatasources;
import rife.database.queries.Select;
import rife.database.queries.Update;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestTokens {
    private static final RoleUserIdentity ANNA = new RoleUserIdentity("anna", new RoleUserAttributes(7));
    private static final RoleUserIdentity BERT = new RoleUserIdentity("bert", new RoleUserAttributes(8));

    private static List<AuthToken> list(TokenManager tokens, long userId) {
        var result = new ArrayList<AuthToken>();
        assertEquals(tokens.listTokens(userId, result::add), !result.isEmpty());
        return result;
    }

    private static List<String> names(TokenManager tokens, long userId) {
        return list(tokens, userId).stream().map(AuthToken::name).sorted().toList();
    }

    private static void check(TokenManager tokens) {
        var before = Instant.now().minusMillis(1);
        var laptop = tokens.createToken(ANNA, "Laptop", Duration.ofDays(90));
        var server = tokens.createToken(ANNA, "Server \u2615", null);
        var other = tokens.createToken(BERT, "Laptop", Duration.ofDays(1));

        assertTrue(laptop.matches("rife2_[A-Za-z0-9_-]{36}"), laptop);
        assertNotEquals(laptop, server);

        assertNull(list(tokens, 7).get(0).lastUsed());
        var found = tokens.getToken(laptop);
        assertTrue(found.lastUsed().isAfter(before) && !found.lastUsed().isAfter(Instant.now()));
        assertEquals(7, found.userId());
        assertEquals("anna", found.login());
        assertEquals("Laptop", found.name());
        assertTrue(found.created().isAfter(before) && !found.created().isAfter(Instant.now()));
        assertEquals(found.created().plus(Duration.ofDays(90)), found.expires());
        assertFalse(laptop.contains(found.id()));
        assertNull(tokens.getToken(server).expires());
        assertEquals("Server \u2615", tokens.getToken(server).name());
        assertEquals(8, tokens.getToken(other).userId());

        for (var wrong : new String[]{null, "", "rife2_", found.id(), laptop.substring(6), laptop.toLowerCase(), laptop + " ", TokenSupport.hash(laptop)}) {
            assertNull(tokens.getToken(wrong), wrong);
        }

        assertEquals(List.of("Laptop", "Server \u2615"), names(tokens, 7));
        assertEquals(found, list(tokens, 7).stream().filter(t -> t.id().equals(found.id())).findFirst().orElseThrow());
        assertEquals(List.of(), list(tokens, 9));
        var seen = new ArrayList<String>();
        assertTrue(tokens.listTokens(7, t -> {
            seen.add(t.name());
            return false;
        }));
        assertEquals(1, seen.size());

        // only the user it belongs to can erase it
        assertFalse(tokens.eraseToken(8, found.id()));
        assertFalse(tokens.eraseToken(7, "unknown"));
        assertFalse(tokens.eraseToken(7, null));
        assertNotNull(tokens.getToken(laptop));
        assertTrue(tokens.eraseToken(7, found.id()));
        assertFalse(tokens.eraseToken(7, found.id()));
        assertNull(tokens.getToken(laptop));
        assertNotNull(tokens.getToken(server));

        tokens.createToken(ANNA, "Phone", null);
        assertTrue(tokens.eraseUserTokens(7));
        assertFalse(tokens.eraseUserTokens(7));
        assertNull(tokens.getToken(server));
        assertNotNull(tokens.getToken(other));
        tokens.eraseAllTokens();
        assertNull(tokens.getToken(other));

        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(null, "a", null));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(new RoleUserIdentity("carl", new RoleUserAttributes()), "a", null));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(ANNA, null, null));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(ANNA, " ", null));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(ANNA, "a".repeat(101), null));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(ANNA, "a", Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(ANNA, "a", Duration.ofDays(-1)));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(ANNA, "a", Duration.ofDays(200_000_000_000L)));
        assertThrows(IllegalArgumentException.class, () -> tokens.createToken(ANNA, "a", Duration.ofSeconds(Long.MAX_VALUE)));
        assertThrows(IllegalArgumentException.class, () -> tokens.listTokens(7, null));
        assertEquals(List.of(), list(tokens, 7));
        assertNotNull(tokens.createToken(ANNA, "a".repeat(100), null));
    }

    @Test
    void testMemoryTokens()
    throws Exception {
        var tokens = new MemoryTokens();
        check(tokens);

        tokens.eraseAllTokens();
        tokens.setTokenPurgeFrequency(0);
        var shortly = tokens.createToken(ANNA, "Shortly", Duration.ofMillis(1));
        var always = tokens.createToken(ANNA, "Always", null);
        Thread.sleep(5);
        assertNull(tokens.getToken(shortly));
        assertEquals(List.of("Always", "Shortly"), names(tokens, 7));
        tokens.purgeTokens();
        assertEquals(List.of("Always"), names(tokens, 7));
        assertNotNull(tokens.getToken(always));

        tokens.createToken(ANNA, "Shortly", Duration.ofMillis(1));
        Thread.sleep(5);
        tokens.setTokenPurgeFrequency(1000);
        tokens.createToken(ANNA, "New", null);
        assertEquals(List.of("Always", "New"), names(tokens, 7));
        assertThrows(IllegalArgumentException.class, () -> tokens.setTokenPurgeScale(0));
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testDatabaseTokens(Datasource datasource) {
        var tokens = DatabaseTokensFactory.instance(datasource);
        var manager = new DbQueryManager(datasource);
        var table = RifeConfig.authentication().getTableToken();
        tokens.setTokenPurgeFrequency(0);
        assertTrue(tokens.install());
        try {
            assertTrue(tokens.install());
            check(tokens);

            tokens.eraseAllTokens();
            var token = tokens.createToken(ANNA, "Laptop", Duration.ofDays(1));
            var always = tokens.createToken(ANNA, "Always", null);
            var stored = new ArrayList<String>();
            manager.executeFetchAll(new Select(datasource).from(table), (RowProcessor) rs -> {
                for (var i = 1; i <= rs.getMetaData().getColumnCount(); ++i) {
                    stored.add(rs.getString(i));
                }
            });
            assertEquals(16, stored.size());
            for (var value : stored) {
                assertFalse(value != null && (token.contains(value) && value.length() > 5 || value.contains(token.substring(6))), value);
            }

            // the use is only stored again after an hour
            var now = System.currentTimeMillis();
            for (var minutes : List.of(59, 61)) {
                var earlier = now - minutes * 60_000L;
                manager.executeUpdate(new Update(datasource).table(table).field("lastUsed", earlier).where("name", "=", "Laptop"));
                var used = tokens.getToken(token).lastUsed();
                assertEquals(minutes == 59, used.toEpochMilli() == earlier);
                assertEquals(used, list(tokens, 7).stream().filter(t -> t.name().equals("Laptop")).findFirst().orElseThrow().lastUsed());
                assertNull(list(tokens, 7).stream().filter(t -> t.name().equals("Always")).findFirst().orElseThrow().lastUsed());
            }

            // it's refused before it's purged
            manager.executeUpdate(new Update(datasource).table(table).field("expires", System.currentTimeMillis() - 1).where("name", "=", "Laptop"));
            assertNull(tokens.getToken(token));
            assertEquals(List.of("Always", "Laptop"), names(tokens, 7));
            tokens.setTokenPurgeFrequency(1000);
            tokens.createToken(BERT, "New", null);
            assertEquals(List.of("Always"), names(tokens, 7));
            assertNotNull(tokens.getToken(always));

            // the processor can use the manager itself
            tokens.listTokens(7, t -> tokens.eraseToken(7, t.id()));
            assertEquals(List.of(), list(tokens, 7));
        } finally {
            tokens.setTokenPurgeFrequency(RifeConfig.authentication().getTokenPurgeFrequency());
            assertTrue(tokens.remove());
            assertThrows(TokenManagerException.class, tokens::remove);
        }
        assertThrows(TokenManagerException.class, () -> tokens.getToken("a"));
        assertThrows(TokenManagerException.class, () -> tokens.createToken(ANNA, "a", null));
        assertThrows(TokenManagerException.class, () -> tokens.listTokens(7, t -> true));
        assertThrows(TokenManagerException.class, () -> tokens.eraseUserTokens(7));
        assertThrows(TokenManagerException.class, tokens::purgeTokens);
    }
}
