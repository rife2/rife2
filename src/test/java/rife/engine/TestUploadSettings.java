/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import rife.config.RifeConfig;
import rife.engine.exceptions.MultipartInvalidUploadDirectoryException;
import rife.engine.exceptions.RouterAlreadyDeployedException;
import rife.test.MockConversation;
import rife.test.MockFileUpload;
import rife.test.MockRequest;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class TestUploadSettings {
    private static final String CONTENT_TYPE = "multipart/form-data; boundary=border";

    @TempDir
    Path directory_;
    private RifeConfig.Saved saved_;

    @BeforeEach
    void setup() {
        saved_ = RifeConfig.instance().save();
        RifeConfig.engine().setFileUploadPath(directory_.resolve("configured").toString()).setLogEngineExceptions(false);
    }

    @AfterEach
    void tearDown() {
        saved_.close();
    }

    private static byte[] body(int size) {
        return ("--border\r\nContent-Disposition: form-data; name=\"doc\"; filename=\"doc.txt\"\r\n\r\n" + "x".repeat(size) + "\r\n--border--\r\n").getBytes(StandardCharsets.UTF_8);
    }

    private static MockRequest mock(int size) {
        return new MockRequest().method(RequestMethod.POST).file("doc", new MockFileUpload("doc.txt", new ByteArrayInputStream(new byte[size]), "text/plain"));
    }

    // answers with the directory that the file is in, or with nothing when it was dropped
    private static class Uploading extends Router {
        public void setup() {
            post("/upload", c -> {
                var file = c.file("doc").getFile();
                c.print(null == file ? "dropped" : file.toPath().getParent().getParent().getFileName().toString());
            });
        }
    }

    private Site site(String name, long limit) {
        return new Site() {
            public void setup() {
                uploads(u -> u.directory(directory_.resolve(name)).sizeLimit(limit));
                group(new Uploading());
                group("/larger", new Uploading() {
                    public void setup() {
                        uploads(u -> u.sizeLimit(limit * 100).sizeException(true));
                        super.setup();
                        group("/inner", new Uploading());
                    }
                });
            }
        };
    }

    private interface Sender {
        String send(String path, int size)
        throws Exception;
    }

    private static void verify(String name, Sender sender)
    throws Exception {
        assertEquals("200:" + name, sender.send("/upload", 10));
        assertEquals("200:dropped", sender.send("/upload", 11));
        assertEquals("200:" + name, sender.send("/larger/upload", 1000));
        assertEquals("200:" + name, sender.send("/larger/inner/upload", 1000));
        assertEquals("413", sender.send("/larger/inner/upload", 1001).substring(0, 3));
    }

    @Test
    void testTwoSitesInOneProcess()
    throws Exception {
        // the configuration would refuse everything that the sites allow
        RifeConfig.engine().setFileUploadSizeLimit(5).setFileUploadTotalSizeLimit(5);
        try (var one = new SiteRunner().start(site("one", 10)); var two = new SiteRunner().start(site("two", 20))) {
            verify("one", (path, size) -> send(one, path, size));
            assertEquals("200:two", send(two, "/upload", 20));
            assertEquals("200:dropped", send(two, "/upload", 21));
        }

        var conversation = new MockConversation(site("mocked", 10));
        verify("mocked", (path, size) -> {
            var response = conversation.doRequest(path, mock(size));
            return response.getStatus() + ":" + response.getText();
        });

        try (var server = new TestServerRunner(site("served", 10))) {
            var client = HttpClient.newHttpClient();
            verify("served", (path, size) -> {
                var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:8181" + path)).header("Content-Type", CONTENT_TYPE)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body(size))).build(), HttpResponse.BodyHandlers.ofString());
                return response.statusCode() + ":" + response.body();
            });
        }
    }

    private static String send(SiteRunner runner, String path, int size) {
        var response = runner.handle(path, new SiteRequest(RequestMethod.POST).header("Content-Type", CONTENT_TYPE).bodyAsBytes(body(size)));
        return response.getStatus() + ":" + response.getText();
    }

    @Test
    void testAMockRequestFollowsTheRouteItIsSentTo() {
        var conversation = new MockConversation(site("mocked", 10));
        RifeConfig.engine().setFileUploadSizeLimit(5);
        var request = mock(50);
        assertTrue(request.getFile("doc").wasSizeExceeded());
        assertEquals("mocked", conversation.doRequest("/larger/upload", request).getText());
        assertEquals("dropped", conversation.doRequest("/upload", request).getText());
        assertEquals("mocked", conversation.doRequest("/larger/upload", request).getText());
        assertEquals(List.of(), TestUploadLifecycle.uploads(directory_.toFile()));
    }

    @Test
    void testEachSettingIsInheritedByItself() {
        var inner = new Router() {
            public void setup() {
                uploads(u -> u.sizeCheck(false));
            }
        };
        var middle = new Router() {
            public void setup() {
                uploads(u -> u.sizeLimit(7).partLimit(3));
                group(inner);
            }
        };
        var site = new Site() {
            public void setup() {
                uploads(u -> u.directory(directory_).totalSizeLimit(50).sizeException(true).textSizeLimit(9).partLimit(8));
                group(middle);
            }
        };
        site.setup();

        var settings = inner.uploadSettings();
        assertEquals(directory_, settings.getDirectory());
        assertEquals(7, settings.getSizeLimit());
        assertEquals(70, settings.getTotalSizeLimit());
        assertFalse(settings.getSizeCheck());
        assertTrue(settings.getSizeException());
        assertEquals(3, settings.getPartLimit());
        assertEquals(9, settings.getTextSizeLimit());
        assertTrue(middle.uploadSettings().getSizeCheck());

        // what isn't set follows the configuration, also when it changes later
        assertEquals(50, site.uploadSettings().getTotalSizeLimit());
        RifeConfig.engine().setFileUploadSizeLimit(123);
        assertEquals(123, site.uploadSettings().getSizeLimit());
        site.uploads(u -> u.totalSizeLimit(-1));
        assertEquals(1230, site.uploadSettings().getTotalSizeLimit());
        middle.uploads(u -> u.sizeLimit(Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, settings.getTotalSizeLimit());
        middle.uploads(u -> u.totalSizeLimit(0));
        assertEquals(0, settings.getTotalSizeLimit());
        assertEquals(1230, new UploadSettings().getTotalSizeLimit());

        site.deploy();
        assertThrows(RouterAlreadyDeployedException.class, () -> inner.uploads(u -> u.sizeLimit(1)));
        assertThrows(RouterAlreadyDeployedException.class, () -> inner.uploadSettings().sizeLimit(1));
    }

    @Test
    void testAnExceptionRouteReachesTheGroupsInsideGroups() {
        var conversation = new MockConversation(new Site() {
            public void setup() {
                exception(c -> c.print("handled"));
                group("/outer", new Router() {
                    public void setup() {
                        group("/inner", new Router() {
                            public void setup() {
                                get("/failing", c -> {
                                    throw new IllegalStateException("failed");
                                });
                            }
                        });
                    }
                });
            }
        });
        assertEquals("handled", conversation.doRequest("/outer/inner/failing").getText());
    }

    // uploads a file in its own process, and doesn't finish that request
    public static class NeverFinishing {
        public static void main(String[] arguments)
        throws Exception {
            var uploads = Path.of(arguments[0]);
            new SiteRunner().start(new Site() {
                public void setup() {
                    uploads(u -> u.directory(uploads));
                    post("/upload", c -> {
                        // another web application of the same servlet container
                        var urls = new ArrayList<URL>();
                        for (var entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
                            urls.add(new File(entry).toURI().toURL());
                        }
                        var other = new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader()).loadClass(UploadDirectories.class.getName());
                        assertNotSame(UploadDirectories.class, other);
                        var clean = other.getDeclaredMethod("clean", Path.class);
                        clean.setAccessible(true);
                        clean.invoke(null, uploads);

                        // something that replaces the system properties
                        var cleared = Path.of(arguments[1]);
                        new UploadSettings().directory(cleared).createFile();
                        System.clearProperty("rife.engine.uploads.process");
                        UploadDirectories.clean(cleared);

                        System.out.println("uploaded");
                        Thread.sleep(60_000);
                    });
                }
            }).handle("/upload", new SiteRequest(RequestMethod.POST).header("Content-Type", CONTENT_TYPE).bodyAsBytes(body(3)));
        }
    }

    private static Process start(Path uploads)
    throws Exception {
        return new ProcessBuilder(TestJavaCommand.forMain(null, NeverFinishing.class.getName(), uploads.toString(), uploads.resolveSibling("cleared").toString()))
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }

    @Test
    void testUploadsOfKilledProcessesAreRemoved()
    throws Exception {
        var uploads = Files.createDirectory(directory_.resolve("uploads"));
        var running = start(uploads);
        var killed = start(uploads);
        try {
            for (var process : List.of(running, killed)) {
                assertEquals("uploaded", process.inputReader().readLine());
            }
            assertEquals(2, TestUploadLifecycle.uploads(uploads.toFile()).size());
            killed.destroyForcibly().waitFor();

            var cleared = directory_.resolve("cleared");
            assertEquals(2, TestUploadLifecycle.uploads(cleared.toFile()).size());
            UploadDirectories.clean(cleared);
            assertEquals(1, TestUploadLifecycle.uploads(cleared.toFile()).size());

            // nothing else is RIFE2's to remove
            var name = "0".repeat(32) + "-" + "0".repeat(32);
            var unlocked = Files.createDirectory(uploads.resolve(name));
            var linked = Files.createDirectory(directory_.resolve("linked"));
            var others = new ArrayList<>(List.of(unlocked.resolve("upl1.tmp"), uploads.resolve("upl2.tmp"), linked.resolve("upl3.tmp"), linked.resolve("lock")));
            var mixed = Files.createDirectory(uploads.resolve(name.replace('0', '1')));
            Files.createFile(mixed.resolve("lock"));
            Files.createFile(mixed.resolve("upl4.tmp"));
            others.add(mixed.resolve("notes.txt"));
            for (var file : others) {
                Files.createFile(file);
            }
            var link = uploads.resolve(name.replace('0', '2'));
            try {
                Files.createSymbolicLink(link, linked);
            } catch (java.io.IOException | UnsupportedOperationException e) {
                // Windows only allows this for some users
                link = null;
            }

            RifeConfig.engine().setFileUploadPath(uploads.toString());
            try (var runner = new SiteRunner().start(new Site())) {
                for (var file : others) {
                    assertTrue(Files.exists(file), file.toString());
                }
                assertFalse(Files.exists(mixed.resolve("upl4.tmp")));
                assertTrue(null == link || Files.exists(link, LinkOption.NOFOLLOW_LINKS));
                assertEquals(3, TestUploadLifecycle.uploads(uploads.toFile()).stream().filter(file -> file.length() == 3 || file.getName().equals("upl1.tmp") || file.getName().equals("upl2.tmp")).count());
                // the running process, and the three that were made above
                assertEquals(null == link ? 3 : 4, Arrays.stream(uploads.toFile().listFiles(File::isDirectory)).count());
            }
        } finally {
            running.destroyForcibly().waitFor();
            killed.destroyForcibly().waitFor();
        }
    }

    @Test
    void testADirectoryThatDisappearsIsCreatedAgain()
    throws Exception {
        var settings = new UploadSettings().directory(directory_.resolve("uploads"));
        var first = settings.createFile().toPath();
        assertEquals(first.getParent(), settings.createFile().toPath().getParent());
        rife.tools.FileUtils.deleteDirectory(first.getParent().toFile());
        var second = settings.createFile().toPath();
        assertNotEquals(first.getParent(), second.getParent());
        assertTrue(Files.exists(second.resolveSibling("lock")));

        // what's gone doesn't keep a file open, also when another path is used next
        var gone = UploadDirectories.OWNED.get(directory_.resolve("uploads").toAbsolutePath().normalize());
        rife.tools.FileUtils.deleteDirectory(second.getParent().toFile());
        new UploadSettings().directory(directory_.resolve("other")).createFile();
        assertTrue(UploadDirectories.OWNED.containsKey(directory_.resolve("other").toAbsolutePath().normalize()));
        assertFalse(UploadDirectories.OWNED.containsKey(directory_.resolve("uploads").toAbsolutePath().normalize()));
        assertFalse(gone.channel().isOpen());
    }

    @Test
    void testAnUploadDirectoryThatOthersCanReadStaysThatWay()
    throws Exception {
        assumeTrue(directory_.getFileSystem().supportedFileAttributeViews().contains("posix"));
        for (var each : new String[][]{{"rwxr-xr-x", "rwxr-xr-x"}, {"rwxrwxrwx", "rwxr-xr-x"}, {"rwx------", "rwx------"}}) {
            var uploads = Files.createDirectory(directory_.resolve("shared" + each[0]));
            Files.setPosixFilePermissions(uploads, PosixFilePermissions.fromString(each[0]));
            var file = new UploadSettings().directory(uploads).createFile().toPath();
            assertEquals(each[1], PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())), each[0]);
        }

        // a group that can read it, and with the setgid bit the files get it too
        for (var mode : new int[]{0750, 02750}) {
            var shared = Files.createDirectory(directory_.resolve("group" + mode));
            var group = otherGroup(shared);
            Files.setAttribute(shared, "unix:mode", mode);
            var file = new UploadSettings().directory(shared).createFile().toPath();
            assertEquals((Integer) Files.getAttribute(shared, "unix:mode") & 07777, (Integer) Files.getAttribute(file.getParent(), "unix:mode") & 07777);
            assertEquals(group, Files.getAttribute(file.getParent(), "posix:group"));
            if (mode == 02750) {
                assertEquals(group, Files.getAttribute(file, "posix:group"));
            }
        }
    }

    @Test
    void testAnUploadDirectoryOfAnotherGroupIsStillReadableByOthers()
    throws Exception {
        assumeTrue(directory_.getFileSystem().supportedFileAttributeViews().contains("posix"));
        // on Linux, a user usually isn't in the group of this one
        var shared = Path.of("/tmp").toRealPath();
        assumeTrue(((Integer) Files.getAttribute(shared, "unix:mode") & 07) == 07);
        var directory = new UploadSettings().directory(shared).createFile().toPath().getParent();
        try {
            assertEquals(05, (Integer) Files.getAttribute(directory, "unix:mode") & 07);
        } finally {
            rife.tools.FileUtils.deleteDirectory(directory.toFile());
        }
    }

    // the last group of the user that a directory can be given to
    private static Object otherGroup(Path directory)
    throws Exception {
        var groups = new String(new ProcessBuilder("id", "-Gn").start().getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        for (var name : groups.trim().split(" ")) {
            try {
                var group = directory.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByGroupName(name);
                Files.getFileAttributeView(directory, java.nio.file.attribute.PosixFileAttributeView.class).setGroup(group);
            } catch (java.io.IOException e) {
                // the name of a group can have spaces, or not be allowed
            }
        }
        return Files.getAttribute(directory, "posix:group");
    }

    @Test
    void testAnInvalidDirectoryIsOnlyAProblemForUploads() {
        RifeConfig.engine().setFileUploadPath("uploads\0");
        try (var runner = new SiteRunner().start(new Site() {
            public void setup() {
                get("/page", c -> c.print("page"));
                group(new Uploading());
            }
        })) {
            assertEquals("page", runner.handle("/page").getText());
            assertThrows(MultipartInvalidUploadDirectoryException.class, () -> send(runner, "/upload", 3));
        }
    }
}
