/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.cmf.loader.xhtml;

import org.junit.jupiter.api.Test;
import rife.cmf.MimeType;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class TestSAXLoader {
    @Test
    void testIsBackendPresent() {
        var loader = new SAXLoader();
        assertTrue(loader.isBackendPresent());
    }

    @Test
    void testLoadSuccess() {
        var loader = new SAXLoader();
        Set<String> errors = new HashSet<>();

        var xhtml = loader.load("<p>some <b>html</b> here</p>", true, errors);

        assertNotNull(xhtml);
        assertEquals(0, errors.size());
    }

    @Test
    void testLoadUnsupportedType() {
        var loader = new SAXLoader();
        Set<String> errors = new HashSet<>();

        var xhtml = loader.load(new Object(), true, errors);

        assertNull(xhtml);
        assertEquals(0, errors.size());
    }

    @Test
    void testLoadFromStringSuccessFragment() {
        var loader = new SAXLoader();
        Set<String> errors = new HashSet<>();

        var xhtml = loader.loadFromString("<p>some <b>html</b> here</p>", true, errors);

        assertNotNull(xhtml);
        assertEquals(xhtml.originalMimeType(), MimeType.APPLICATION_XHTML);
        assertEquals(0, errors.size());
    }

    @Test
    void testLoadFromStringSuccessComplete() {
        var loader = new SAXLoader();
        Set<String> errors = new HashSet<>();

        var xhtml = loader.loadFromString("""
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.0 Transitional//EN" "http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd">
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title></title></head><body>
            <p>body</p>
            </body></html>""", false, errors);

        assertNotNull(xhtml);
        assertEquals(xhtml.originalMimeType(), MimeType.APPLICATION_XHTML);
        assertEquals(0, errors.size());
    }

    @Test
    void testLoadFromStringError() {
        var loader = new SAXLoader();
        Set<String> errors = new HashSet<>();

        var xhtml = loader.loadFromString("<i><b>error</i>", true, errors);

        assertNull(xhtml);
        assertEquals(1, errors.size());
    }

    @Test
    void testLoadFromStringErrorNoList() {
        var loader = new SAXLoader();

        var xhtml = loader.loadFromString("<i><b>error</i>", true, null);

        assertNull(xhtml);
    }

    @Test
    void testLoadDocumentOfEachDoctype() {
        var body = "<body><p>caf&eacute; &euro; &alpha;</p></body>";
        for (var doctype : new String[][]{
            {"Transitional", "transitional", body},
            {"Strict", "strict", body},
            {"Frameset", "frameset", "<frameset cols=\"50%,50%\"><frame src=\"a\"/><noframes>" + body + "</noframes></frameset>"}}) {
            var document = "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 " + doctype[0] + "//EN\" \"http://www.w3.org/TR/xhtml1/DTD/xhtml1-" + doctype[1] + ".dtd\">" +
                           "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>title</title></head>" + doctype[2] + "</html>";

            var errors = new HashSet<String>();
            assertNotNull(new SAXLoader().loadFromString(document, false, errors), doctype[1] + " " + errors);
            assertEquals(Set.of(), errors, doctype[1]);
            assertNotNull(new SAXLoader().loadFromString(document.replaceFirst("PUBLIC \"[^\"]+\"", "SYSTEM"), false, errors), doctype[1] + " " + errors);

            assertNull(new SAXLoader().loadFromString(document.replace("<p>", "<p><bogus/>"), false, errors), doctype[1]);
            assertTrue(errors.toString().contains("bogus"), doctype[1] + " " + errors);
        }
    }
}
