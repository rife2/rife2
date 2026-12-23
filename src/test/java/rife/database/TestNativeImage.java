/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.database;

import org.junit.jupiter.api.Test;
import rife.authentication.TokenManager;
import rife.json.Json;
import rife.json.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

public class TestNativeImage {
    // they're created by name, which a native image only allows for the classes
    // that it's told about
    @Test
    void testAllDatabaseDriversAreDeclared()
    throws Exception {
        String config;
        try (var stream = TokenManager.class.getResourceAsStream("/META-INF/native-image/rife/reflect-config.json")) {
            config = new String(stream.readAllBytes());
        }
        var declared = Json.parseArray(config).stream().map(c -> ((JsonObject) c).getString("name")).collect(Collectors.toSet());

        var classes = Path.of(TokenManager.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (var files = Files.walk(classes)) {
            var drivers = files.map(f -> classes.relativize(f).toString())
                .filter(f -> f.contains("databasedrivers") && f.endsWith(".class") && !f.contains("$") && !f.endsWith("package-info.class") && !f.endsWith("Common.class"))
                .map(f -> f.substring(0, f.length() - 6).replaceAll("[/\\\\]", "."))
                .toList();
            assertTrue(drivers.contains("rife.authentication.tokenmanagers.databasedrivers.generic"));
            assertEquals("", drivers.stream().filter(d -> !declared.contains(d)).collect(Collectors.joining(", ")));
        }
    }
}
