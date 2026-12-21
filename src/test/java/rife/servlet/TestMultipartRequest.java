/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.servlet;

import org.junit.jupiter.api.Test;
import rife.config.RifeConfig;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
