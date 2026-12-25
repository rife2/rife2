/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.servlet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import rife.config.RifeConfig;
import rife.engine.TestUploadLifecycle;
import rife.engine.exceptions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.SequenceInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class TestMultipartRequest {
    private static final String BOUNDARY = "rife2multipartboundary";

    private static MultipartRequest parse(byte[]... parts)
    throws Exception {
        var body = new ByteArrayOutputStream();
        for (var part : parts) {
            body.write(part);
        }
        body.write(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return new MultipartRequest("multipart/form-data; boundary=" + BOUNDARY, new ByteArrayInputStream(body.toByteArray()));
    }

    private static byte[] field(String name, String value) {
        return ("--" + BOUNDARY + "\r\n" +
                "Content-Disposition: form-data; name=\"" + name + "\"\r\n" +
                "\r\n" +
                value + "\r\n").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] file(String name, byte[] content)
    throws Exception {
        var part = new ByteArrayOutputStream();
        part.write(("--" + BOUNDARY + "\r\n" +
                    "Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + name + ".bin\"\r\n" +
                    "Content-Type: application/octet-stream\r\n" +
                    "\r\n").getBytes(StandardCharsets.UTF_8));
        part.write(content);
        part.write("\r\n".getBytes(StandardCharsets.UTF_8));
        return part.toByteArray();
    }

    @TempDir
    File directory_;
    private RifeConfig.Saved saved_;

    @BeforeEach
    void setup() {
        saved_ = RifeConfig.instance().save();
        RifeConfig.engine().setFileUploadPath(directory_.getAbsolutePath());
    }

    @AfterEach
    void tearDown() {
        saved_.close();
    }

    @Test
    void testACharacterAcrossTheEdgeOfTheBufferIsKept()
    throws Exception {
        var value = "a".repeat(8191) + "é and more";
        var request = parse(field("text", value), field("next", "after"));
        assertEquals(value, request.getParameterMap().get("text")[0]);
        assertEquals("after", request.getParameterMap().get("next")[0]);
    }

    @Test
    void testALineThatFillsTheBufferEndsThere()
    throws Exception {
        var value = "a".repeat(8190);
        var request = parse(field("text", value), field("next", "after"));
        assertEquals(value, request.getParameterMap().get("text")[0]);
        assertEquals("after", request.getParameterMap().get("next")[0]);
    }

    @Test
    void testAFileWhoseEndFillsTheBufferIsKeptExactly()
    throws Exception {
        var content = new byte[100 * 1024 - 1];
        java.util.Arrays.fill(content, (byte) 'x');
        var request = parse(file("doc", content), field("next", "after"));
        assertArrayEquals(content, Files.readAllBytes(request.getFileMap().get("doc")[0].getFile().toPath()));
        assertEquals("after", request.getParameterMap().get("next")[0]);
    }

    @Test
    void testAFileKeepsALineBreakThatEndsTheBuffer()
    throws Exception {
        var content = new byte[100 * 1024 + 10];
        java.util.Arrays.fill(content, (byte) 'x');
        content[100 * 1024 - 2] = '\r';
        content[100 * 1024 - 1] = '\n';
        content[100 * 1024 + 9] = '\r';
        var request = parse(file("doc", content));
        assertArrayEquals(content, Files.readAllBytes(request.getFileMap().get("doc")[0].getFile().toPath()));
    }

    @Test
    void testAFileKeepsACarriageReturnThatEndsTheBuffer()
    throws Exception {
        var alone = new byte[100 * 1024 + 10];
        java.util.Arrays.fill(alone, (byte) 'x');
        alone[100 * 1024 - 1] = '\r';
        var followed = alone.clone();
        followed[100 * 1024] = '\n';
        var request = parse(file("alone", alone), file("followed", followed));
        assertArrayEquals(alone, Files.readAllBytes(request.getFileMap().get("alone")[0].getFile().toPath()));
        assertArrayEquals(followed, Files.readAllBytes(request.getFileMap().get("followed")[0].getFile().toPath()));
    }

    @Test
    void testAFileEndingInACarriageReturnAtTheEdgeOfTheBufferIsKept()
    throws Exception {
        var content = new byte[100 * 1024];
        java.util.Arrays.fill(content, (byte) 'x');
        content[100 * 1024 - 1] = '\r';
        var request = parse(file("doc", content));
        assertArrayEquals(content, Files.readAllBytes(request.getFileMap().get("doc")[0].getFile().toPath()));
    }

    @Test
    void testTheLineBreaksOfAFileCountTowardsTheLimit()
    throws Exception {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setFileUploadSizeLimit(100).setFileUploadSizeCheck(true).setFileUploadSizeException(false);
            var breaks = "\r\n".repeat(60).getBytes(StandardCharsets.UTF_8);
            assertTrue(parse(file("doc", breaks)).getFileMap().get("doc")[0].wasSizeExceeded());

            var limit = ("x".repeat(48) + "\r\n").repeat(2).getBytes(StandardCharsets.UTF_8);
            var kept = parse(file("doc", limit)).getFileMap().get("doc")[0];
            assertFalse(kept.wasSizeExceeded());
            assertArrayEquals(limit, Files.readAllBytes(kept.getFile().toPath()));

            RifeConfig.engine().setFileUploadSizeLimit(100 * 1024);
            var held = new byte[100 * 1024 + 1];
            java.util.Arrays.fill(held, (byte) 'x');
            held[100 * 1024 - 1] = '\r';
            assertTrue(parse(file("doc", held)).getFileMap().get("doc")[0].wasSizeExceeded());
        }
    }

    private static MultipartRequest parseRaw(byte[] body) {
        return new MultipartRequest("multipart/form-data; boundary=" + BOUNDARY, new ByteArrayInputStream(body));
    }

    private static byte[] join(byte[]... parts)
    throws Exception {
        var body = new ByteArrayOutputStream();
        for (var part : parts) {
            body.write(part);
        }
        return body.toByteArray();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private void assertNothingLeft() {
        assertEquals(0, TestUploadLifecycle.uploads(directory_).size());
    }

    @Test
    void testAFailureLeavesNoFiles()
    throws Exception {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setFileUploadPath(directory_.getAbsolutePath());
            var good = file("good", new byte[]{1, 2, 3});

            assertThrows(MultipartInvalidContentDispositionException.class, () -> parse(good, bytes("--" + BOUNDARY + "\r\nContent-Disposition: attachment; name=\"a\"\r\n\r\nb\r\n")));
            assertNothingLeft();

            // the connection is lost in the middle of the second file
            var started = join(good, file("half", new byte[500]));
            assertThrows(MultipartInputErrorException.class, () -> new MultipartRequest("multipart/form-data; boundary=" + BOUNDARY,
                new SequenceInputStream(new ByteArrayInputStream(started, 0, started.length - 100), new InputStream() {
                    public int read()
                    throws IOException {
                        throw new IOException("connection reset");
                    }
                })));
            assertNothingLeft();

            RifeConfig.engine().setFileUploadSizeLimit(3).setFileUploadSizeException(true);
            assertThrows(MultipartFileTooBigException.class, () -> parse(good, file("large", new byte[4])));
            assertNothingLeft();
        }
    }

    @Test
    void testClosingDeletesTheFiles()
    throws Exception {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setFileUploadPath(directory_.getAbsolutePath()).setFileUploadSizeLimit(3);
            try (var request = parse(file("one", new byte[3]), file("two", new byte[3]), file("large", new byte[4]))) {
                assertEquals(2, TestUploadLifecycle.uploads(directory_).size());
                assertNull(request.getFileMap().get("large")[0].getFile());
                request.getFileMap().clear();
            }
            assertNothingLeft();
        }
    }

    @Test
    void testABodyThatEndsInsideAPartIsRefused()
    throws Exception {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setFileUploadPath(directory_.getAbsolutePath());
            var field = field("text", "value");
            var file = file("doc", bytes("content"));
            for (var body : new byte[][]{
                field,
                file,
                join(field, file),
                bytes("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"text\"\r\n")}) {
                assertThrows(MultipartUnexpectedEndingException.class, () -> parseRaw(body), () -> new String(body, StandardCharsets.UTF_8));
                assertNothingLeft();
            }

            // some clients leave out the last dashes, or add something after them
            for (var ending : new String[]{"--" + BOUNDARY + "\r\n", "--" + BOUNDARY, "--" + BOUNDARY + "--", "--" + BOUNDARY + "--\r\nepilogue\r\n"}) {
                try (var request = parseRaw(join(field, file, bytes(ending)))) {
                    assertEquals("value", request.getParameterMap().get("text")[0], ending);
                    assertEquals("content", Files.readString(request.getFileMap().get("doc")[0].getFile().toPath()), ending);
                }
            }
            assertTrue(parseRaw(bytes("--" + BOUNDARY + "--\r\n")).getParameterMap().isEmpty());
        }
    }

    @Test
    void testAnEmptyBoundaryIsMissing() {
        for (var boundary : new String[]{"", "\"", "\"\""}) {
            assertThrows(MultipartMissingBoundaryException.class, () -> new MultipartRequest("multipart/form-data; boundary=" + boundary, new ByteArrayInputStream(new byte[]{1})), boundary);
        }
    }

    @Test
    void testTheLimitOfAllFilesTogether()
    throws Exception {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setFileUploadPath(directory_.getAbsolutePath()).setFileUploadSizeLimit(10);
            // a file that's too large is dropped, so it doesn't count
            var tens = new byte[11][];
            for (var i = 0; i < 11; i++) {
                tens[i] = file("doc", new byte[i == 3 ? 11 : 10]);
            }
            try (var request = parse(tens)) {
                assertEquals(10, TestUploadLifecycle.uploads(directory_).size());
                assertTrue(request.getFileMap().get("doc")[3].wasSizeExceeded());
            }

            var too_big = assertThrows(MultipartFilesTooBigException.class, () -> parse(join(tens), file("doc", new byte[1])));
            assertEquals(100, too_big.getSizeLimit());
            assertNothingLeft();

            RifeConfig.engine().setFileUploadSizeCheck(false);
            parse(join(tens), file("doc", new byte[1])).close();
            assertNothingLeft();
        }
    }

    @Test
    void testTheLimitOfParts()
    throws Exception {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setFileUploadPath(directory_.getAbsolutePath()).setMultipartPartLimit(3).setFileUploadSizeCheck(false);
            var three = join(field("a", "1"), file("doc", new byte[1]), field("a", "2"));
            parse(three).close();
            assertThrows(MultipartFormLimitException.class, () -> parse(three, file("doc", new byte[1])));
            assertThrows(MultipartFormLimitException.class, () -> parse(three, field("a", "3")));
            assertNothingLeft();
            RifeConfig.engine().setMultipartPartLimit(-1);
            parse(three, field("a", "3")).close();
        }
    }

    @Test
    void testTheLimitOfEverythingOutsideTheFiles()
    throws Exception {
        try (var saved = RifeConfig.instance().save()) {
            RifeConfig.engine().setFileUploadPath(directory_.getAbsolutePath()).setFileUploadSizeCheck(false);
            var ending = bytes("--" + BOUNDARY + "--\r\n");
            var text = join(field("a", "x".repeat(20_000)), field("b", "y"));
            RifeConfig.engine().setMultipartTextSizeLimit(text.length + ending.length);
            parse(text).close();
            RifeConfig.engine().setMultipartTextSizeLimit(text.length + ending.length - 1);
            assertThrows(MultipartFormLimitException.class, () -> parse(text));

            // the content of a file doesn't count, its headers do
            RifeConfig.engine().setMultipartTextSizeLimit(300);
            parse(file("doc", new byte[1000])).close();
            assertThrows(MultipartFormLimitException.class, () -> parse(file("d".repeat(300), new byte[1])));
            assertNothingLeft();

            // a line without an end isn't read any further than the limit
            var read = new int[1];
            assertThrows(MultipartFormLimitException.class, () -> new MultipartRequest("multipart/form-data; boundary=" + BOUNDARY, new InputStream() {
                public int read() {
                    read[0]++;
                    return 'x';
                }
            }));
            assertTrue(read[0] <= 16 * 1024, String.valueOf(read[0]));

            RifeConfig.engine().setMultipartTextSizeLimit(-1);
            parse(text).close();
        }
    }

    @Test
    void testAHeaderOfManyLinesIsReadQuickly() {
        var body = bytes("--" + BOUNDARY + "\r\nContent-Disposition: form-data;\r\n name=\"text\"\r\nX-Long: a\r\n" +
                         " x\n".repeat(600_000) + "\r\nvalue\r\n--" + BOUNDARY + "--\r\n");
        // takes a fraction of a second, and far longer than this when each line copies the ones before
        var request = assertTimeoutPreemptively(Duration.ofSeconds(8), () -> parseRaw(body));
        assertEquals("value", request.getParameterMap().get("text")[0]);
    }

    @Test
    void testAnUploadDirectoryIsCreatedForItsUserOnly()
    throws Exception {
        assumeTrue(directory_.toPath().getFileSystem().supportedFileAttributeViews().contains("posix"));
        try (var saved = RifeConfig.instance().save()) {
            var existing = new File(directory_, "existing");
            Files.createDirectory(existing.toPath());
            var permissions = Files.getPosixFilePermissions(existing.toPath());
            var uploads = new File(existing, "data/uploads");
            RifeConfig.engine().setFileUploadPath(uploads.getAbsolutePath());
            try (var request = parse(file("doc", new byte[1]))) {
                assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(uploads.toPath())));
                assertEquals(permissions, Files.getPosixFilePermissions(uploads.getParentFile().toPath()));

                // a copy keeps the permissions that other files get
                var other = Files.createFile(new File(directory_, "other").toPath());
                var copy = new File(directory_, "copy").toPath();
                Files.copy(request.getFileMap().get("doc")[0].getFile().toPath(), copy);
                assertEquals(Files.getPosixFilePermissions(other), Files.getPosixFilePermissions(copy));
            }

            RifeConfig.engine().setFileUploadPath(existing.getAbsolutePath());
            parse(file("doc", new byte[1])).close();
            assertEquals(permissions, Files.getPosixFilePermissions(existing.toPath()));
        }
    }
}
