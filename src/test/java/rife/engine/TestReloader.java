/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class TestReloader {
    static final int PORT = 8189;
    static final Pattern INSTANCE = Pattern.compile("e\\.data!==\"([^\"]+)\"");

    public static class ReloadedSite extends Site {
        public void setup() {
            get("/", c -> c.print("<html><body>reloaded</body></html>"));
        }

        public static void main(String[] args) {
            if (args.length > 0 && "exit".equals(args[0])) {
                System.exit(3);
            }
            new Server().port(PORT).host("localhost").start(new ReloadedSite());
        }
    }

    public static class Launcher {
        public static void main(String[] args)
        throws Exception {
            new ProcessBuilder(Arrays.asList(args).subList(1, args.length))
                .redirectErrorStream(true)
                .redirectOutput(new File(args[0]))
                .start();
            Thread.sleep(Long.MAX_VALUE);
        }
    }

    @Test
    void testCommand() {
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        assertEquals(List.of(java, "-Xmx1g",
                "-D" + Reloader.INSTANCE_PROPERTY + "=instance",
                "-D" + Reloader.SUPERVISOR_PROPERTY + "=" + ProcessHandle.current().pid(),
                "-cp", "classes", "com.example.Main", "one", "two"),
            Reloader.command("com.example.Main", List.of("one", "two"), "instance", List.of("-Xmx1g"), "classes"));
    }

    // the options are passed on the command line, inheriting them as well
    // would apply them twice
    @Test
    void testInheritedOptionsAreClearedForTheApplication() {
        var environment = new HashMap<String, String>();
        environment.put("JDK_JAVA_OPTIONS", "-javaagent:agent.jar");
        environment.put("JAVA_TOOL_OPTIONS", "-Dtool=on");
        environment.put("_JAVA_OPTIONS", "-Xmx2g");
        environment.put("PATH", "/usr/bin");

        Reloader.clearInheritedOptions(environment);
        assertEquals(Map.of("PATH", "/usr/bin"), environment);
    }

    // only one JVM at a time can listen on the debugger's address
    @Test
    void testDebuggingOptionsArentPassedOn() {
        var arguments = List.of("-Xmx1g",
            "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=5005",
            "-Xrunjdwp:transport=dt_socket,address=5006",
            "-Dname=value");
        assertEquals(List.of("-Xmx1g", "-Dname=value"), Reloader.debuggingRemoved(arguments, false));
    }

    // a launcher's own options come back as the JVM's arguments, the JVM
    // then warns about them when they're passed explicitly
    @Test
    void testLauncherOptionsArentPassedOn() {
        var arguments = List.of("-Xmx1g", "-XX:+EnableJVMCI", "-XX:+UseZGC", "-Dname=value");
        assertEquals(List.of("-Xmx1g", "-XX:+UseZGC", "-Dname=value"),
            Reloader.launcherOptionsRemoved(arguments, "-XX:+EnableJVMCI"::equals));
    }

    @Test
    void testDebugPortAndOptions() {
        assertNull(Reloader.debugPort(null));
        assertEquals(Reloader.DEFAULT_DEBUG_PORT, Reloader.debugPort(""));
        assertEquals(7007, Reloader.debugPort(" 7007 "));
        assertEquals(65535, Reloader.debugPort("65535"));
        assertNull(Reloader.debugPort("nope"));
        assertNull(Reloader.debugPort("0"));
        assertNull(Reloader.debugPort("-1"));
        assertNull(Reloader.debugPort("65536"));
        assertEquals("-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:5005", Reloader.debugOption(5005, false));
        assertEquals("-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=127.0.0.1:6006", Reloader.debugOption(6006, true));
    }

    @Test
    void testPortInUse()
    throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
            assertTrue(Reloader.portInUse(port), "a listening socket occupies the port");
        }
        assertFalse(Reloader.portInUse(port), "a closed socket frees the port");
    }

    @Test
    @Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testDebuggerListensAgainAfterARestart()
    throws Exception {
        var port = freePort();
        var returning = new Thread(() -> {
            try {
                Thread.sleep(300);
                // the port is checked by binding it for a moment, which a
                // listener that starts right then has to wait out
                while (true) {
                    try (var ignored = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
                        Thread.sleep(5000);
                        return;
                    } catch (java.net.BindException e) {
                        Thread.sleep(10);
                    }
                }
            } catch (Exception ignored) {
            }
        });
        returning.setDaemon(true);
        returning.start();
        try {
            assertTrue(Reloader.debuggerListening(port, true, 0, Reloader.DEBUGGER_RETURN_TIMEOUT_MS),
                "a debugger that listens again shortly after the restart is joined");
        } finally {
            returning.interrupt();
            returning.join();
        }
    }

    @Test
    void testDebuggerIsOnlyAwaitedWhenItWasListening()
    throws Exception {
        var port = freePort();
        var start = System.currentTimeMillis();
        assertFalse(Reloader.debuggerListening(port, false, Reloader.DEBUGGER_SETTLE_MS, Reloader.DEBUGGER_RETURN_TIMEOUT_MS));
        assertTrue(System.currentTimeMillis() - start < Reloader.DEBUGGER_SETTLE_MS / 2,
            "nothing is awaited when no debugger was listening before");

        start = System.currentTimeMillis();
        assertFalse(Reloader.debuggerListening(port, true, 0, 300));
        assertTrue(System.currentTimeMillis() - start >= 300, "a debugger that was listening is awaited");
    }

    @Test
    void testDebuggerSettlesBeforeTheNextConnection()
    throws Exception {
        try (var debugger = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var start = System.currentTimeMillis();
            assertTrue(Reloader.debuggerListening(debugger.getLocalPort(), true, 300, Reloader.DEBUGGER_RETURN_TIMEOUT_MS));
            assertTrue(System.currentTimeMillis() - start >= 300,
                "a debugger that listens again right away is given time before the next application connects");
        }
    }

    static final String JDWP_HANDSHAKE = "JDWP-Handshake";

    // the debugger greets first, the application answers with the same bytes
    static String handshake(Socket socket)
    throws IOException {
        socket.getOutputStream().write(JDWP_HANDSHAKE.getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
        return new String(socket.getInputStream().readNBytes(JDWP_HANDSHAKE.length()), StandardCharsets.US_ASCII);
    }

    static int freePort()
    throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    static Process startReloader(Path classes, Path output, String... arguments)
    throws Exception {
        return startReloader(classes, output, List.of(), arguments);
    }

    static Process startReloader(Path classes, Path output, List<String> jvmOptions, String... arguments)
    throws Exception {
        var command = new ArrayList<>(TestJavaCommand.forMain(classes.toString(), Reloader.class.getName(), ReloadedSite.class.getName()));
        command.addAll(1, jvmOptions);
        command.addAll(List.of(arguments));
        return new ProcessBuilder(command)
            .redirectErrorStream(true)
            .redirectOutput(output.toFile())
            .start();
    }

    static void awaitOutput(Path output, String expected)
    throws Exception {
        var deadline = System.currentTimeMillis() + 60000;
        while (System.currentTimeMillis() < deadline) {
            if (Files.exists(output) && Files.readString(output).contains(expected)) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("the reloader never reported '" + expected + "', it said:\n" +
            (Files.exists(output) ? Files.readString(output) : ""));
    }

    static String awaitInstanceOtherThan(String previous)
    throws Exception {
        var client = HttpClient.newHttpClient();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/"))
            .timeout(Duration.ofSeconds(5))
            .build();
        var deadline = System.currentTimeMillis() + 60000;
        while (System.currentTimeMillis() < deadline) {
            try {
                var matcher = INSTANCE.matcher(client.send(request, HttpResponse.BodyHandlers.ofString()).body());
                if (matcher.find() && !matcher.group(1).equals(previous)) {
                    return matcher.group(1);
                }
            } catch (Exception e) {
                // the application is still starting
            }
            Thread.sleep(100);
        }
        throw new AssertionError("no application instance other than " + previous + " responded");
    }

    static Path copySiteClass(Path classes)
    throws Exception {
        var resource = ReloadedSite.class.getName().replace('.', '/') + ".class";
        var class_file = classes.resolve(resource);
        Files.createDirectories(class_file.getParent());
        try (var in = ReloadedSite.class.getClassLoader().getResourceAsStream(resource)) {
            Files.copy(in, class_file);
        }
        return class_file;
    }

    // a compilation that changed something, a class file that's only written
    // again with the same bytes isn't a change
    static Path compiled(Path classes)
    throws Exception {
        var class_file = classes.resolve("Compiled.class");
        Files.writeString(class_file, "compiled " + System.nanoTime());
        return class_file;
    }

    // the processes hold the log file open, Windows won't let the temporary
    // directory be removed until they're really gone
    static void stopReloader(Process reloader, ProcessHandle application, Path output)
    throws Exception {
        var descendants = reloader.toHandle().descendants().toList();
        descendants.forEach(ProcessHandle::destroyForcibly);
        reloader.destroyForcibly();
        if (application != null) {
            application.destroyForcibly();
        }

        reloader.waitFor(30, TimeUnit.SECONDS);
        for (var descendant : descendants) {
            descendant.onExit().get(30, TimeUnit.SECONDS);
        }
        if (application != null) {
            application.onExit().get(30, TimeUnit.SECONDS);
        }

        deleteLog(output);
    }

    // Windows can give a process a console host next to the ones it started
    static ProcessHandle awaitJavaChild(ProcessHandle parent)
    throws Exception {
        var deadline = System.currentTimeMillis() + 60000;
        while (System.currentTimeMillis() < deadline) {
            var child = parent.children().filter(TestReloader::isJava).findFirst();
            if (child.isPresent()) {
                return child.get();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("process " + parent.pid() + " started no java process, its children are " +
            parent.children().map(process -> process.info().command().orElse("unknown")).toList());
    }

    static boolean isJava(ProcessHandle process) {
        return process.info().command()
            .map(command -> Path.of(command).getFileName().toString().toLowerCase(Locale.ROOT).startsWith("java"))
            .orElse(false);
    }

    // Windows keeps the log file that the processes wrote to in use for a
    // while after they're gone, so it's not left to the temporary directory
    static void deleteLog(Path output)
    throws Exception {
        for (var attempt = 0; attempt < 50 && Files.exists(output); attempt++) {
            try {
                Files.delete(output);
            } catch (IOException e) {
                Thread.sleep(100);
            }
        }
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testRestartsOnClassChanges(@TempDir Path classes)
    throws Exception {
        copySiteClass(classes);
        var output = Files.createTempFile("rife2-reloader", ".log");

        var reloader = startReloader(classes, output);
        ProcessHandle application = null;
        try {
            var first = awaitInstanceOtherThan(null);

            var compiled = compiled(classes);
            awaitInstanceOtherThan(first);
            awaitOutput(output, "Restarting the application after class changes: " + compiled.getFileName());

            application = awaitJavaChild(reloader.toHandle());
            reloader.destroyForcibly();
            application.onExit().get(30, TimeUnit.SECONDS);
        } finally {
            stopReloader(reloader, application, output);
        }
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testApplicationListensForADebugger(@TempDir Path classes)
    throws Exception {
        copySiteClass(classes);
        var output = Files.createTempFile("rife2-reloader", ".log");
        var port = freePort();

        var reloader = startReloader(classes, output, List.of("-D" + Reloader.DEBUG_PROPERTY + "=" + port));
        try {
            awaitOutput(output, "The application listens for a debugger on port " + port);

            var deadline = System.currentTimeMillis() + 60000;
            while (true) {
                try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
                    socket.setSoTimeout(10000);
                    assertEquals(JDWP_HANDSHAKE, handshake(socket), "the application answers a debugger");
                    break;
                } catch (IOException e) {
                    if (System.currentTimeMillis() > deadline) {
                        throw e;
                    }
                    Thread.sleep(100);
                }
            }
        } finally {
            stopReloader(reloader, null, output);
        }
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testApplicationRefusedByWhatListensOnTheDebugPort(@TempDir Path classes)
    throws Exception {
        copySiteClass(classes);
        var output = Files.createTempFile("rife2-reloader", ".log");

        try (var listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var port = listener.getLocalPort();
            var refusing = new Thread(() -> {
                while (!listener.isClosed()) {
                    try (var ignored = listener.accept()) {
                        // a connection that's dropped without a handshake
                    } catch (IOException e) {
                        return;
                    }
                }
            });
            refusing.setDaemon(true);
            refusing.start();

            var reloader = startReloader(classes, output, List.of("-D" + Reloader.DEBUG_PROPERTY + "=" + port));
            try {
                awaitOutput(output, "The application exited with code 2, nothing on the debug port accepted it as a debugger.");
            } finally {
                stopReloader(reloader, null, output);
            }
        }
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testApplicationConnectsToAListeningDebugger(@TempDir Path classes)
    throws Exception {
        copySiteClass(classes);
        var output = Files.createTempFile("rife2-reloader", ".log");

        try (var debugger = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            debugger.setSoTimeout(60000);
            var port = debugger.getLocalPort();

            var reloader = startReloader(classes, output, List.of("-D" + Reloader.DEBUG_PROPERTY + "=" + port));
            try {
                awaitOutput(output, "The application connects to the debugger that listens on port " + port);

                try (var connection = debugger.accept()) {
                    connection.setSoTimeout(10000);
                    assertEquals(JDWP_HANDSHAKE, handshake(connection), "the application greets the listening debugger");
                }
            } finally {
                stopReloader(reloader, null, output);
            }
        }
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testReportsAnExitAndKeepsWatching(@TempDir Path classes)
    throws Exception {
        copySiteClass(classes);
        var output = Files.createTempFile("rife2-reloader", ".log");

        var reloader = startReloader(classes, output, "exit");
        try {
            awaitOutput(output, "The application exited with code 3, it will be started again after the next class change.");

            var compiled = compiled(classes);
            awaitOutput(output, "Restarting the application after class changes: " + compiled.getFileName());
        } finally {
            stopReloader(reloader, null, output);
        }
    }

    @Test
    void testTriggered() {
        var stamp = new ReloadScanner.FileStamp(FileTime.fromMillis(1000), 0);
        assertFalse(Reloader.triggered(null, null));
        assertTrue(Reloader.triggered(null, stamp));
        assertFalse(Reloader.triggered(stamp, stamp));
        assertFalse(Reloader.triggered(stamp, null));
        assertTrue(Reloader.triggered(stamp, new ReloadScanner.FileStamp(FileTime.fromMillis(2000), 0)));
    }

    @Test
    void testTriggerFile() {
        assertNull(Reloader.triggerFile(null));
        assertNull(Reloader.triggerFile(" "));
        assertEquals(Path.of("build", "reload-trigger").toAbsolutePath().normalize(), Reloader.triggerFile("build/./reload-trigger"));
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testRestartsOnlyWhenTheTriggerChanges(@TempDir Path classes)
    throws Exception {
        copySiteClass(classes);
        var trigger = classes.resolve("reload-trigger");
        var output = Files.createTempFile("rife2-reloader", ".log");

        var reloader = startReloader(classes, output, List.of("-D" + Reloader.TRIGGER_PROPERTY + "=" + trigger));
        try {
            var first = awaitInstanceOtherThan(null);
            awaitOutput(output, "Restarting the application each time this file changes: " + trigger);

            var compiled = compiled(classes);
            Thread.sleep(1500);
            assertEquals(first, awaitInstanceOtherThan(null));

            Files.writeString(trigger, "");
            var second = awaitInstanceOtherThan(first);
            awaitOutput(output, "Restarting the application after class changes: " + compiled.getFileName());

            Files.setLastModifiedTime(trigger, FileTime.fromMillis(System.currentTimeMillis() + 10000));
            awaitInstanceOtherThan(second);
            awaitOutput(output, "Restarting the application after its trigger file changed.");
        } finally {
            stopReloader(reloader, null, output);
        }
    }

    @Test
    @Timeout(value = 180, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void testStopsWhenItsParentIsKilled(@TempDir Path classes)
    throws Exception {
        copySiteClass(classes);
        var output = Files.createTempFile("rife2-reloader", ".log");

        var command = new ArrayList<>(TestJavaCommand.forMain(null, Launcher.class.getName(), output.toString()));
        command.addAll(TestJavaCommand.forMain(classes.toString(), Reloader.class.getName(), ReloadedSite.class.getName()));
        var launcher = new ProcessBuilder(command).start();
        ProcessHandle reloader = null;
        ProcessHandle application = null;
        try {
            awaitInstanceOtherThan(null);
            reloader = awaitJavaChild(launcher.toHandle());
            application = awaitJavaChild(reloader);

            launcher.destroyForcibly();
            reloader.onExit().get(30, TimeUnit.SECONDS);
            application.onExit().get(30, TimeUnit.SECONDS);
            awaitOutput(output, "The process that started the reloader ended, stopping the application.");
        } finally {
            var processes = new ArrayList<>(launcher.toHandle().descendants().toList());
            if (reloader != null) {
                processes.add(reloader);
            }
            if (application != null) {
                processes.add(application);
            }
            launcher.destroyForcibly();
            for (var process : processes) {
                process.destroyForcibly();
                process.onExit().get(30, TimeUnit.SECONDS);
            }
            deleteLog(output);
        }
    }
}
