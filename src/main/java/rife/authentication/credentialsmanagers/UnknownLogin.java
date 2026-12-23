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
        return isAdaptive(encryptorOf(stored));
    }

    // The hash of another encryptor comes back unchanged with the attributes of
    // a user. Anything else that looks like one can be a password.
    static boolean isStoredHash(String password, String stored) {
        return password.equals(stored) && encryptorOf(stored) != null;
    }

    // null when the password is stored as it is
    static StringEncryptor encryptorOf(String stored) {
        if (null == stored) {
            return null;
        }
        if (stored.startsWith(StringEncryptor.DRUPAL.prefix())) {
            return StringEncryptor.DRUPAL;
        }
        var separator = stored.indexOf(':');
        return separator < 1 ? null : StringEncryptor.getEncryptor(stored.substring(0, separator));
    }
}
