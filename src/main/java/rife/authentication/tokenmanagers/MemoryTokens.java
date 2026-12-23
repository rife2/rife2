/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers;

import rife.authentication.AuthToken;
import rife.authentication.ListTokens;
import rife.authentication.TokenManager;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.config.RifeConfig;
import rife.tools.UniqueIDGenerator;

import java.time.Duration;
import java.util.Comparator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps tokens in memory, so they're all gone after a restart. This is meant
 * for tests and for trying things out.
 *
 * @see DatabaseTokens
 * @since 1.11.0
 */
public class MemoryTokens implements TokenManager {
    private volatile int tokenPurgeFrequency_ = RifeConfig.authentication().getTokenPurgeFrequency();
    private volatile int tokenPurgeScale_ = RifeConfig.authentication().getTokenPurgeScale();

    // by the hash of the token
    private final ConcurrentHashMap<String, AuthToken> tokens_ = new ConcurrentHashMap<>();

    /**
     * Retrieves how often the expired tokens are purged when one is created.
     *
     * @return the number of times out of the purge scale
     * @see #getTokenPurgeScale()
     * @since 1.11.0
     */
    public int getTokenPurgeFrequency() {
        return tokenPurgeFrequency_;
    }

    /**
     * Sets how often the expired tokens are purged when one is created.
     *
     * @param frequency the number of times out of the purge scale, 0 to never
     *                  purge
     * @see #setTokenPurgeScale(int)
     * @since 1.11.0
     */
    public void setTokenPurgeFrequency(int frequency) {
        tokenPurgeFrequency_ = frequency;
    }

    /**
     * Retrieves the scale of the purge frequency.
     *
     * @return the scale
     * @since 1.11.0
     */
    public int getTokenPurgeScale() {
        return tokenPurgeScale_;
    }

    /**
     * Sets the scale of the purge frequency.
     *
     * @param scale the scale
     * @since 1.11.0
     */
    public void setTokenPurgeScale(int scale) {
        if (scale <= 0) throw new IllegalArgumentException("scale has to be bigger than 0.");

        tokenPurgeScale_ = scale;
    }

    private void purgeSometimes() {
        if (ThreadLocalRandom.current().nextInt(tokenPurgeScale_) < tokenPurgeFrequency_) {
            purgeTokens();
        }
    }

    public String createToken(RoleUserIdentity user, String name, Duration validity) {
        TokenSupport.validate(user, name, validity);
        purgeSometimes();

        var token = TokenSupport.generate();
        var created = TokenSupport.now();
        tokens_.put(TokenSupport.hash(token), new AuthToken(UniqueIDGenerator.generate().toString(),
            user.getAttributes().getUserId(), user.getLogin(), name, created, validity == null ? null : created.plus(validity), null));
        return token;
    }

    public AuthToken getToken(String token) {
        if (null == token) {
            return null;
        }
        var now = TokenSupport.now();
        // nothing is added when it's erased at the same time
        var used = tokens_.computeIfPresent(TokenSupport.hash(token), (hash, found) ->
            TokenSupport.isUseStored(found, now) ? found : TokenSupport.used(found, now));
        return used == null || TokenSupport.isExpired(used.expires()) ? null : used;
    }

    public boolean eraseToken(long userId, String tokenId) {
        return tokens_.values().removeIf(t -> t.userId() == userId && t.id().equals(tokenId));
    }

    public boolean eraseUserTokens(long userId) {
        return tokens_.values().removeIf(t -> t.userId() == userId);
    }

    public boolean listTokens(long userId, ListTokens processor) {
        if (null == processor) throw new IllegalArgumentException("processor can't be null");

        var found = tokens_.values().stream()
            .filter(t -> t.userId() == userId)
            .sorted(Comparator.comparing(AuthToken::created).thenComparing(AuthToken::id))
            .toList();
        for (var token : found) {
            if (!processor.foundToken(token)) {
                break;
            }
        }
        return !found.isEmpty();
    }

    public void eraseAllTokens() {
        tokens_.clear();
    }

    public void purgeTokens() {
        tokens_.values().removeIf(t -> TokenSupport.isExpired(t.expires()));
    }
}
