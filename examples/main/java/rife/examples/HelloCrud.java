/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples;

import rife.engine.Server;
import rife.engine.Site;
import rife.examples.crud.CrudHelpdesk;
import rife.examples.crud.CrudMeetups;
import rife.examples.crud.CrudNewsroom;
import rife.examples.crud.CrudShop;

/**
 * Four generated administrations, each for another kind of application
 * and each with an in-memory database of its own:
 * <ul>
 * <li>{@code /shop/}, the back office of a small shop
 * <li>{@code /newsroom/admin/}, an editorial site behind a login
 * <li>{@code /helpdesk/}, an internal helpdesk
 * <li>{@code /meetups/}, meetups with their talks and attendees
 * </ul>
 */
public class HelloCrud extends Site {
    public final CrudShop shop = new CrudShop();
    public final CrudNewsroom newsroom = new CrudNewsroom();
    public final CrudHelpdesk helpdesk = new CrudHelpdesk();
    public final CrudMeetups meetups = new CrudMeetups();

    public void setup() {
        group(shop);
        group(newsroom);
        group(helpdesk);
        group(meetups);
    }

    // creates the tables and fills them with something to look at, once
    // the site has been set up
    public void install() {
        shop.admin.install();
        shop.seed();
        newsroom.admin.install();
        newsroom.seed();
        helpdesk.admin.install();
        helpdesk.seed();
        meetups.admin.install();
        meetups.seed();
    }

    public void remove() {
        shop.admin.remove();
        newsroom.admin.remove();
        helpdesk.admin.remove();
        meetups.admin.remove();
    }

    public static void main(String[] args) {
        var site = new HelloCrud();
        new Server().start(site);
        site.install();
    }
}
