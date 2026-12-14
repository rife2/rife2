/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import rife.crud.CrudAdmin;
import rife.crud.CrudCell;
import rife.database.Datasource;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.Router;
import rife.engine.Server;
import rife.engine.Site;
import rife.engine.elements.CsrfProtected;
import rife.examples.crud.models.Attendee;
import rife.examples.crud.models.Meetup;
import rife.examples.crud.models.Talk;
import rife.examples.crud.models.TicketKind;
import rife.resources.ResourceFinderClasspath;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Map;

/**
 * Meetups with their programme and their registrations, which is three
 * entities that refer to each other: a talk and an attendee each belong to
 * one meetup, and the talks of a meetup are a list of their own that is
 * arranged by hand.
 */
public class CrudMeetups extends Site {
    public final Datasource datasource;
    public final GenericQueryManager<Meetup> meetups;
    public final GenericQueryManager<Talk> talks;
    public final GenericQueryManager<Attendee> attendees;

    public CrudAdmin admin;

    public CrudMeetups() {
        this(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_meetups;DB_CLOSE_DELAY=-1", "sa", "", 5));
    }

    public CrudMeetups(Datasource datasource) {
        this.datasource = datasource;
        meetups = GenericQueryManagerFactory.instance(datasource, Meetup.class);
        talks = GenericQueryManagerFactory.instance(datasource, Talk.class);
        attendees = GenericQueryManagerFactory.instance(datasource, Attendee.class);
    }

    public void setup() {
        var style = get("/meetups-style", c -> {
            c.setContentType("text/css");
            c.print(ResourceFinderClasspath.instance().getContent("crud/meetups.css"));
        });

        admin = new CrudAdmin(datasource)
            .title("Meetups")
            .head(c -> "<link rel=\"stylesheet\" href=\"" + c.urlFor(style) + "\">")
            // the meetups are registered first, since the tables of the
            // others refer to theirs
            .entity(Meetup.class, e -> e
                .slug("meetups")
                .help("capacity", "How many people fit in the room."))
            .entity(Talk.class, e -> e
                .slug("talks")
                .pageSize(10)
                .help("meetupId", "The number of the meetup. A talk stays with the meetup that it was added to.")
                .help("minutes", "Between 5 and 90.")
                .column("meetupId", (c, talk, value) -> CrudCell.text(meetupName(talk.getMeetupId(), value))))
            .entity(Attendee.class, e -> e
                .slug("attendees")
                .pageSize(5)
                .help("meetupId", "The number of the meetup that they're coming to.")
                .column("meetupId", (c, attendee, value) -> CrudCell.text(meetupName(attendee.getMeetupId(), value)))
                .valueLabels("ticket", Map.of("REGULAR", "Regular", "STUDENT", "Student", "SPEAKER", "Speaker"))
                .column("ticket", (c, attendee, value) -> TicketKind.REGULAR == attendee.getTicket()
                    ? CrudCell.text("regular") : CrudCell.badge(value.toLowerCase(), attendee.getTicket().name()))
                // somebody joins a meetup when they're added, and when an edit
                // moves them to another one
                .beforeAdd((c, attendee) -> joining(attendee))
                .beforeUpdate((c, attendee) ->
                    java.util.Objects.equals(attendee.getMeetupId(), attendees.restore(attendee.getId()).getMeetupId()) ? null : joining(attendee))
                .deletable((c, attendee) -> !attendee.isCheckedIn())
                .action("checkin", "Check in", (c, attendee) -> {
                    attendee.setCheckedIn(true);
                    attendees.save(attendee);
                    return attendee.getName() + " is in.";
                }, a -> a.visibleWhen((c, attendee) -> attendee.isPaid() && !attendee.isCheckedIn()))
                .action("checkout", "Undo check-in", (c, attendee) -> {
                    attendee.setCheckedIn(false);
                    attendees.save(attendee);
                    return attendee.getName() + " isn't checked in anymore.";
                }, a -> a.visibleWhen((c, attendee) -> attendee.isCheckedIn()).confirm()));

        group("/meetups", new Router() {
            public void setup() {
                before(new CsrfProtected());
                group(admin);
            }
        });
    }

    private String meetupName(Integer id, String fallback) {
        var meetup = id == null ? null : meetups.restore(id);
        return meetup == null ? fallback : meetup.getName();
    }

    public void seed() {
        var winter = meetups.save(meetup("Winter Meetup", "The Old Customs House", LocalDateTime.of(2027, 1, 21, 18, 30), 3, true));
        var spring = meetups.save(meetup("Spring Meetup", "Library, room B", LocalDateTime.of(2027, 4, 15, 19, 0), 40, false));

        talks.save(talk(winter, 0, "Hypermedia in 2027", "Noor", 30));
        talks.save(talk(winter, 1, "Lightning talks", "Everybody", 20));
        talks.save(talk(winter, 2, "Continuations, slowly", "Geert", 45));
        talks.save(talk(spring, 0, "Templates without logic", "Imani", 30));
        talks.save(talk(spring, 1, "Migrations that survive", "Pavel", 30));

        attendees.save(attendee(winter, "Noor Haddad", "noor@example.com", TicketKind.SPEAKER, true));
        attendees.save(attendee(winter, "Tom Berg", "tom@example.com", TicketKind.REGULAR, false));
        attendees.save(attendee(spring, "Imani Okoro", "imani@example.com", TicketKind.SPEAKER, true));
        attendees.save(attendee(spring, "Tom Berg", "tom@example.com", TicketKind.STUDENT, true));
    }

    private static Meetup meetup(String name, String venue, LocalDateTime startsAt, int capacity, boolean open) {
        var meetup = new Meetup();
        meetup.setName(name);
        meetup.setVenue(venue);
        meetup.setStartsAt(Date.from(startsAt.atZone(ZoneId.systemDefault()).toInstant()));
        meetup.setCapacity(capacity);
        meetup.setOpen(open);
        return meetup;
    }

    private static Talk talk(int meetup, int ordinal, String title, String speaker, int minutes) {
        var talk = new Talk();
        talk.setMeetupId(meetup);
        talk.setOrdinal(ordinal);
        talk.setTitle(title);
        talk.setSpeaker(speaker);
        talk.setMinutes(minutes);
        return talk;
    }

    private static Attendee attendee(int meetup, String name, String email, TicketKind ticket, boolean paid) {
        var attendee = new Attendee();
        attendee.setMeetupId(meetup);
        attendee.setName(name);
        attendee.setEmail(email);
        attendee.setTicket(ticket);
        attendee.setPaid(paid);
        return attendee;
    }

    public static void main(String[] args) {
        var site = new CrudMeetups();
        new Server().start(site);
        site.admin.install();
        site.seed();
    }

    private String joining(Attendee attendee) {
        var meetup = meetups.restore(attendee.getMeetupId());
        if (!meetup.isOpen()) {
            return "The registration for " + meetup.getName() + " is closed.";
        }
        var registered = attendees.count(attendees.getCountQuery().where("meetupId", "=", meetup.getId()));
        if (registered >= meetup.getCapacity()) {
            return meetup.getName() + " is full, all " + meetup.getCapacity() + " places are taken.";
        }
        return null;
    }
}
