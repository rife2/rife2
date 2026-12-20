/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.FormElement;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockFileUpload;
import rife.test.MockRequest;
import rife.test.MockResponse;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Somebody who uses an administration the way a browser lets them: by
 * following the links and submitting the forms that a page actually holds,
 * and by going where a redirect sends them.
 */
class Administrator {
    final MockConversation conversation;
    // where the last redirect led, with the fragment that a browser scrolls to
    String landedOn;
    int status;

    Administrator(Site site) {
        conversation = new MockConversation(site);
    }

    Document open(String url) {
        return follow(conversation.doRequest(url), url);
    }

    Document click(Document page, String linkText) {
        for (var link : page.select("a[href]")) {
            if (link.text().equals(linkText)) {
                return open(link.attr("href"));
            }
        }
        return fail("no link '" + linkText + "' on " + page.title());
    }

    // submits the form that a selector finds, with the values that were
    // typed over what its fields already held
    Document submit(Document page, String formSelector, String... typed) {
        var form = page.selectFirst(formSelector);
        assertNotNull(form, "no form '" + formSelector + "' on " + page.title() + "\n" + page.selectFirst("main"));
        return submit((FormElement) form, typed);
    }

    // posts a form of a page, with its CSRF token, to another address, the
    // way a forged request from a page of the site would
    Document submitTo(Document page, String formSelector, String action, String... typed) {
        var form = (FormElement) page.selectFirst(formSelector);
        assertNotNull(form, "no form '" + formSelector + "' on " + page.title());
        form.attr("action", action);
        form.attr("method", "post");
        return submit(form, typed);
    }

    Document submitWithFile(Document page, String formSelector, String field, MockFileUpload file, String... typed) {
        var form = (FormElement) page.selectFirst(formSelector);
        assertNotNull(form, "no form '" + formSelector + "' on " + page.title());
        assertNotNull(form.selectFirst("input[type=file][name=" + field + "]"), "no file field '" + field + "' on " + page.title());
        return submit(form, java.util.Map.of(field, file), typed);
    }

    Document submit(FormElement form, String... typed) {
        return submit(form, java.util.Map.of(), typed);
    }

    private Document submit(FormElement form, java.util.Map<String, MockFileUpload> files, String... typed) {
        // ticked checkboxes that share a name each send their value, like
        // a browser does, and a typed value replaces all of them
        var values = new LinkedHashMap<String, java.util.List<String>>();
        for (var field : form.formData()) {
            values.computeIfAbsent(field.key(), key -> new java.util.ArrayList<>()).add(field.value());
        }
        for (var i = 0; i < typed.length; i += 2) {
            if (typed[i + 1] == null) {
                values.remove(typed[i]);
            } else {
                values.put(typed[i], java.util.List.of(typed[i + 1]));
            }
        }

        var action = form.attr("action");
        var request = new MockRequest();
        if ("post".equalsIgnoreCase(form.attr("method"))) {
            request.method(RequestMethod.POST);
        } else {
            // a GET form replaces the query string of its action
            action = action.replaceFirst("\\?.*$", "");
        }
        for (var value : values.entrySet()) {
            request.parameter(value.getKey(), value.getValue().toArray(new String[0]));
        }
        for (var file : files.entrySet()) {
            request.file(file.getKey(), file.getValue());
        }
        return follow(conversation.doRequest(action, request), action);
    }

    private Document follow(MockResponse response, String url) {
        landedOn = url;
        var hops = 0;
        while (response.getHeader("Location") != null) {
            assertTrue(++hops < 5, "redirect loop at " + landedOn);
            landedOn = response.getHeader("Location");
            response = conversation.doRequest(landedOn.replaceFirst("#.*$", ""));
        }
        status = response.getStatus();
        return response.getParsedHtml().getDocument();
    }

    // the row that a browser scrolls to and highlights after an operation
    Element targetRow(Document page) {
        var fragment = landedOn.indexOf('#');
        return fragment < 0 ? null : page.getElementById(landedOn.substring(fragment + 1));
    }

    static String flash(Document page) {
        var flash = page.selectFirst("p.crud-flash");
        return flash == null ? null : flash.text();
    }

    static String flashKind(Document page) {
        var flash = page.selectFirst("p.crud-flash");
        return flash == null ? null : flash.className().replace("crud-flash crud-flash-", "");
    }

    static List<String> errors(Document page) {
        return page.select(".crud-errors li").eachText();
    }

    static List<String> column(Document page, String property) {
        return page.select("td.crud-col-" + property).eachText();
    }

    static Element row(Document page, String firstCell) {
        for (var row : page.select("tbody tr")) {
            if (row.child(0).text().equals(firstCell)) {
                return row;
            }
        }
        return fail("no row '" + firstCell + "' in " + page.select("tbody tr td:first-child").eachText());
    }

    // what a row offers, by what its buttons and links read to somebody who
    // sees them
    static List<String> offered(Element row) {
        var result = new ArrayList<String>();
        for (var control : row.select("td.crud-actions a, td.crud-actions button")) {
            result.add(control.ownText().trim());
        }
        return result;
    }

    Document press(Element row, String label) {
        for (var link : row.select("td a")) {
            if (link.ownText().trim().equals(label)) {
                return open(link.attr("href"));
            }
        }
        for (var button : row.select("td button")) {
            if (button.ownText().trim().equals(label) || label.equals(button.attr("title"))) {
                return submit((FormElement) button.parent());
            }
        }
        return fail("row doesn't offer '" + label + "': " + offered(row));
    }

    // every control of a form has a label that names it, and is told about
    // the help, the error and the conflict that are written underneath it
    static void assertFormIsLabelled(Document page) {
        for (var control : page.select("form.crud-form input:not([type=hidden]), form.crud-form select, form.crud-form textarea")) {
            // a checkbox that picks one instance is labelled by the label
            // that holds it, while its group is the one that's described
            if (control.parent().is("label.crud-pick")) {
                var group = control.closest("fieldset.crud-picks");
                assertNotNull(group, "a pick outside its group: " + control);
                assertFalse(group.select("> legend").text().isEmpty(), "a group without a legend: " + group.id());
                var described = group.attr("aria-describedby");
                for (var note : group.select("> .crud-help, > .crud-fielderror, > .crud-conflict")) {
                    assertTrue((" " + described + " ").contains(" " + note.id() + " "), group.id() + " isn't described by " + note.id());
                }
                assertFalse(control.hasAttr("aria-invalid"), "aria-invalid on a pick of " + group.id());
                continue;
            }
            var id = control.id();
            assertFalse(id.isEmpty(), "a control without an id: " + control);
            assertEquals(1, page.select("label[for=" + id + "]").size(), "label of " + id);
            var described = control.attr("aria-describedby");
            for (var note : control.parent().select(".crud-help, .crud-fielderror, .crud-conflict")) {
                assertTrue((" " + described + " ").contains(" " + note.id() + " "), id + " isn't described by " + note.id());
            }
            for (var described_id : described.isEmpty() ? new String[0] : described.split(" ")) {
                assertNotNull(page.getElementById(described_id), id + " is described by something that isn't there: " + described_id);
            }
            assertEquals(control.parent().hasClass("crud-invalid"), control.hasAttr("aria-invalid"), "aria-invalid of " + id);
        }
        for (var link : page.select(".crud-errors a")) {
            assertNotNull(page.getElementById(link.attr("href").substring(1)), "an error leads nowhere: " + link);
        }
    }
}
