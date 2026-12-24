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
import java.util.TreeSet;
import java.util.regex.Pattern;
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

    // a native image only has the resources that it's told about
    @Test
    void testAllResourcesAreDeclared()
    throws Exception {
        JsonObject config;
        try (var stream = TokenManager.class.getResourceAsStream("/META-INF/native-image/rife/resource-config.json")) {
            config = Json.parseObject(new String(stream.readAllBytes()));
        }
        var patterns = config.getObject("resources").getArray("includes").stream()
            .map(i -> Pattern.compile(((JsonObject) i).getString("pattern"))).toList();

        var resources = new TreeSet<String>();
        for (var shipped : new String[]{"/RIFE_VERSION", "/dtd/config.dtd"}) {
            var root = Path.of(TokenManager.class.getResource(shipped).toURI());
            for (var i = 1; i < shipped.split("/").length; i++) {
                root = root.getParent();
            }
            var directory = root;
            try (var files = Files.walk(directory)) {
                files.filter(Files::isRegularFile).map(f -> directory.relativize(f).toString().replace('\\', '/'))
                    // the templates are classes in an image
                    .filter(f -> !f.startsWith("templates/") && !f.startsWith("META-INF/native-image/") && !f.endsWith(".class") && !f.endsWith(".DS_Store"))
                    .forEach(resources::add);
            }
        }
        assertTrue(resources.contains("rife/crud/style.css"), resources.toString());
        assertTrue(resources.contains("dtd/config.dtd"), resources.toString());
        assertEquals("", resources.stream().filter(r -> patterns.stream().noneMatch(p -> p.matcher(r).matches())).collect(Collectors.joining(", ")));
    }
}
