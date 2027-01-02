/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ReadListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import rife.config.RifeConfig;
import rife.ioc.HierarchicalProperties;
import rife.servlet.RifeFilter;
import rife.test.MockConversation;
import rife.test.MockFileUpload;
import rife.test.MockRequest;
import rife.tools.FileUtils;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

public class TestUploadLifecycle {
    private static final String BOUNDARY = "rife2multipartboundary";
    private static final String CONTENT_TYPE = "multipart/form-data; boundary=" + BOUNDARY;

    @TempDir
    File directory_;
    private File uploads_;
    private RifeConfig.Saved saved_;

    @BeforeEach
    void setup() {
        saved_ = RifeConfig.instance().save();
        uploads_ = new File(directory_, "uploads");
        RifeConfig.engine().setFileUploadPath(uploads_.getAbsolutePath()).setLogEngineExceptions(false);
    }

    @AfterEach
    void tearDown() {
        saved_.close();
    }

    // the files in the directories of the processes, without their locks
    public static List<File> uploads(File directory) {
        if (!directory.exists()) {
            return List.of();
        }
        var files = new ArrayList<File>();
        try {
            Files.walkFileTree(directory.toPath(), new SimpleFileVisitor<>() {
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isRegularFile() && !file.endsWith("lock")) {
                        files.add(file.toFile());
                    }
                    return FileVisitResult.CONTINUE;
                }

                // the server can be deleting them at the same time
                public FileVisitResult visitFileFailed(Path file, IOException e)
                throws IOException {
                    if (e instanceof NoSuchFileException) {
                        return FileVisitResult.CONTINUE;
                    }
                    throw e;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return files;
    }

    private interface Sender {
        String send(String path, String contentType, byte[] body)
        throws Exception;
    }

    private static byte[] body(int files, int size) {
        var body = new StringBuilder("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"text\"\r\n\r\nthe text\r\n");
        for (var i = 0; i < files; i++) {
            body.append("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"doc\"; filename=\"doc.txt\"\r\n\r\n")
                .append("x".repeat(size)).append("\r\n");
        }
        return body.append("--" + BOUNDARY + "--\r\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    private Site site() {
        return new Site() {
            public void setup() {
                post("/upload", c -> c.print(c.parameter("text") + ";" + FileUtils.readString(c.file("doc").getFile()) + ";" + TestUploadLifecycle.uploads(uploads_).size()));
                post("/ignored", c -> c.print("ignored"));
                post("/redirected", c -> c.redirectPermanent("https://example.com/"));
                post("/responded", c -> {
                    c.print("responded");
                    c.respond();
                });
                post("/failed", c -> {
                    throw new IllegalStateException("failed");
                });
                post("/deferred", Context::defer);
                post("/cleared", c -> {
                    c.files().clear();
                    c.print("cleared");
                });
                post("/moved", c -> {
                    Files.move(c.file("doc").getFile().toPath(), new File(directory_, "moved").toPath(), StandardCopyOption.REPLACE_EXISTING);
                    c.print("moved");
                });
            }
        };
    }

    private void verify(Sender sender, int unhandled)
    throws Exception {
        // without a route, the body isn't read at all
        assertEquals(unhandled, status(sender.send("/nothing", CONTENT_TYPE, body(1, 10))));
        assertFalse(uploads_.exists());

        assertEquals("200:the text;xxx;2", sender.send("/upload", CONTENT_TYPE, body(2, 3)));
        assertLeft();
        assertEquals("200:ignored", sender.send("/ignored", CONTENT_TYPE, body(2, 3)));
        assertLeft();
        assertEquals(308, status(sender.send("/redirected", CONTENT_TYPE, body(2, 3))));
        assertLeft();
        assertEquals("200:responded", sender.send("/responded", CONTENT_TYPE, body(2, 3)));
        assertLeft();
        assertEquals(500, status(sender.send("/failed", CONTENT_TYPE, body(2, 3))));
        assertLeft();
        assertEquals(unhandled, status(sender.send("/deferred", CONTENT_TYPE, body(2, 3))));
        assertLeft();
        assertEquals("200:cleared", sender.send("/cleared", CONTENT_TYPE, body(2, 3)));
        assertLeft();
        assertEquals("200:moved", sender.send("/moved", CONTENT_TYPE, body(1, 3)));
        assertLeft();
        assertEquals("xxx", Files.readString(new File(directory_, "moved").toPath()));

        // what the request sent is refused, without anything staying behind
        var cut_off = body(2, 3);
        assertEquals(400, status(sender.send("/upload", CONTENT_TYPE, java.util.Arrays.copyOf(cut_off, cut_off.length - BOUNDARY.length() - 8))));
        assertLeft();
        assertEquals(400, status(sender.send("/upload", "multipart/form-data; boundary=", body(1, 3))));
        assertLeft();
        RifeConfig.engine().setFileUploadTotalSizeLimit(5);
        assertEquals(413, status(sender.send("/upload", CONTENT_TYPE, body(2, 3))));
        assertLeft();
        RifeConfig.engine().setFileUploadTotalSizeLimit(-1).setMultipartPartLimit(2);
        assertEquals(400, status(sender.send("/upload", CONTENT_TYPE, body(2, 3))));
        assertLeft();
        RifeConfig.engine().setMultipartPartLimit(3);
        assertEquals("200:the text;xxx;2", sender.send("/upload", CONTENT_TYPE, body(2, 3)));
        assertLeft();
    }

    private static int status(String answer) {
        return Integer.parseInt(answer.substring(0, 3));
    }

    // a server answers before the end of the request deletes the files
    private void assertLeft()
    throws InterruptedException {
        for (var i = 0; i < 500 && !uploads(uploads_).isEmpty(); i++) {
            Thread.sleep(10);
        }
        assertEquals(List.of(), uploads(uploads_));
    }

    private static Sender http(int port) {
        var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        return (path, type, body) -> {
            var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", type)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build(), HttpResponse.BodyHandlers.ofString());
            return response.statusCode() + ":" + response.body();
        };
    }

    @Test
    void testJetty()
    throws Exception {
        try (var server = new TestServerRunner(site())) {
            verify(http(8181), 405);
        }
    }

    @Test
    void testTomcat()
    throws Exception {
        try (var server = new TestTomcatRunner(site())) {
            verify(http(8282), 404);
        }
    }

    @Test
    void testSiteRunner()
    throws Exception {
        try (var runner = new SiteRunner().start(site())) {
            verify((path, type, body) -> {
                var response = runner.handle(path, new SiteRequest(RequestMethod.POST).header("Content-Type", type).bodyAsStream(new ByteArrayInputStream(body)));
                return response.getStatus() + ":" + response.getText();
            }, 404);
        }
    }

    private static HttpServletRequest servletRequest(String path, byte[] body) {
        var input = new ByteArrayInputStream(body);
        var stream = new ServletInputStream() {
            public boolean isFinished() { return input.available() == 0; }
            public boolean isReady() { return true; }
            public void setReadListener(ReadListener listener) { }
            public int read() { return input.read(); }
        };
        return (HttpServletRequest) Proxy.newProxyInstance(TestUploadLifecycle.class.getClassLoader(), new Class[]{HttpServletRequest.class}, (proxy, method, arguments) -> switch (method.getName()) {
            case "getContentType" -> CONTENT_TYPE;
            case "getHeader" -> "content-type".equalsIgnoreCase((String) arguments[0]) ? CONTENT_TYPE : null;
            case "getMethod" -> "POST";
            case "getRequestURI" -> path;
            case "getContextPath" -> "";
            case "getInputStream" -> stream;
            default -> null;
        });
    }

    private static HttpServletResponse servletResponse() {
        return (HttpServletResponse) Proxy.newProxyInstance(TestUploadLifecycle.class.getClassLoader(), new Class[]{HttpServletResponse.class}, (proxy, method, arguments) -> null);
    }

    // runs in its own JVM, with the upload directory as its argument
    public static class UploadsUntilExit {
        public static void main(String[] arguments)
        throws Exception {
            RifeConfig.engine().setFileUploadPath(arguments[0]).setFileUploadSizeLimit(3);

            // the filter deletes the file, so what's put in its place stays
            var uploaded = new File[1];
            var filter = new RifeFilter();
            filter.init(new HierarchicalProperties(), new Site() {
                public void setup() {
                    post("/upload", c -> uploaded[0] = c.file("doc").getFile());
                    post("/exit", c -> {
                        if (TestUploadLifecycle.uploads(new File(arguments[0])).size() != 5) throw new IllegalStateException("not on disk");
                        System.exit(0);
                    });
                }
            });
            filter.doFilter(servletRequest("/upload", body(1, 3)), servletResponse(), (request, response) -> { });
            if (uploaded[0].exists()) throw new IllegalStateException("not deleted by the filter");
            Files.writeString(uploaded[0].toPath(), "in its place");

            // without the filter nothing closes the files, and one is too large
            for (var size : new int[]{3, 4}) {
                var request = new rife.servlet.HttpRequest(servletRequest("/upload", body(2, size)));
                request.init();
                if (request.getFiles().get("doc").length != 2) throw new IllegalStateException("not uploaded");
            }
            new MockRequest().file("doc", upload("one"));

            // the request never ends
            filter.doFilter(servletRequest("/exit", body(1, 3)), servletResponse(), (request, response) -> { });
            System.exit(1);
        }
    }

    @Test
    void testFilesThatNothingClosesAreDeletedWhenTheJvmExits()
    throws Exception {
        var output = new File(directory_, "output");
        var process = new ProcessBuilder(TestJavaCommand.forMain(null, UploadsUntilExit.class.getName(), uploads_.getAbsolutePath()))
            .redirectErrorStream(true).redirectOutput(output).start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS));
        } finally {
            process.destroyForcibly();
        }
        assertEquals(0, process.exitValue(), Files.readString(output.toPath()));
        var left = uploads(uploads_);
        assertEquals(1, left.size());
        assertEquals("in its place", Files.readString(left.get(0).toPath()));
    }

    @Test
    void testARequestWithoutARouteIsPassedOnWithItsBody()
    throws Exception {
        var filter = new RifeFilter();
        filter.init(new HierarchicalProperties(), site());
        try {
            var body = body(1, 3);
            var passed = new byte[1][];
            FilterChain chain = (next_request, next_response) -> passed[0] = next_request.getInputStream().readAllBytes();
            filter.doFilter(servletRequest("/nothing", body), servletResponse(), chain);
            assertArrayEquals(body, passed[0]);
            assertFalse(uploads_.exists());
        } finally {
            filter.destroy();
        }
    }

    // like an application that saves the files of a web view itself
    private class ProvidingRequest extends SiteRequest {
        final File file_ = new File(directory_, "provided");

        ProvidingRequest()
        throws IOException {
            super(RequestMethod.POST);
            Files.writeString(file_.toPath(), "content");
            var uploaded = new UploadedFile("doc.txt", "text/plain");
            uploaded.setTempFile(file_);
            var files = new HashMap<>(Map.of("doc", new UploadedFile[]{uploaded}));
            files.put("none", null);
            setUploadedFiles(files);
        }
    }

    @Test
    void testProvidedFilesAreDeletedHoweverTheRequestEnds()
    throws Exception {
        var ignoring = new SiteResponseListener() {
            public void committed(SiteResponse response) { }
            public void content(byte[] bytes, int offset, int length) { }
            public void completed() { }
            public void failed(Throwable error) { }
        };
        var runner = new SiteRunner().start(site());
        try {
            for (var path : new String[]{"/ignored", "/cleared", "/nothing", "/failed"}) {
                var request = new ProvidingRequest();
                runner.handle(path, request, ignoring);
                assertFalse(request.file_.exists(), path);
            }

            var cancelled = new ProvidingRequest();
            cancelled.cancel();
            runner.handle("/ignored", cancelled, ignoring);
            assertFalse(cancelled.file_.exists());

            // provided while the request is parsed, and taken out by the element
            var parsing = new ProvidingRequest() {
                private final Map<String, UploadedFile[]> provided_ = getFiles();

                @Override
                protected void parseParameters(String queryString) {
                    setUploadedFiles(provided_);
                }
            };
            parsing.setUploadedFiles(null);
            runner.handle("/cleared", parsing, ignoring);
            assertFalse(parsing.file_.exists());

            // the application handles this one itself
            var elsewhere = new ProvidingRequest();
            runner.handle("https://elsewhere.example/ignored", elsewhere, ignoring);
            assertTrue(elsewhere.file_.exists());
        } finally {
            runner.close();
        }

        var late = new ProvidingRequest();
        runner.handle("/ignored", late, ignoring);
        assertFalse(late.file_.exists());
    }

    @Test
    void testParametersOfTheQueryStringStayAfterARequestWithoutARoute() {
        try (var runner = new SiteRunner().start(site())) {
            var request = new SiteRequest(RequestMethod.POST).header("Content-Type", CONTENT_TYPE).bodyAsBytes(body(1, 3));
            runner.handle("/nothing?q=1", request);
            assertEquals("1", request.getParameters().get("q")[0]);
            assertNull(request.getFiles());
        }
    }

    @Test
    void testARequestThatsCancelledWhileItsBodyIsReadDoesntReachTheElement()
    throws Exception {
        var reached = new AtomicBoolean();
        try (var runner = new SiteRunner().start(new Site() {
            public void setup() {
                post("/upload", c -> reached.set(true));
            }
        })) {
            var request = new SiteRequest(RequestMethod.POST).header("Content-Type", CONTENT_TYPE);
            request.bodyAsStream(new ByteArrayInputStream(body(1, 3)) {
                public synchronized int read(byte[] b, int off, int len) {
                    request.cancel();
                    return super.read(b, off, len);
                }
            });
            runner.handle("/upload", request);
            assertTrue(request.isCancelled());
            assertFalse(reached.get());
            assertLeft();
        }
    }

    @Test
    void testABodyThatStopsIsAnErrorOfTheClient()
    throws Exception {
        try (var runner = new SiteRunner().start(site())) {
            var body = body(1, 200_000);
            var response = runner.handle("/upload", new SiteRequest(RequestMethod.POST)
                .header("Content-Type", CONTENT_TYPE)
                .bodyAsStream(new InputStream() {
                    private int position_ = 0;

                    public int read()
                    throws IOException {
                        if (position_ == 150_000) {
                            throw new IOException("connection reset");
                        }
                        return body[position_++];
                    }
                }));
            assertEquals(400, response.getStatus());
            assertLeft();
        }
    }

    private static MockFileUpload upload(String content) {
        return new MockFileUpload("doc.txt", new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)), "text/plain");
    }

    @Test
    void testAMockRequestCanBeSentAgainWithItsFiles()
    throws Exception {
        var conversation = new MockConversation(site());
        var request = new MockRequest().method(RequestMethod.POST).parameter("text", "sent").file("doc", upload("one"));
        // like before, the file is there as soon as it's set
        assertTrue(request.getFile("doc").getFile().exists());
        for (var i = 0; i < 3; i++) {
            assertEquals("sent;one;1", conversation.doRequest("/upload", request).getText());
            assertLeft();
        }

        request.file("doc", upload("two"));
        request.file("doc", upload("three"));
        assertEquals("sent;three;1", conversation.doRequest("/upload", request).getText());
        assertLeft();
    }

    @Test
    void testAMockRequestHasTheLimitOfAllFilesTogether()
    throws Exception {
        var conversation = new MockConversation(site());
        RifeConfig.engine().setFileUploadSizeLimit(3).setFileUploadTotalSizeLimit(6);
        var request = new MockRequest().method(RequestMethod.POST).parameter("text", "sent")
            .file("doc", upload("one"))
            .file("other", upload("two"))
            .file("large", upload("four"));
        // a file that's too large on its own is dropped, so it doesn't count
        assertTrue(request.getFile("large").wasSizeExceeded());
        assertEquals("sent;one;2", conversation.doRequest("/upload", request).getText());
        RifeConfig.engine().setFileUploadTotalSizeLimit(5);
        assertEquals(413, conversation.doRequest("/upload", request).getStatus());
        assertLeft();
        // the sizes are checked each time that it's sent
        RifeConfig.engine().setFileUploadSizeCheck(false);
        assertEquals("sent;one;3", conversation.doRequest("/upload", request).getText());
        assertLeft();
    }

    @Test
    void testAMockRequestForgetsAFileThatIsReplacedByAParameter()
    throws Exception {
        var conversation = new MockConversation(site());
        RifeConfig.engine().setFileUploadTotalSizeLimit(5);
        for (var values : new Object[][]{{"text"}, {1}}) {
            var request = new MockRequest().method(RequestMethod.POST).file("doc", upload("larger"));
            if (values[0] instanceof String value) {
                request.parameter("doc", value);
            } else {
                request.parameter("doc", values);
            }
            assertLeft();
            assertEquals("200:ignored", send(conversation, "/ignored", request));
            assertLeft();
        }
    }

    @Test
    void testAFileThatAnElementTakesOutOfAMockRequestIsDeleted()
    throws Exception {
        var conversation = new MockConversation(site());
        var request = new MockRequest().method(RequestMethod.POST).file("doc", upload("content"));
        assertEquals("200:cleared", send(conversation, "/cleared", request));
        assertLeft();
        // it's no longer part of the request
        RifeConfig.engine().setFileUploadTotalSizeLimit(5);
        assertEquals("200:ignored", send(conversation, "/ignored", request));
        assertLeft();
    }

    private static String send(MockConversation conversation, String path, MockRequest request) {
        var response = conversation.doRequest(path, request);
        return response.getStatus() + ":" + response.getText();
    }
}
