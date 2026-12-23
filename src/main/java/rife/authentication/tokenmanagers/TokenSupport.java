/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers;

import rife.authentication.AuthToken;
import rife.authentication.TokenManager;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.tools.UniqueIDGenerator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;

// what both managers do the same way
class TokenSupport {
    private TokenSupport() {
    }

    static void validate(RoleUserIdentity user, String name, Duration validity) {
        if (null == user) throw new IllegalArgumentException("user can't be null");
        if (user.getAttributes().getUserId() < 0) throw new IllegalArgumentException("The user '" + user.getLogin() + "' has no id");
        if (null == name || name.isBlank()) throw new IllegalArgumentException("name can't be empty");
        if (name.length() > TokenManager.MAX_NAME_LENGTH) throw new IllegalArgumentException("name can't be longer than " + TokenManager.MAX_NAME_LENGTH + " characters");
        if (validity != null && (validity.isNegative() || validity.isZero())) throw new IllegalArgumentException("validity has to be positive");
        if (validity != null) {
            try {
                now().plus(validity).toEpochMilli();
            } catch (ArithmeticException | DateTimeException e) {
                throw new IllegalArgumentException("validity is too long, use null for a token that never expires", e);
            }
        }
    }

    static String generate() {
        return TokenManager.TOKEN_PREFIX + UniqueIDGenerator.generate();
    }

    // the precision that a database keeps
    static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    // The token itself is random enough that a slow hash isn't needed.
    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // stored once an hour, so that most requests don't write
    static boolean isUseStored(AuthToken token, Instant now) {
        return token.lastUsed() != null && now.isBefore(token.lastUsed().plus(1, ChronoUnit.HOURS));
    }

    static AuthToken used(AuthToken token, Instant now) {
        return new AuthToken(token.id(), token.userId(), token.login(), token.name(), token.created(), token.expires(), now);
    }

    static boolean isExpired(Instant expires) {
        return expires != null && !expires.isAfter(Instant.now());
    }
}
