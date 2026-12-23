/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife;

import java.io.File;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

// Runs the official conformance suite of MCP against ConformanceSite, for each
// revision that rife.mcp supports. The files next to it list what fails since
// RIFE2 leaves it out, anything else that fails makes the command fail.
class McpConformance {
    private static final String SUITE = "@modelcontextprotocol/conformance@0.2.0";
    private static final List<String> REVISIONS = List.of("2026-07-28", "2025-11-25", "2025-06-18");
    private static final int PORT = 18951;

    static boolean run(String javaTool, String classpath, File expectedFailures)
    throws Exception {
        var site = new ProcessBuilder(javaTool, "-Dorg.slf4j.simpleLogger.defaultLogLevel=warn", "-cp", classpath, "rife.mcp.ConformanceSite", String.valueOf(PORT))
            .inheritIO().start();
        try {
            waitFor(site);
            var failed = new ArrayList<String>();
            for (var revision : REVISIONS) {
                System.out.println("MCP revision " + revision);
                var suite = new ProcessBuilder("npx", "--yes", SUITE, "server",
                    "--url", "http://localhost:" + PORT + "/mcp", "--suite", "all", "--spec-version", revision,
                    "--expected-failures", new File(expectedFailures, "conformance-" + revision + ".yml").getAbsolutePath())
                    .inheritIO().start();
                if (suite.waitFor() != 0) {
                    failed.add(revision);
                }
            }
            if (!failed.isEmpty()) {
                System.err.println("Not as expected: " + String.join(", ", failed));
            }
            return failed.isEmpty();
        } finally {
            site.destroy();
            site.waitFor();
        }
    }

    private static void waitFor(Process site)
    throws Exception {
        for (var i = 0; i < 100 && site.isAlive(); ++i) {
            try (var socket = new Socket("localhost", PORT)) {
                return;
            } catch (java.io.IOException e) {
                Thread.sleep(100);
            }
        }
        throw new IllegalStateException("The conformance site didn't start");
    }
}
