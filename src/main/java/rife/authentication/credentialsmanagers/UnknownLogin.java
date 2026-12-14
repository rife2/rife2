/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.credentialsmanagers;

import rife.tools.StringEncryptor;

import java.security.NoSuchAlgorithmException;

// an unknown login takes as long to refuse as a wrong password, so the
// time of the answer doesn't tell which logins exist; hashing against a
// stored value uses the same algorithm and iterations as a real check
final class UnknownLogin {
    private UnknownLogin() {
    }

    static void hashInVain(String password, StringEncryptor encryptor, String storedAdaptive) {
        if (null == password) {
            return;
        }
        var adaptive_encryptor = encryptor != null && encryptor.requiresAdaptiveVerification();
        try {
            if (storedAdaptive != null && (!adaptive_encryptor || storedAdaptive.startsWith(encryptor.prefix()))) {
                StringEncryptor.adaptiveEncrypt(password, storedAdaptive);
            } else if (adaptive_encryptor) {
                encryptor.encrypt(password);
            }
        } catch (NoSuchAlgorithmException e) {
            // the login is refused either way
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
        var encryptor = StringEncryptor.getEncryptor(stored.substring(0, separator));
        return encryptor != null && encryptor.requiresAdaptiveVerification();
    }
}
