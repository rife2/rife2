/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import rife.crud.CrudAction;
import rife.crud.CrudAdmin;
import rife.crud.CrudCell;
import rife.crud.CrudEntityOptions;
import rife.database.Datasource;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.Context;
import rife.engine.Router;
import rife.engine.Server;
import rife.engine.Site;
import rife.engine.elements.CsrfProtected;
import rife.examples.crud.models.Agent;
import rife.examples.crud.models.Label;
import rife.examples.crud.models.Priority;
import rife.examples.crud.models.Ticket;
import rife.examples.crud.models.TicketEvent;
import rife.resources.ResourceFinderClasspath;
import rife.template.Template;
import rife.tools.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * An internal helpdesk: tickets with the fields that a real form ends up
 * with, the agents that they're assigned to, the labels that they're
 * sorted under, and a log that the helpdesk writes by itself.
 * <p>The options of the tickets are a class of their own, which is how an
 * administration stays readable once its rules grow.
 */
public class CrudHelpdesk extends Site {
    public final Datasource datasource;
    public final GenericQueryManager<Ticket> tickets;
    public final GenericQueryManager<Agent> agents;
    public final GenericQueryManager<TicketEvent> log;
    public final GenericQueryManager<Label> labels;

    public CrudAdmin admin;

    public CrudHelpdesk() {
        this(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_helpdesk;DB_CLOSE_DELAY=-1", "sa", "", 5));
    }

    public CrudHelpdesk(Datasource datasource) {
        this.datasource = datasource;
        tickets = GenericQueryManagerFactory.instance(datasource, Ticket.class);
        agents = GenericQueryManagerFactory.instance(datasource, Agent.class);
        log = GenericQueryManagerFactory.instance(datasource, TicketEvent.class);
        labels = GenericQueryManagerFactory.instance(datasource, Label.class);
    }

    public void setup() {
        var style = get("/helpdesk-style", c -> {
            c.setContentType("text/css");
            c.print(ResourceFinderClasspath.instance().getContent("crud/helpdesk.css"));
        });

        admin = new CrudAdmin(datasource)
            .title("Helpdesk")
            .environment("staging")
            .link("Intranet", "https://intranet.example.com")
            .head(c -> "<link rel=\"stylesheet\" href=\"" + c.urlFor(style) + "\">")
            // the agents and the labels come first, since the tickets refer
            // to them
            .entity(Agent.class, e -> e
                .slug("agents")
                .help("extension", "The three digits of the desk phone.")
                .column("email", (c, agent, value) -> CrudCell.html("<a href=\"mailto:" + StringUtils.encodeHtml(value) + "\">" + StringUtils.encodeHtml(value) + "</a>"))
                .beforeDelete((c, agent) -> {
                    var assigned = tickets.count(tickets.getCountQuery().where("assigneeId", "=", agent.getId()));
                    return assigned > 0 ? agent.getName() + " still has " + (assigned == 1 ? "a ticket." : assigned + " tickets.") : null;
                }))
            .entity(Label.class, e -> e
                .slug("labels"))
            .entity(Ticket.class, new TicketOptions())
            .entity(TicketEvent.class, e -> e
                .slug("log")
                .label("Log entry").labelPlural("Log entries")
                .pageSize(10)
                // the helpdesk writes the log by itself, and the newest entry
                // is the one that's looked for
                .readOnly()
                .sortByDescending("happened"))
            .menuGroup("Setup", "agents", "labels");

        group("/helpdesk", new Router() {
            public void setup() {
                before(new CsrfProtected());
                group(admin);
            }
        });
    }

    class TicketOptions extends CrudEntityOptions<Ticket> {
        TicketOptions() {
            slug("tickets");
            pageSize(5);
            // the edit page shows when the ticket came in, which nobody
            // changes, and narrower screens leave out the less important
            // columns
            details("openedAt");
            secondaryColumns("due", "labels");
            // the search also looks through what the requester wrote
            searchAlso("description");

            section("Request", "reference", "subject", "requester", "category", "description");
            section("Handling", "priority", "due", "assigneeId", "labels", "internalNotes");
            section("Outcome", "confirmed", "hours", "billable");

            help("reference", "HD- followed by four digits, as printed on the request form.");
            help("requester", "The email address that the answer goes to.");
            help("assigneeId", "None for a ticket that nobody took yet.");
            help("confirmed", "Whether the requester said that the problem is solved, or None when nobody asked.");
            help("hours", "At most 100, with quarters as .25, .5 and .75.");
            help("internalNotes", "The requester never sees these.");

            valueLabels("priority", Map.of("LOW", "Low", "NORMAL", "Normal", "HIGH", "High", "URGENT", "Urgent"));
            column("priority", (c, ticket, value) -> CrudCell.badge(value.toLowerCase(), ticket.getPriority().name()));
            column("status", (c, ticket, value) -> CrudCell.badge(value, ticket.getStatus()));
            column("assigneeId", (c, ticket, value) -> ticket.getAssigneeId() == null
                ? CrudCell.html("<span class=\"helpdesk-unassigned\">nobody</span>") : null);

            beforeAdd((c, ticket) -> ticket.getDue() != null && ticket.getDue().isBefore(LocalDate.now())
                ? "A new ticket can't be due in the past." : null);
            // what a ticket needs holds for a new one and for one that's edited
            beforeAdd((c, ticket) -> missing(ticket));
            beforeUpdate((c, ticket) -> missing(ticket));
            afterAdd((c, ticket) -> log.save(new TicketEvent(ticket, "opened by " + ticket.getRequester())));
            afterUpdate((c, ticket) -> log.save(new TicketEvent(ticket, "edited")));
            afterDelete((c, ticket) -> log.save(new TicketEvent(ticket, "deleted")));

            deletable((c, ticket) -> "closed".equals(ticket.getStatus()));

            rowPage("history", "History", (c, page) -> page
                .title("History of " + page.instance().getReference())
                .content(history(c, page.instance())));

            action("wait", "Wait for requester", (c, ticket) -> status(ticket, "waiting"),
                a -> a.visibleWhen((c, ticket) -> "open".equals(ticket.getStatus())));
            action(new CloseTicket());
            action("reopen", "Reopen", (c, ticket) -> status(ticket, "open"),
                a -> a.visibleWhen((c, ticket) -> !"open".equals(ticket.getStatus())));
        }
    }

    class CloseTicket extends CrudAction<Ticket> {
        CloseTicket() {
            super("close", "Close", (c, ticket) -> status(ticket, "closed"));
            visibleWhen((c, ticket) -> !"closed".equals(ticket.getStatus()));
            confirm();
        }
    }

    private Template history(Context c, Ticket ticket) {
        var events = log.restore(log.getRestoreQuery()
            .where("ticketId", "=", ticket.getId())
            .orderBy("id"));
        var t = c.template("CrudHelpdeskHistory");
        for (var event : events) {
            t.setValueEncoded("what", event.getWhat());
            t.appendBlock("events", "event");
        }
        t.setBlock("history", events.isEmpty() ? "history:none" : "history:some");
        return t;
    }

    private static String missing(Ticket ticket) {
        if (Priority.URGENT == ticket.getPriority() && ticket.getAssigneeId() == null) {
            return "An urgent ticket needs an assignee.";
        }
        if (ticket.isBillable() && ticket.getHours() == null) {
            return "A billable ticket needs its hours.";
        }
        return null;
    }

    private String status(Ticket ticket, String status) {
        ticket.setStatus(status);
        tickets.save(ticket);
        log.save(new TicketEvent(ticket, status));
        return "Ticket " + ticket.getReference() + " is " + status + ".";
    }

    public void seed() {
        var ada = agents.save(agent("Ada Okafor", "ada@example.com", "first line", 214));
        var ben = agents.save(agent("Ben Visser", "ben@example.com", "second line", 305));
        agents.save(agent("Chloé Martin", "chloe@example.com", "field", null));

        var charger = tickets.save(ticket("HD-0101", "Laptop won't charge", "kim@example.com", Priority.HIGH, "hardware", "open", ada));
        var drive = tickets.save(ticket("HD-0102", "Can't reach the shared drive", "omar@example.com", Priority.NORMAL, "access", "waiting", ada));
        tickets.save(ticket("HD-0103", "Invoice tool shows 50% VAT", "lena@example.com", Priority.URGENT, "software", "open", ben));
        var starter = tickets.save(ticket("HD-0104", "New starter needs an account", "hr@example.com", Priority.LOW, "access", "open", null));
        var projector = tickets.save(ticket("HD-0105", "Projector in room 2 flickers", "kim@example.com", Priority.LOW, "hardware", "closed", ben));
        var reset = tickets.save(ticket("HD-0106", "Password reset", "omar@example.com", Priority.NORMAL, "access", "closed", null));

        labels.save(label("accounts", starter, reset));
        labels.save(label("network", drive));
        labels.save(label("on site", charger, projector));
    }

    private static Agent agent(String name, String email, String team, Integer extension) {
        var agent = new Agent();
        agent.setName(name);
        agent.setEmail(email);
        agent.setTeam(team);
        agent.setExtension(extension);
        return agent;
    }

    private Label label(String name, int... held) {
        var label = new Label();
        label.setName(name);
        var held_tickets = new java.util.LinkedHashSet<Ticket>();
        for (var id : held) {
            held_tickets.add(tickets.restore(id));
        }
        label.setTickets(held_tickets);
        return label;
    }

    private static Ticket ticket(String reference, String subject, String requester, Priority priority, String category, String status, Integer assignee) {
        var ticket = new Ticket();
        ticket.setReference(reference);
        ticket.setSubject(subject);
        ticket.setRequester(requester);
        ticket.setPriority(priority);
        ticket.setCategory(category);
        ticket.setStatus(status);
        ticket.setAssigneeId(assignee);
        ticket.setDue(LocalDate.of(2027, 1, 10 + Integer.parseInt(reference.substring(5))));
        ticket.setHours("closed".equals(status) ? new BigDecimal("1.50") : null);
        ticket.setDescription("What the requester wrote about '" + subject + "'.");
        return ticket;
    }

    public static void main(String[] args) {
        var site = new CrudHelpdesk();
        new Server().start(site);
        site.admin.install();
        site.seed();
    }
}
