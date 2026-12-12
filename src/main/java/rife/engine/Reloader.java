/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Runs a web application in a separate JVM and restarts it whenever its
 * compiled classes change, so that code changes are picked up during
 * development without restarting the application by hand.
 * <p>
 * Launch it with the JVM options and the classpath of your application,
 * followed by the application's main class and its arguments:
 * <pre>java -cp [classpath] rife.engine.Reloader com.example.AppSite [arguments]</pre>
 * <p>
 * The application runs from the classpath, in the unnamed module. A module
 * path is passed along to it, but its modules aren't resolved, so modular
 * applications aren't supported.
 * <p>
 * The directories of the classpath and the module path are checked for class
 * files that are modified, added or removed. Once they stop changing, the
 * application is stopped and started again. RIFE2's servers tear their site
 * down when the JVM stops, which is what calls {@code destroy()} on it. On
 * Windows the application is ended forcibly, so its {@code destroy()} methods
 * don't run there. The reloader also stops the application and ends shortly
 * after the process that started it ends, for instance a build tool that was
 * killed.
 * <p>
 * The application receives the same JVM options as the reloader, apart from
 * the ones in the {@code JDK_JAVA_OPTIONS}, {@code JAVA_TOOL_OPTIONS} and
 * {@code _JAVA_OPTIONS} environment variables, which it picks up by itself,
 * apart from the options that the JVM's launcher added on its own, and apart
 * from the debugging options, which can only be used by one JVM at a time.
 * <p>
 * Changes to other files don't restart the application, since templates and
 * resource bundles are reloaded while it runs, as long as their automatic
 * reloading is active and their sources are on the classpath. The browser is
 * told to fetch the page again instead, also for the files of a static
 * resource base.
 * <p>
 * The pages that the application renders itself get a small script that
 * reloads the browser as soon as the application has restarted. The script is
 * added before the closing {@code </body>} tag, or at the very end of a page
 * without one, unless a template already placed it with the
 * {@code context:reloadScript} value. Files that the
 * servlet container serves directly, for instance from a static resource
 * base, don't go through the engine and don't get the script.
 * <p>
 * Set the {@code rife.reload.trigger} system property to a file to restart the
 * application only when that file changes, instead of on
 * every class change. A build tool touches it after each compilation that
 * succeeded, so that the classes of a failed or unfinished one are never
 * picked up. The file doesn't have to exist when the reloader starts.
 * <p>
 * Set the {@code rife.reload.debug} system property to debug the application.
 * When a debugger already listens on that port, for instance an IDE in its
 * listening mode, the application connects to it after every restart and
 * starts suspended, so that even the earliest breakpoints are reached.
 * Otherwise the application listens on the port for a debugger to attach to
 * it. The port is 5005 when the property has no value.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class Reloader {
    /**
     * The system property that identifies the running instance of an
     * application under the reloader, it's absent everywhere else.
     *
     * @since 1.11.0
     */
    public static final String INSTANCE_PROPERTY = "rife.reload.instance";

    /**
     * The system property that makes the application debuggable through
     * the port it holds, or through port 5005 when it has no value.
     *
     * @since 1.11.0
     */
    public static final String DEBUG_PROPERTY = "rife.reload.debug";

    /**
     * The system property that names the file whose changes restart the
     * application, instead of its class files changing.
     *
     * @since 1.11.0
     */
    public static final String TRIGGER_PROPERTY = "rife.reload.trigger";

    static final String SUPERVISOR_PROPERTY = "rife.reload.supervisor";
    static final List<String> INHERITED_OPTIONS = List.of("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS");
    static final List<String> DEBUG_OPTIONS = List.of("-agentlib:jdwp", "-Xrunjdwp");

    static final int DEFAULT_DEBUG_PORT = 5005;

    private static final long STOP_TIMEOUT_MS = 10000;
    // a debugger keeps the application paused, waiting long for it is pointless
    private static final long STOP_TIMEOUT_DEBUGGING_MS = 2000;
    // a debugger stops listening while it's connected and listens again some
    // time after the application it was connected to has stopped
    static final long DEBUGGER_RETURN_TIMEOUT_MS = 5000;
    // IntelliJ listens again right away, but breaks its debug session when the
    // next application connects before it's done with the previous one
    static final long DEBUGGER_SETTLE_MS = 1000;

    private final String mainClass_;
    private final List<String> arguments_;
    private final List<Path> directories_;
    private final List<String> jvmArguments_;
    private final ReloadScanner scanner_;
    private final Path trigger_;
    private ReloadScanner.FileStamp triggerStamp_;
    private Process process_ = null;
    private boolean stopped_ = false;
    private String debugMessage_ = null;
    private boolean debuggerListening_ = false;
    private boolean debugging_ = false;

    Reloader(String mainClass, List<String> arguments, List<Path> directories) {
        mainClass_ = mainClass;
        arguments_ = arguments;
        directories_ = directories;
        jvmArguments_ = launcherOptionsRemoved(debuggingRemoved(ManagementFactory.getRuntimeMXBean().getInputArguments(), System.getProperty(DEBUG_PROPERTY) == null), addedByLauncher());
        trigger_ = triggerFile(System.getProperty(TRIGGER_PROPERTY));
        triggerStamp_ = trigger_ != null ? ReloadScanner.stamp(trigger_) : null;
        scanner_ = new ReloadScanner(directories, ReloadScanner.CLASS_FILES);
    }

    /**
     * Starts the application and restarts it each time its classes change.
     *
     * @param args the main class of the application, followed by its
     *             arguments
     * @since 1.11.0
     */
    public static void main(String[] args)
    throws Exception {
        if (args.length == 0) {
            System.err.println("Usage: java [-D" + DEBUG_PROPERTY + "[=port]] [-D" + TRIGGER_PROPERTY + "=file] -cp [classpath] " + Reloader.class.getName() + " [main class] [arguments]");
            System.exit(1);
        }

        var directories = ReloadScanner.directories(System.getProperty("java.class.path"), System.getProperty("jdk.module.path"));
        new Reloader(args[0], Arrays.asList(args).subList(1, args.length), directories).run();
    }

    void run()
    throws InterruptedException {
        Runtime.getRuntime().addShutdownHook(new Thread(this::stop));

        // a build tool or an IDE that's killed outright can't stop the reloader,
        // which would otherwise keep the application running and restarting
        ProcessHandle.current().parent().ifPresent(parent -> parent.onExit().thenRun(this::endWithParent));

        var trigger_property = System.getProperty(TRIGGER_PROPERTY);
        var watched = directories_.stream().filter(Files::isDirectory).toList();
        if (trigger_ != null) {
            System.out.println("Restarting the application each time this file changes: " + trigger_);
        } else {
            if (trigger_property != null && !trigger_property.isBlank()) {
                System.out.println("The trigger file '" + trigger_property + "' isn't a valid path, the application restarts on class changes instead.");
            }
            if (watched.isEmpty()) {
                System.out.println("The classpath has no directories with classes to watch, so the application " +
                    "won't be restarted. Run it from compiled classes rather than from an archive to reload it.");
            } else {
                System.out.println("Watching the classpath directories for class changes: " +
                    watched.stream().map(Path::toString).collect(Collectors.joining(", ")));
            }
        }

        launch();

        var exit_reported = false;
        while (true) {
            var restart = restartMessage();
            if (restart != null) {
                exit_reported = false;
                System.out.println(restart);
                terminate();
                launch();
            } else if (!exit_reported) {
                var exit_code = exitCode();
                if (exit_code != null) {
                    if (exit_code == 2 && debuggerListening_) {
                        System.out.println("The application exited with code 2, nothing on the debug port accepted it as a debugger. " +
                            "Pick another port or stop what listens there, it will be started again after " + nextChange() + ".");
                    } else if (exit_code == 2 && debugging_) {
                        System.out.println("The application exited with code 2, something else took the debug port before it could listen there. " +
                            "It will be started again after " + nextChange() + ".");
                    } else {
                        System.out.println("The application exited with code " + exit_code + ", it will be started again after " + nextChange() + ".");
                    }
                    exit_reported = true;
                }
            }

            Thread.sleep(ReloadScanner.POLL_INTERVAL_MS);
        }
    }

    private String restartMessage() {
        Set<Path> changes;
        if (null == trigger_) {
            changes = scanner_.settled();
            if (changes.isEmpty()) {
                return null;
            }
        } else {
            var stamp = ReloadScanner.stamp(trigger_);
            if (!triggered(triggerStamp_, stamp)) {
                return null;
            }
            triggerStamp_ = stamp;

            // the class files are only scanned now, to say what the compilation changed
            changes = scanner_.drain();
            if (changes.isEmpty()) {
                return "Restarting the application after its trigger file changed.";
            }
        }
        return "Restarting the application after class changes: " + ReloadScanner.describe(changes);
    }

    // a trigger that's gone, for instance after a clean, waits for the next compilation
    static boolean triggered(ReloadScanner.FileStamp previous, ReloadScanner.FileStamp current) {
        return current != null && !current.equals(previous);
    }

    static Path triggerFile(String property) {
        if (null == property || property.isBlank()) {
            return null;
        }
        try {
            return Path.of(property.trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private String nextChange() {
        return trigger_ != null ? "its trigger file changes" : "the next class change";
    }

    // a failure to launch shouldn't end the session, the next change tries again
    private void launch() {
        try {
            // outside the lock, waiting for a debugger mustn't hold up stopping
            start(launchArguments());
        } catch (IOException e) {
            System.out.println("Couldn't start the application: " + e.getMessage());
        }
    }

    private synchronized void start(List<String> launchArguments)
    throws IOException {
        if (stopped_) {
            return;
        }

        process_ = null;
        var command = command(mainClass_, arguments_, UUID.randomUUID().toString(), launchArguments, System.getProperty("java.class.path"));
        var builder = new ProcessBuilder(command).inheritIO();
        clearInheritedOptions(builder.environment());
        process_ = builder.start();
    }

    private void endWithParent() {
        synchronized (this) {
            if (stopped_) {
                return;
            }
        }
        System.out.println("The process that started the reloader ended, stopping the application.");
        System.exit(0);
    }

    private synchronized void stop() {
        stopped_ = true;
        terminate();
    }

    private synchronized Integer exitCode() {
        if (stopped_ ||
            null == process_ ||
            process_.isAlive()) {
            return null;
        }
        return process_.exitValue();
    }

    private synchronized void terminate() {
        if (null == process_) {
            return;
        }

        process_.destroy();
        try {
            var debugging = System.getProperty(DEBUG_PROPERTY) != null;
            var timeout = debugging ? STOP_TIMEOUT_DEBUGGING_MS : STOP_TIMEOUT_MS;
            if (!process_.waitFor(timeout, TimeUnit.MILLISECONDS)) {
                System.out.println("The application didn't stop within " + timeout / 1000 +
                    " seconds and is being killed, its site was not destroyed." +
                    (debugging ? " This happens when it's paused in the debugger." : ""));
                process_.destroyForcibly().waitFor();
            }
        } catch (InterruptedException e) {
            process_.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    static List<String> command(String mainClass, List<String> arguments, String instance, List<String> jvmArguments, String classpath) {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(jvmArguments);
        command.add("-D" + INSTANCE_PROPERTY + "=" + instance);
        command.add("-D" + SUPERVISOR_PROPERTY + "=" + ProcessHandle.current().pid());
        command.add("-cp");
        command.add(classpath);
        command.add(mainClass);
        command.addAll(arguments);
        return command;
    }

    // an IDE that listens for the application is joined right away, otherwise
    // the application runs and a debugger can attach to it
    private List<String> launchArguments() {
        var port = debugPort(System.getProperty(DEBUG_PROPERTY));
        debugging_ = port != null;
        if (null == port) {
            return jvmArguments_;
        }

        var listening = debuggerListening(port, debuggerListening_, DEBUGGER_SETTLE_MS, DEBUGGER_RETURN_TIMEOUT_MS);
        debuggerListening_ = listening;
        var arguments = new ArrayList<String>();
        arguments.add(debugOption(port, listening));
        arguments.addAll(jvmArguments_);

        var message = listening ?
            "The application connects to the debugger that listens on port " + port + ". " +
                "If it doesn't start, that port isn't held by a debugger." :
            "The application listens for a debugger on port " + port + ". Attach one after every restart, " +
                "or start the debugger in listening mode before the reloader so that the application reconnects by itself " +
                "(IntelliJ: Listen to remote JVM with auto restart, Eclipse: Socket Listen with connection limit 0).";
        if (!message.equals(debugMessage_)) {
            debugMessage_ = message;
            System.out.println(message);
        }
        return arguments;
    }

    static Integer debugPort(String property) {
        if (null == property) {
            return null;
        }
        if (property.isBlank()) {
            return DEFAULT_DEBUG_PORT;
        }
        try {
            var port = Integer.parseInt(property.trim());
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
            return port;
        } catch (NumberFormatException e) {
            System.out.println("The debug port '" + property + "' isn't a port number, the application can't be debugged.");
            return null;
        }
    }

    static String debugOption(int port, boolean debuggerListening) {
        if (debuggerListening) {
            return "-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=127.0.0.1:" + port;
        }
        return "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:" + port;
    }

    static boolean debuggerListening(int port, boolean wasListening, long settleMs, long timeoutMs) {
        if (wasListening) {
            try {
                Thread.sleep(settleMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        var deadline = System.currentTimeMillis() + (wasListening ? timeoutMs : 0);
        while (true) {
            if (portInUse(port)) {
                return true;
            }
            if (System.currentTimeMillis() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    // binding tells whether a debugger already listens there, without making a
    // connection that its listener would take for the application
    static boolean portInUse(int port) {
        try (var socket = new ServerSocket()) {
            // a debugger that was attached to the previous application leaves a
            // connection in time-wait, which must not pass for a listener
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    // only one JVM at a time can listen on the debugger's address, handing the
    // options to the application would keep it from starting at all
    static List<String> debuggingRemoved(List<String> jvmArguments, boolean suggestProperty) {
        var result = new ArrayList<String>();
        var removed = false;
        for (var argument : jvmArguments) {
            if (DEBUG_OPTIONS.stream().anyMatch(argument::startsWith)) {
                removed = true;
            } else {
                result.add(argument);
            }
        }
        if (removed && suggestProperty) {
            System.out.println("The debugger is attached to the reloader, set -D" + DEBUG_PROPERTY + "[=port] to debug the application instead.");
        }
        return result;
    }

    // some launchers add -XX options of their own, which the JVM warns about
    // once they're passed to it explicitly
    static List<String> launcherOptionsRemoved(List<String> jvmArguments, Predicate<String> addedByLauncher) {
        var result = new ArrayList<String>();
        for (var argument : jvmArguments) {
            if (!argument.startsWith("-XX:") ||
                !addedByLauncher.test(argument)) {
                result.add(argument);
            }
        }
        return result;
    }

    private static Predicate<String> addedByLauncher() {
        try {
            var diagnostics = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            if (null == diagnostics) {
                return argument -> false;
            }
            return argument -> {
                var name = argument.substring(4).replaceFirst("^[+-]", "").replaceFirst("=.*", "");
                try {
                    return diagnostics.getVMOption(name).getOrigin() == VMOption.Origin.OTHER;
                } catch (IllegalArgumentException e) {
                    return false;
                }
            };
        } catch (Throwable e) {
            // not a HotSpot JVM
            return argument -> false;
        }
    }

    // the JVM reports these options as its own arguments, so they're passed on
    // explicitly; inheriting them as well would for instance load an agent twice
    static void clearInheritedOptions(Map<String, String> environment) {
        INHERITED_OPTIONS.forEach(environment::remove);
    }
}
