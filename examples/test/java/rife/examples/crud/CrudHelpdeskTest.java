/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.database.Datasource;
import rife.examples.crud.models.Priority;
import rife.examples.crud.models.TicketEvent;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static rife.examples.crud.Administrator.*;

class CrudHelpdeskTest {
    private CrudHelpdesk helpdesk_;
    private Administrator admin_;

    @BeforeEach
    void setup() {
        helpdesk_ = new CrudHelpdesk(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_helpdesk_test;DB_CLOSE_DELAY=-1", "sa", "", 5));
        admin_ = new Administrator(helpdesk_);
        helpdesk_.admin.install();
        helpdesk_.seed();
    }

    @AfterEach
    void tearDown() {
        helpdesk_.admin.remove();
    }

    private List<String> logged() {
        return helpdesk_.log.restore().stream().map(event -> event.getReference() + " " + event.getWhat()).toList();
    }

    @Test
    void theOverviewSaysWhichDeploymentThisIs() {
        var page = admin_.open("/helpdesk/");
        assertEquals("staging", page.selectFirst(".crud-env").text());
        assertEquals(List.of("Agents", "Labels", "Tickets", "Log entries"), page.select(".crud-card-label").eachText());
        assertEquals(List.of("3", "3", "6", "0"), page.select(".crud-card-count").eachText());
        // what's only set up once in a while is grouped at the end of the menu
        assertEquals(List.of("Overview", "Tickets", "Log entries", "Agents", "Labels"), page.select("nav.crud-menu a").eachText());
        assertEquals("Setup", page.selectFirst(".crud-menu-group-label").text());
        assertEquals(List.of("Agents", "Labels"), page.select(".crud-menu-group a").eachText());
        assertEquals(List.of("Intranet"), page.select("nav.crud-links a").eachText());
    }

    @Test
    void theTicketFormOffersTheRightControlForEveryKindOfValue() {
        var page = admin_.click(admin_.open("/helpdesk/tickets"), "Add Ticket");
        assertEquals(List.of("Request", "Handling", "Outcome"), page.select("fieldset.crud-section > legend").eachText());

        // an enum offers its constants, and one that has to be set offers nothing else
        assertEquals(List.of("Low", "Normal", "High", "Urgent"), page.select("#crud-priority option").eachText());
        assertEquals("NORMAL", page.selectFirst("#crud-priority option[selected]").val());
        // a list that may stay empty says so first
        assertEquals(List.of("None", "hardware", "software", "access", "other"), page.select("#crud-category option").eachText());
        // a boolean that may be unknown has three answers, the other one is a checkbox
        assertEquals(List.of("None", "Yes", "No"), page.select("#crud-confirmed option").eachText());
        assertEquals("checkbox", page.getElementById("crud-billable").attr("type"));
        assertEquals("date", page.getElementById("crud-due").attr("type"));
        assertEquals("email", page.getElementById("crud-requester").attr("type"));
        assertEquals("number", page.getElementById("crud-hours").attr("type"));
        // hours are kept with two decimals, at most 100
        assertEquals("0.01", page.getElementById("crud-hours").attr("step"));
        assertEquals("0", page.getElementById("crud-hours").attr("min"));
        assertEquals("100", page.getElementById("crud-hours").attr("max"));
        assertEquals("textarea", page.getElementById("crud-internalNotes").tagName());
        // what the helpdesk decides itself isn't asked
        assertNull(page.getElementById("crud-status"));
        assertNull(page.getElementById("crud-openedAt"));

        assertEquals("Internal Notes", page.selectFirst("label[for=crud-internalNotes]").text());
        assertEquals("The requester never sees these.", page.getElementById("crud-internalNotes-help").text());
        assertFormIsLabelled(page);
    }

    @Test
    void aTicketIsOpenedAfterItsMistakesAreCorrected() {
        var page = admin_.open("/helpdesk/tickets/add");
        page = admin_.submit(page, "form.crud-form",
            "reference", "HD-1", "requester", "kim", "due", "12/12/2026", "assigneeId", "42", "hours", "250");
        var errors = errors(page);
        assertEquals(7, errors.size(), errors.toString());
        assertTrue(errors.containsAll(List.of("Reference isn't written the way it has to be.", "Subject is required.",
            "Requester has to be an email address.", "Due has to be a date.", "Assignee has to be chosen.",
            "Hours has to be between 0.00 and 100.00.", "Description is required.")), errors.toString());
        // each mistake is also said at its field, and leads there from the list
        assertEquals("Assignee has to be chosen.", page.getElementById("crud-assigneeId-error").text());
        assertEquals("#crud-assigneeId", page.selectFirst(".crud-errors a:contains(Assignee)").attr("href"));
        assertEquals("crud-assigneeId-help crud-assigneeId-error", page.getElementById("crud-assigneeId").attr("aria-describedby"));
        assertEquals("12/12/2026", page.getElementById("crud-due").val());
        assertFormIsLabelled(page);

        // everything is valid now, except that a rule of the helpdesk refuses it
        page = admin_.submit(page, "form.crud-form",
            "reference", "HD-0107", "subject", "Badge reader beeps twice", "requester", "kim@example.com",
            "due", "2020-01-01", "assigneeId", "2", "hours", "", "description", "It beeps twice and stays red.",
            "priority", "HIGH", "confirmed", "false");
        assertEquals(List.of("A new ticket can't be due in the past."), errors(page));
        assertEquals("HIGH", page.selectFirst("#crud-priority option[selected]").val());
        assertEquals("No", page.selectFirst("#crud-confirmed option[selected]").text());
        assertEquals(6, helpdesk_.tickets.count());

        page = admin_.submit(page, "form.crud-form", "due", LocalDate.now().plusDays(3).toString());
        assertEquals("Ticket \"HD-0107\" has been added.", flash(page));

        var ticket = helpdesk_.tickets.restore(7);
        assertEquals(Priority.HIGH, ticket.getPriority());
        assertEquals(Boolean.FALSE, ticket.getConfirmed());
        assertEquals("open", ticket.getStatus());
        assertNotNull(ticket.getOpenedAt());
        assertEquals(LocalDate.now().plusDays(3), ticket.getDue());
        assertEquals(List.of("HD-0107 opened by kim@example.com"), logged());

        // the seventh ticket is on the second page of five, where the
        // addition lands
        assertEquals("2", page.selectFirst(".crud-page-current").text());
        var row = row(page, "HD-0107");
        assertEquals("Ben Visser", row.selectFirst(".crud-col-assigneeId").text());
        assertEquals("high", row.selectFirst(".crud-badge-HIGH").text());
    }

    @Test
    void aReferenceIsOnlyTakenBySomebodyElse() {
        var page = admin_.submit(admin_.open("/helpdesk/tickets/edit/1"), "form.crud-form", "reference", "HD-0102");
        assertEquals(List.of("Reference is already taken."), errors(page));

        // while a ticket keeps its own
        page = admin_.submit(page, "form.crud-form", "reference", "HD-0101", "subject", "Laptop charges again");
        assertEquals("Ticket \"HD-0101\" has been updated.", flash(page));
        assertEquals("Laptop charges again", helpdesk_.tickets.restore(1).getSubject());
    }

    @Test
    void anAnswerThatMayBeUnknownGoesBackToUnknown() {
        var page = admin_.submit(admin_.open("/helpdesk/tickets/edit/1"), "form.crud-form", "confirmed", "true");
        assertEquals(Boolean.TRUE, helpdesk_.tickets.restore(1).getConfirmed());

        page = admin_.open("/helpdesk/tickets/edit/1");
        assertEquals("Yes", page.selectFirst("#crud-confirmed option[selected]").text());
        admin_.submit(page, "form.crud-form", "confirmed", "", "category", "");
        var stored = helpdesk_.tickets.restore(1);
        assertNull(stored.getConfirmed());
        assertNull(stored.getCategory());
    }

    @Test
    void theRulesOfTheHelpdeskRefuseAnEditInTheOrderTheyWereGiven() {
        var page = admin_.submit(admin_.open("/helpdesk/tickets/edit/4"), "form.crud-form",
            "priority", "URGENT", "billable", "true");
        assertEquals(List.of("An urgent ticket needs an assignee."), errors(page));

        page = admin_.submit(page, "form.crud-form", "assigneeId", "3");
        assertEquals(List.of("A billable ticket needs its hours."), errors(page));
        assertEquals(Priority.LOW, helpdesk_.tickets.restore(4).getPriority());

        page = admin_.submit(page, "form.crud-form", "hours", "0.75");
        assertEquals("Ticket \"HD-0104\" has been updated.", flash(page));

        assertEquals("0.75", helpdesk_.tickets.restore(4).getHours().toString());
        assertEquals("Chloé Martin", row(page, "HD-0104").selectFirst(".crud-col-assigneeId").text());
        assertEquals(List.of("HD-0104 edited"), logged());
        // a new ticket is held to the same rules
        page = admin_.submit(admin_.open("/helpdesk/tickets/add"), "form.crud-form",
            "reference", "HD-0300", "subject", "Server room is warm", "requester", "kim@example.com",
            "description", "It's 30 degrees.", "priority", "URGENT");
        assertEquals(List.of("An urgent ticket needs an assignee."), errors(page));
        page = admin_.submit(page, "form.crud-form", "assigneeId", "1", "billable", "true");
        assertEquals(List.of("A billable ticket needs its hours."), errors(page));
        assertEquals(6, helpdesk_.tickets.count());
    }

    @Test
    void aTicketWaitsClosesAndReopens() {
        var page = admin_.open("/helpdesk/tickets");
        assertEquals(List.of("Edit", "History", "Wait for requester", "Close"), offered(row(page, "HD-0101")));
        assertEquals(List.of("Edit", "History", "Close", "Reopen"), offered(row(page, "HD-0102")));
        assertEquals(List.of("Edit", "History", "Reopen", "Delete"), offered(row(page, "HD-0105")));

        page = admin_.press(row(page, "HD-0101"), "Wait for requester");
        assertEquals("Ticket HD-0101 is waiting.", flash(page));
        // changing the status keeps the labels
        assertEquals("on site", row(page, "HD-0101").selectFirst("td.crud-col-labels").text());
        assertEquals("good", flashKind(page));

        page = admin_.press(row(page, "HD-0101"), "Close");
        assertEquals("Close: Ticket \"HD-0101\"", page.selectFirst("h1").text());
        assertEquals("waiting", helpdesk_.tickets.restore(1).getStatus());
        page = admin_.submit(page, "form.crud-form");
        assertEquals("Ticket HD-0101 is closed.", flash(page));
        assertEquals("crud-row-1", admin_.targetRow(page).id());

        page = admin_.press(row(page, "HD-0101"), "Reopen");
        assertEquals("Ticket HD-0101 is open.", flash(page));
        assertEquals(List.of("HD-0101 waiting", "HD-0101 closed", "HD-0101 open"), logged());
    }

    @Test
    void deletingTheLastTicketOfAPageFallsBackToThePageBefore() {
        var page = admin_.click(admin_.open("/helpdesk/tickets"), "2");
        assertEquals(List.of("HD-0106"), column(page, "reference"));

        page = admin_.submit(admin_.press(row(page, "HD-0106"), "Delete"), "form.crud-form");
        assertEquals("Ticket \"HD-0106\" has been deleted.", flash(page));
        assertEquals("Tickets: 5", page.selectFirst(".crud-count").text());
        assertEquals(5, page.select("tbody tr").size());
        assertTrue(page.select("nav.crud-pages").isEmpty());
        assertEquals(List.of("HD-0106 deleted"), logged());
    }

    @Test
    void aTicketIsLabelledFromEitherSide() {
        var page = admin_.open("/helpdesk/tickets");
        assertEquals(List.of("on site", "network", "", "accounts", "on site"),
            page.select("td.crud-col-labels").stream().map(cell -> cell.text()).toList());
        // narrower screens leave the labels out first
        assertTrue(page.selectFirst("th.crud-col-labels").hasClass("crud-secondary"));

        page = admin_.press(row(page, "HD-0102"), "Edit");
        // when the ticket came in is shown above the form, and isn't changed
        assertNotNull(page.selectFirst("dl.crud-details dd.crud-col-openedAt"));
        assertNull(page.selectFirst("[name=openedAt]"));
        assertEquals(List.of("accounts", "network", "on site"), page.select("fieldset.crud-field-labels label.crud-pick").eachText());
        page.selectFirst("fieldset.crud-field-labels label.crud-pick:contains(on site) input").attr("checked", true);
        page = admin_.submit(page, "form.crud-form");
        assertEquals("network, on site", row(page, "HD-0102").selectFirst("td.crud-col-labels").text());

        // the label ticks the tickets it's on
        page = admin_.press(row(admin_.open("/helpdesk/labels"), "on site"), "Edit");
        assertEquals(List.of("HD-0101", "HD-0102", "HD-0105"), page.select("fieldset.crud-field-tickets label.crud-pick:has(input[checked])").eachText());
        page.selectFirst("fieldset.crud-field-tickets label.crud-pick:contains(HD-0101) input").removeAttr("checked");
        admin_.submit(page, "form.crud-form");
        assertEquals("", row(admin_.open("/helpdesk/tickets"), "HD-0101").selectFirst("td.crud-col-labels").text());
    }

    @Test
    void theSearchAlsoReadsWhatTheRequesterWrote() {
        // no listed column says "wrote", only the descriptions do
        var page = admin_.submit(admin_.open("/helpdesk/tickets"), "form.crud-search", "crudSearch", "wrote about 'password");
        assertEquals("Tickets matching 'wrote about 'password': 1", page.selectFirst(".crud-count").text());
        assertEquals(List.of("Password reset"), column(page, "subject"));
    }

    @Test
    void theNewestLogEntryComesFirst() {
        for (var minute = 0; minute < 2; minute++) {
            var event = new TicketEvent();
            event.setTicketId(1);
            event.setReference("HD-0101");
            event.setHappened(new java.util.Date(1798761600000L + minute * 60_000L));
            event.setWhat(0 == minute ? "first" : "second");
            helpdesk_.log.save(event);
        }
        assertEquals(List.of("second", "first"), column(admin_.open("/helpdesk/log"), "what"));
    }

    @Test
    void ticketsAreFoundByWhatTheirTextColumnsHold() {
        var page = admin_.submit(admin_.open("/helpdesk/tickets"), "form.crud-search", "crudSearch", "hd-0103");
        assertEquals(List.of("Invoice tool shows 50% VAT"), column(page, "subject"));

        // a percent sign is what was typed, not a wildcard
        page = admin_.submit(page, "form.crud-search", "crudSearch", "50%");
        assertEquals("Tickets matching '50%': 1", page.selectFirst(".crud-count").text());
        page = admin_.submit(page, "form.crud-search", "crudSearch", "5%V");
        assertEquals("Nothing matches '5%V'.", page.selectFirst(".crud-empty p").text());

        page = admin_.open("/helpdesk/tickets?crudSort=due&crudDir=desc");
        assertEquals("HD-0106", column(page, "reference").get(0));
        assertEquals("descending", page.selectFirst("th.crud-col-due").attr("aria-sort"));
        // a sort that the table doesn't show is ignored instead of failing
        page = admin_.open("/helpdesk/tickets?crudSort=internalNotes");
        assertEquals("HD-0101", column(page, "reference").get(0));
    }

    @Test
    void anAgentWithTicketsStays() {
        var page = admin_.open("/helpdesk/agents");
        assertEquals("mailto:ada@example.com", row(page, "Ada Okafor").selectFirst(".crud-cell-html a").attr("href"));
        // the buttons of a row name it for somebody who can't see which row they're in
        assertEquals("Edit Ada Okafor", row(page, "Ada Okafor").selectFirst("a.crud-button").attr("aria-label"));

        page = admin_.submit(admin_.press(row(page, "Ada Okafor"), "Delete"), "form.crud-form");
        assertEquals("Ada Okafor still has 2 tickets.", flash(page));
        assertEquals("warn", flashKind(page));

        // one ticket is counted as one
        var ticket = helpdesk_.tickets.restore(4);
        ticket.setAssigneeId(3);
        helpdesk_.tickets.save(ticket);
        page = admin_.submit(admin_.press(row(page, "Chloé Martin"), "Delete"), "form.crud-form");
        assertEquals("Chloé Martin still has a ticket.", flash(page));
        ticket.setAssigneeId(null);
        helpdesk_.tickets.save(ticket);

        page = admin_.submit(admin_.press(row(page, "Chloé Martin"), "Delete"), "form.crud-form");
        assertEquals("Agent \"Chloé Martin\" has been deleted.", flash(page));
        assertEquals(2, helpdesk_.agents.count());
    }

    @Test
    void anAgentHasAnAddressOfTheirOwnAndAnExtensionOfThreeDigits() {
        var page = admin_.click(admin_.open("/helpdesk/agents"), "Add Agent");
        assertEquals(List.of("first line", "second line", "field"), page.select("#crud-team option").eachText());
        page = admin_.submit(page, "form.crud-form", "name", "Dev Patel", "email", "ada@example.com", "extension", "99");
        var errors = errors(page);
        assertEquals(2, errors.size(), errors.toString());
        assertTrue(errors.containsAll(List.of("Email is already taken.", "Extension has to be between 100 and 999.")), errors.toString());

        page = admin_.submit(page, "form.crud-form", "email", "dev@example.com", "extension", "");
        assertEquals("Agent \"Dev Patel\" has been added.", flash(page));
        assertNull(helpdesk_.agents.restore(4).getExtension());
        assertEquals("", row(page, "Dev Patel").selectFirst(".crud-col-extension").text());
    }

    @Test
    void theLogIsOnlyRead() {
        admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0101"), "Wait for requester");

        var page = admin_.open("/helpdesk/log");
        assertEquals("Log entries · Helpdesk", page.title());
        assertEquals("Log entries: 1", page.selectFirst(".crud-count").text());
        assertEquals(List.of("waiting"), column(page, "what"));
        // nothing of it can be changed
        assertEquals(List.of(), offered(page.selectFirst("tbody tr")));
        assertNull(page.selectFirst(".crud-toolbar .crud-primary"));

        // and typing the addresses doesn't get round that
        page = admin_.open("/helpdesk/log/delete/1");
        assertEquals("Log entry \"HD-0101\" can't be deleted.", flash(page));
        page = admin_.open("/helpdesk/log/edit/1");
        assertEquals("Log entry \"HD-0101\" can't be edited.", flash(page));
        page = admin_.open("/helpdesk/log/add");
        assertEquals("Log entries can't be added.", flash(page));
        // nor posting to them, with a valid token
        var form = admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0101"), "Edit");
        admin_.submitTo(form, "form.crud-form", "/helpdesk/log/delete/1");
        admin_.submitTo(form, "form.crud-form", "/helpdesk/log/edit/1", "what", "never happened");
        admin_.submitTo(form, "form.crud-form", "/helpdesk/log/add", "reference", "HD-0101", "what", "made up");
        assertEquals(List.of("HD-0101 waiting"), logged());
    }

    @Test
    void aTicketShowsItsHistory() {
        var page = admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0101"), "History");
        assertEquals("History of HD-0101", page.selectFirst("h1").text());
        assertEquals("Nothing has happened to this ticket yet.", page.selectFirst(".crud-custom").text());

        admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0101"), "Wait for requester");
        admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0102"), "Reopen");
        page = admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0101"), "History");
        // only what happened to this one
        assertEquals(List.of("waiting"), page.select(".helpdesk-history li").eachText());

        // and it stays with the ticket when its reference is changed
        admin_.submit(admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0101"), "Edit"), "form.crud-form", "reference", "HD-0999");
        page = admin_.press(row(admin_.open("/helpdesk/tickets"), "HD-0999"), "History");
        assertEquals(List.of("waiting", "edited"), page.select(".helpdesk-history li").eachText());
    }
}
