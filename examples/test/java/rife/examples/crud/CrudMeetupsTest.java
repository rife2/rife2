/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.database.Datasource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static rife.examples.crud.Administrator.*;

class CrudMeetupsTest {
    private CrudMeetups site_;
    private Administrator admin_;

    @BeforeEach
    void setup() {
        site_ = new CrudMeetups(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_meetups_test;DB_CLOSE_DELAY=-1", "sa", "", 5));
        admin_ = new Administrator(site_);
        site_.admin.install();
        site_.seed();
    }

    @AfterEach
    void tearDown() {
        site_.admin.remove();
    }

    @Test
    void theOverviewCountsWhatBelongsTogether() {
        var page = admin_.open("/meetups/");
        assertEquals("Overview · Meetups", page.title());
        assertEquals(List.of("Meetups", "Talks", "Attendees"), page.select(".crud-card-label").eachText());
        assertEquals(List.of("2", "5", "4"), page.select(".crud-card-count").eachText());
        // without an environment there's nothing in its place
        assertNull(page.selectFirst(".crud-env"));
    }

    @Test
    void aMeetupIsPlannedWithADateAndATime() {
        var page = admin_.click(admin_.open("/meetups/meetups"), "Add Meetup");
        assertEquals("datetime-local", page.getElementById("crud-startsAt").attr("type"));
        assertEquals("Registration open", page.selectFirst("label[for=crud-open]").text());
        assertEquals("20", page.getElementById("crud-capacity").val());
        assertFormIsLabelled(page);

        page = admin_.submit(page, "form.crud-form",
            "name", "Winter Meetup", "venue", "", "startsAt", "next week", "capacity", "0");
        var errors = errors(page);
        assertEquals(4, errors.size(), errors.toString());
        assertTrue(errors.containsAll(List.of("Name is already taken.", "Venue is required.", "Starts At has to be a date and time.", "Capacity has to be at least 1.")), errors.toString());

        page = admin_.submit(page, "form.crud-form",
            "name", "Summer Meetup", "venue", "The pier", "startsAt", "2027-07-08T17:45", "capacity", "120");
        assertEquals("Meetup \"Summer Meetup\" has been added.", flash(page));
        var row = row(page, "Summer Meetup");
        assertEquals("2027-07-08T17:45", row.selectFirst(".crud-col-startsAt").text());
        assertEquals("Yes", row.selectFirst(".crud-col-open .crud-bool-yes").text());
        assertEquals("120", row.selectFirst("td.crud-type-number").text());
    }

    @Test
    void theTalksOfEveryMeetupAreAListOfTheirOwn() {
        var page = admin_.open("/meetups/talks");
        assertEquals(List.of("Winter Meetup", "Winter Meetup", "Winter Meetup", "Spring Meetup", "Spring Meetup"), column(page, "meetupId"));
        assertEquals(List.of("Hypermedia in 2027", "Lightning talks", "Continuations, slowly", "Templates without logic", "Migrations that survive"), column(page, "title"));

        // the last talk of one meetup doesn't move into the next one, and
        // the first of the next doesn't move into the one before
        var last_of_winter = page.getElementById("crud-row-3");
        assertEquals(1, last_of_winter.select("td.crud-move button").size());
        assertEquals("Move Continuations, slowly up", last_of_winter.selectFirst("td.crud-move button").attr("title"));
        var first_of_spring = page.getElementById("crud-row-4");
        assertEquals(1, first_of_spring.select("td.crud-move button").size());
        assertEquals("Move Templates without logic down", first_of_spring.selectFirst("td.crud-move button").attr("aria-label"));

        page = admin_.press(last_of_winter, "Move Continuations, slowly up");
        assertEquals(List.of("Hypermedia in 2027", "Continuations, slowly", "Lightning talks", "Templates without logic", "Migrations that survive"), column(page, "title"));
        assertEquals("crud-row-3", admin_.targetRow(page).id());

        page = admin_.press(page.getElementById("crud-row-4"), "Move Templates without logic down");
        assertEquals(List.of("Hypermedia in 2027", "Continuations, slowly", "Lightning talks", "Migrations that survive", "Templates without logic"), column(page, "title"));
    }

    @Test
    void aNewTalkGoesLastInItsOwnMeetup() {
        var page = admin_.click(admin_.open("/meetups/talks"), "Add Talk");
        assertEquals("A talk stays with the meetup that it was added to.", page.getElementById("crud-meetupId-help").text());
        assertEquals("30", page.getElementById("crud-minutes").val());

        page = admin_.submit(page, "form.crud-form", "meetupId", "7", "title", "Closing words", "speaker", "Geert", "minutes", "120");
        var errors = errors(page);
        assertEquals(2, errors.size(), errors.toString());
        assertTrue(errors.containsAll(List.of("Meetup has to be chosen.", "Minutes has to be between 5 and 90.")), errors.toString());

        page = admin_.submit(page, "form.crud-form", "meetupId", "1", "minutes", "10");
        assertEquals("Talk \"Closing words\" has been added.", flash(page));
        assertEquals(List.of("Hypermedia in 2027", "Lightning talks", "Continuations, slowly", "Closing words", "Templates without logic", "Migrations that survive"), column(page, "title"));

        // once it's there, the meetup that it belongs to isn't a field anymore
        page = admin_.press(row(page, "Winter Meetup"), "Edit");
        assertNull(page.getElementById("crud-meetupId"));
        assertNotNull(page.getElementById("crud-title"));

        // and removing one from the middle lets the others close the gap
        page = admin_.submit(admin_.open("/meetups/talks/delete/2"), "form.crud-form");
        assertEquals("Talk \"Lightning talks\" has been deleted.", flash(page));
        page = admin_.press(row(page, "Winter Meetup"), "Move Hypermedia in 2027 down");
        assertEquals(List.of("Continuations, slowly", "Hypermedia in 2027", "Closing words"), column(page, "title").subList(0, 3));
    }

    @Test
    void registeringStopsWhenAMeetupIsFullOrClosed() {
        var page = admin_.click(admin_.open("/meetups/attendees"), "Add Attendee");
        // the tickets show their labels
        assertEquals(List.of("Regular", "Student", "Speaker"), page.select("#crud-ticket option").eachText());
        // whether somebody showed up isn't entered, it's done with an action
        assertNull(page.getElementById("crud-checkedIn"));

        page = admin_.submit(page, "form.crud-form",
            "name", "Sam Lind", "email", "sam@example.com", "meetupId", "2", "ticket", "STUDENT");
        assertEquals(List.of("The registration for Spring Meetup is closed."), errors(page));
        assertEquals("STUDENT", page.selectFirst("#crud-ticket option[selected]").val());

        page = admin_.submit(page, "form.crud-form", "meetupId", "1");
        assertEquals("Attendee \"Sam Lind\" has been added.", flash(page));
        var row = row(page, "Sam Lind");
        assertEquals("Winter Meetup", row.selectFirst(".crud-col-meetupId").text());
        assertEquals("student", row.selectFirst(".crud-badge-STUDENT").text());

        // that was the third of three places
        page = admin_.submit(admin_.open("/meetups/attendees/add"), "form.crud-form",
            "name", "Late Larry", "email", "larry@example.com", "meetupId", "1");
        assertEquals(List.of("Winter Meetup is full, all 3 places are taken."), errors(page));
        assertEquals(5, site_.attendees.count());

        // an edit that moves somebody to another meetup is held to the same rules
        var attendees = admin_.open("/meetups/attendees");
        page = admin_.submit(admin_.press(row(attendees, "Noor Haddad"), "Edit"), "form.crud-form", "meetupId", "2");
        assertEquals(List.of("The registration for Spring Meetup is closed."), errors(page));
        page = admin_.submit(admin_.press(row(attendees, "Imani Okoro"), "Edit"), "form.crud-form", "meetupId", "1");
        assertEquals(List.of("Winter Meetup is full, all 3 places are taken."), errors(page));
        // while one that stays with its meetup isn't
        page = admin_.submit(admin_.press(row(attendees, "Sam Lind"), "Edit"), "form.crud-form", "name", "Sam Lindqvist");
        assertEquals("Attendee \"Sam Lindqvist\" has been updated.", flash(page));
    }

    @Test
    void somebodyRegistersForAMeetupOnlyOnce() {
        // the same address for another meetup is fine, which the seeded Tom shows
        var page = admin_.submit(admin_.open("/meetups/attendees/add"), "form.crud-form",
            "name", "Tom B.", "email", "tom@example.com", "meetupId", "1");
        // the two are only unique together, which is one mistake
        assertEquals(List.of("Meetup and Email are already taken together."), errors(page));
        assertEquals(4, site_.attendees.count());
    }

    @Test
    void checkingInNeedsAPaidTicketAndUndoingItAsksFirst() {
        var page = admin_.open("/meetups/attendees");
        assertEquals(List.of("Edit", "Check in", "Delete"), offered(row(page, "Noor Haddad")));
        assertEquals(List.of("Edit", "Delete"), offered(row(page, "Tom Berg")));

        page = admin_.press(row(page, "Noor Haddad"), "Check in");
        assertEquals("Noor Haddad is in.", flash(page));
        var row = row(page, "Noor Haddad");
        assertEquals("Yes", row.selectFirst(".crud-col-checkedIn").text());
        // who is in can't be deleted anymore
        assertEquals(List.of("Edit", "Undo check-in"), offered(row));
        assertEquals("Attendee \"Noor Haddad\" can't be deleted.", flash(admin_.open("/meetups/attendees/delete/1")));

        // an edit keeps what its form doesn't show
        admin_.submit(admin_.press(row(admin_.open("/meetups/attendees"), "Noor Haddad"), "Edit"), "form.crud-form", "name", "Noor El-Haddad");
        assertTrue(site_.attendees.restore(1).isCheckedIn());

        page = admin_.press(row(admin_.open("/meetups/attendees"), "Noor El-Haddad"), "Undo check-in");
        assertEquals("Undo check-in: Attendee \"Noor El-Haddad\" · Meetups", page.title());
        assertEquals("Yes", page.selectFirst("dd.crud-col-checkedIn").text());
        assertTrue(site_.attendees.restore(1).isCheckedIn());
        page = admin_.submit(page, "form.crud-form");
        assertEquals("Noor El-Haddad isn't checked in anymore.", flash(page));
        assertFalse(site_.attendees.restore(1).isCheckedIn());
    }

    @Test
    void aMeetupThatPeopleRegisteredForIsKeptByTheDatabase() {
        var page = admin_.submit(admin_.press(row(admin_.open("/meetups/meetups"), "Winter Meetup"), "Delete"), "form.crud-form");
        assertEquals("Meetup \"Winter Meetup\" can't be deleted, since a constraint in the database doesn't allow it.", flash(page));
        assertEquals("error", flashKind(page));
        assertEquals("alert", page.selectFirst("p.crud-flash").attr("role"));
        assertEquals(2, site_.meetups.count());
    }

    @Test
    void attendeesAreSearchedByNameAndAddressAndSortedByTicket() {
        var page = admin_.submit(admin_.open("/meetups/attendees"), "form.crud-search", "crudSearch", "tom@");
        assertEquals("Attendees matching 'tom@': 2", page.selectFirst(".crud-count").text());
        assertEquals(List.of("Winter Meetup", "Spring Meetup"), column(page, "meetupId"));
        // the meetup is shown by its name and stored by its number, so it
        // isn't sorted on
        assertNull(page.selectFirst("th.crud-col-meetupId a"));

        page = admin_.open(page.selectFirst("th.crud-col-ticket a").attr("href"));
        page = admin_.open(page.selectFirst("th.crud-col-ticket a").attr("href"));
        assertEquals(List.of("Spring Meetup", "Winter Meetup"), column(page, "meetupId"));
        assertEquals("tom@", page.selectFirst("input[name=crudSearch]").val());
        assertEquals("desc", page.selectFirst("form.crud-search input[name=crudDir]").val());
    }
}
