/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.credentialsmanagers;

import rife.tools.StringEncryptor;

import java.security.NoSuchAlgorithmException;

// an unknown login takes as long to refuse as a wrong password, so the
// time of the answer doesn't tell which logins exist
final class UnknownLogin {
    private UnknownLogin() {
    }

    static boolean isAdaptive(StringEncryptor encryptor) {
        return encryptor != null && encryptor.requiresAdaptiveVerification();
    }

    // a fresh hash with the default cost, which nothing that users stored
    // can change
    static void hashWith(StringEncryptor encryptor, String password) {
        if (null == password) {
            return;
        }
        try {
            encryptor.encrypt(password);
        } catch (NoSuchAlgorithmException e) {
            // the login is refused either way
        }
    }

    // without an encryptor, a stored adaptive password tells what a check
    // costs; says whether it could be hashed against
    static boolean hashAgainst(String stored, String password) {
        if (null == password || !isAdaptive(stored)) {
            return false;
        }
        try {
            return StringEncryptor.adaptiveEncrypt(password, stored) != null;
        } catch (NoSuchAlgorithmException e) {
            return false;
        }
    }

    static boolean isAdaptive(String stored) {
        if (null == stored) {
            return false;
        }
        if (stored.startsWith(StringEncryptor.DRUPAL.prefix())) {
            return true;
        }
        var separator = stored.indexOf(':');
        if (separator < 1) {
            return false;
        }
        return isAdaptive(StringEncryptor.getEncryptor(stored.substring(0, separator)));
    }
}
