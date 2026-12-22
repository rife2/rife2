/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockRequest;
import rifetestmodels.CrudEmail;
import rifetestmodels.CrudFriend;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudAssociations {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudFriend> friends_;
    private GenericQueryManager<CrudEmail> emails_;
    private int ada_;
    private int grace_;
    private int adaMail_;

    @BeforeEach
    void setup() {
        friends_ = GenericQueryManagerFactory.instance(datasource_, CrudFriend.class);
        emails_ = GenericQueryManagerFactory.instance(datasource_, CrudEmail.class);
        friends_.install();
        emails_.install();
        ada_ = friend("Ada");
        grace_ = friend("Grace");
        adaMail_ = email("ada@example.com", ada_);
    }

    @AfterEach
    void tearDown() {
        emails_.remove();
        friends_.remove();
    }

    private int friend(String name) {
        var friend = new CrudFriend();
        friend.setName(name);
        return friends_.save(friend);
    }

    private int email(String address, Integer friend) {
        var email = new CrudEmail();
        email.setEmail(address);
        email.setFriend(null == friend ? null : friends_.restore(friend));
        return emails_.save(email);
    }

    private MockConversation conversation(CrudAdmin admin) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    private CrudAdmin both() {
        return new CrudAdmin(datasource_).entity(CrudFriend.class).entity(CrudEmail.class);
    }

    @Test
    void testAReferenceThatHoldsTheInstanceIsShownByName() {
        var browse = conversation(both()).doRequest("/admin/crudEmail").getText();
        assertTrue(browse.contains("<td class=\"crud-col-friend crud-type-reference\" data-label=\"Friend\"><a class=\"crud-reference\" href=\"http://localhost/admin/crudFriend/edit/" + ada_ + "\">Ada</a></td>"), browse);
        assertFalse(browse.contains("crudSort=friend"), browse);
    }

    @Test
    void testAReferenceThatHoldsTheInstanceIsPickedByName() {
        var conversation = conversation(both());
        var edit = conversation.doRequest("/admin/crudEmail/edit/" + adaMail_).getText();
        assertTrue(edit.contains("name=\"friend\"><option value=\"\">None</option><option value=\"" + ada_ + "\" selected>Ada</option><option value=\"" + grace_ + "\">Grace</option></select>"), edit);

        conversation.doRequest("/admin/crudEmail/edit/" + adaMail_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "ada@example.com")
            .parameter("friend", String.valueOf(grace_)));
        assertEquals(grace_, emails_.restore(adaMail_).getFriend().getId());
        // the other instance is only pointed at, never written
        assertEquals("Grace", friends_.restore(grace_).getName());

        conversation.doRequest("/admin/crudEmail/edit/" + adaMail_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "ada@example.com")
            .parameter("friend", ""));
        assertNull(emails_.restore(adaMail_).getFriend());

        conversation.doRequest("/admin/crudEmail/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "grace@example.com")
            .parameter("friend", String.valueOf(grace_)));
        var added = emails_.restore(emails_.getRestoreQuery().where("email", "=", "grace@example.com")).get(0);
        assertEquals(grace_, added.getFriend().getId());
    }

    @Test
    void testAReferenceThatHoldsNoKnownInstanceIsRefused() {
        var conversation = conversation(both());
        for (var submitted : new String[]{"999", "x"}) {
            var refused = conversation.doRequest("/admin/crudEmail/edit/" + adaMail_, new MockRequest()
                .method(RequestMethod.POST)
                .parameter("email", "changed@example.com")
                .parameter("friend", submitted)).getText();
            assertTrue(refused.contains("Friend has to be chosen."), refused);
            assertEquals("ada@example.com", emails_.restore(adaMail_).getEmail());
            assertEquals(ada_, emails_.restore(adaMail_).getFriend().getId());
        }
    }

    @Test
    void testAReferenceThatHoldsAnInstanceOutsideTheAdministrationIsItsNumber() {
        var conversation = conversation(new CrudAdmin(datasource_).entity(CrudEmail.class));
        var browse = conversation.doRequest("/admin/crudEmail").getText();
        assertTrue(browse.contains("data-label=\"Friend\">" + ada_ + "</td>"), browse);
        var edit = conversation.doRequest("/admin/crudEmail/edit/" + adaMail_).getText();
        assertTrue(edit.contains("name=\"friend\" type=\"text\" value=\"" + ada_ + "\""), edit);
        conversation.doRequest("/admin/crudEmail/edit/" + adaMail_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "ada@example.com")
            .parameter("friend", String.valueOf(grace_)));
        assertEquals(grace_, emails_.restore(adaMail_).getFriend().getId());

        var refused = conversation.doRequest("/admin/crudEmail/edit/" + adaMail_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("email", "ada@example.com")
            .parameter("friend", "999")).getText();
        assertTrue(refused.contains("There's no Friend with that value."), refused);
    }

    @Test
    void testEditingAnInstanceKeepsWhatPointsBackAtIt() {
        conversation(new CrudAdmin(datasource_).entity(CrudFriend.class))
            .doRequest("/admin/crudFriend/edit/" + ada_, new MockRequest()
                .method(RequestMethod.POST)
                .parameter("name", "Ada L."));
        assertEquals("Ada L.", friends_.restore(ada_).getName());
        assertEquals(ada_, emails_.restore(adaMail_).getFriend().getId());
    }

    @Test
    void testAnInstanceListsWhatHoldsItOnce() {
        var edit = conversation(both()).doRequest("/admin/crudFriend/edit/" + ada_).getText();
        // the collection of the emails is the same list, which isn't repeated
        assertTrue(edit.contains("<section class=\"crud-related\"><h2>CrudEmails with this Friend</h2><ul><li><a class=\"crud-reference\" href=\"http://localhost/admin/crudEmail/edit/" + adaMail_ + "\">ada@example.com</a></li></ul><a class=\"crud-related-link\" href=\"http://localhost/admin/crudEmail?crudFilter.friend=" + ada_ + "\""), edit);
        assertEquals(1, edit.split("crud-related\"").length - 1, edit);

        var lowered = conversation(both().texts("rife.crud.texts.Lowered")).doRequest("/admin/crudFriend/edit/" + ada_).getText();
        assertTrue(lowered.contains("<h2>crudemails of this friend</h2>"), lowered);
    }

    @Test
    void testACollectionOfInstancesOutsideTheAdministrationListsTheirNumbers() {
        var other = email("lovelace@example.com", ada_);
        var edit = conversation(new CrudAdmin(datasource_).entity(CrudFriend.class)).doRequest("/admin/crudFriend/edit/" + ada_).getText();
        assertTrue(edit.contains("<section class=\"crud-related\"><h2>Emails</h2><ul><li>" + adaMail_ + "</li><li>" + other + "</li></ul></section>"), edit);
        assertFalse(conversation(new CrudAdmin(datasource_).entity(CrudFriend.class)).doRequest("/admin/crudFriend/edit/" + grace_).getText().contains("crud-related"));
    }

    @Test
    void testALongCollectionOfInstancesOutsideTheAdministrationSaysHowManyMoreThereAre() {
        var first = -1;
        for (var i = 0; i < CrudElement.RELATED_SHOWN + 2; i++) {
            var id = email("grace" + i + "@example.com", grace_);
            if (first < 0) {
                first = id;
            }
        }
        var edit = conversation(new CrudAdmin(datasource_).entity(CrudFriend.class)).doRequest("/admin/crudFriend/edit/" + grace_).getText();
        assertTrue(edit.contains("<li>" + (first + CrudElement.RELATED_SHOWN - 1) + "</li></ul><p class=\"crud-related-more\">and 2 more</p></section>"), edit);
        assertFalse(edit.contains("<li>" + (first + CrudElement.RELATED_SHOWN) + "</li>"), edit);
    }

    public static class Pin extends rife.validation.MetaData {
        private int id_ = -1;
        private CrudFriend friend_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("friend").manyToOne().editable(false));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setFriend(CrudFriend friend) { friend_ = friend; }
        public CrudFriend getFriend() { return friend_; }
    }

    @Test
    void testAnInstanceThatOnlyHoldsAReferenceCanBeChangedAndDeleted() {
        var pins = GenericQueryManagerFactory.instance(datasource_, Pin.class);
        pins.install();
        try {
            var pin = new Pin();
            pin.setFriend(friends_.restore(ada_));
            var id = pins.save(pin);
            // the row is locked through the column that the reference is
            // stored in
            var conversation = conversation(new CrudAdmin(datasource_).entity(CrudFriend.class).entity(Pin.class));
            assertEquals(302, conversation.doRequest("/admin/pin/edit/" + id, new MockRequest().method(RequestMethod.POST)).getStatus());
            assertEquals(ada_, pins.restore(id).getFriend().getId());
            assertEquals(302, conversation.doRequest("/admin/pin/delete/" + id, new MockRequest().method(RequestMethod.POST)).getStatus());
            assertNull(pins.restore(id));
        } finally {
            pins.remove();
        }
    }

    @Test
    void testAnInstanceWithNothingPointingBackCanBeEditedOnEveryDatabase() {
        for (var datasource : new Datasource[]{TestDatasources.HSQLDB, TestDatasources.DERBY}) {
            var friends = GenericQueryManagerFactory.instance(datasource, CrudFriend.class);
            var emails = GenericQueryManagerFactory.instance(datasource, CrudEmail.class);
            friends.install();
            emails.install();
            try {
                var friend = new CrudFriend();
                friend.setName("Grace");
                var id = friends.save(friend);
                // an empty collection was looked up with an empty list that
                // most databases refuse
                conversation(new CrudAdmin(datasource).entity(CrudFriend.class).entity(CrudEmail.class))
                    .doRequest("/admin/crudFriend/edit/" + id, new MockRequest()
                        .method(RequestMethod.POST)
                        .parameter("name", "Grace H."));
                assertEquals("Grace H.", friends.restore(id).getName());
            } finally {
                emails.remove();
                friends.remove();
            }
        }
    }

    private Integer friendOf(int email) {
        var friend = emails_.restore(email).getFriend();
        return null == friend ? null : friend.getId();
    }

    private String flashAfter(MockConversation conversation) {
        return conversation.doRequest("/admin/crudFriend").getText();
    }

    @Test
    void testAFriendWhoseEmailsCantBeChangedIsntDeleted() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudEmail.class, e -> e.editable((c, email) -> !email.getEmail().startsWith("ada"))));
        var browse = conversation.doRequest("/admin/crudFriend").getText();
        assertFalse(browse.contains("/admin/crudFriend/delete/" + ada_), browse);
        assertTrue(browse.contains("/admin/crudFriend/delete/" + grace_), browse);

        var refused = "CrudFriend &quot;Ada&quot; can't be deleted, since it's linked to &quot;ada@example.com&quot;, which you can't change.";
        conversation.doRequest("/admin/crudFriend/delete/" + ada_);
        assertTrue(flashAfter(conversation).contains(refused));
        conversation.doRequest("/admin/crudFriend/delete/" + ada_, new MockRequest().method(RequestMethod.POST));
        assertTrue(flashAfter(conversation).contains(refused));
        assertNotNull(friends_.restore(ada_));
        assertEquals(ada_, friendOf(adaMail_));

        // emails that can be changed are cleared with the friend, as before
        var graceMail = email("grace@example.com", grace_);
        conversation.doRequest("/admin/crudFriend/delete/" + grace_, new MockRequest().method(RequestMethod.POST));
        assertNull(friends_.restore(grace_));
        assertNull(friendOf(graceMail));
    }

    @Test
    void testAFriendWhoseEmailsNeedARoleIsntDeleted() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudEmail.class, e -> e.role("editor")));
        conversation.doRequest("/admin/crudFriend/delete/" + ada_, new MockRequest().method(RequestMethod.POST));
        assertNotNull(friends_.restore(ada_));
        assertEquals(ada_, friendOf(adaMail_));
        conversation.doRequest("/admin/crudFriend/delete/" + grace_, new MockRequest().method(RequestMethod.POST));
        assertNull(friends_.restore(grace_));
    }

    @Test
    void testAnEmailAddedWhileTheDeletionIsAskedForIsStillNoticed() {
        email("grace@example.com", grace_);
        var added = new java.util.concurrent.atomic.AtomicBoolean();
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudEmail.class, e -> e.editable((c, email) -> {
                // somebody adds an email of Ada's to Grace while the request
                // goes through the emails it read before holding the row
                if (email.getEmail().startsWith("grace") && !added.getAndSet(true)) {
                    email("ada.too@example.com", grace_);
                }
                return !email.getEmail().startsWith("ada");
            })));
        conversation.doRequest("/admin/crudFriend/delete/" + grace_, new MockRequest().method(RequestMethod.POST));
        assertTrue(added.get());
        assertNotNull(friends_.restore(grace_));
    }

    @Test
    void testARefusalNamesTwentyOfTheEmails() {
        for (var i = 0; i < 21; i++) {
            email(String.format("ada%02d@example.com", i), ada_);
        }
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudEmail.class, e -> e.editable((c, email) -> !email.getEmail().startsWith("ada"))));
        conversation.doRequest("/admin/crudFriend/delete/" + ada_);
        var page = flashAfter(conversation);
        assertTrue(page.contains("&quot;ada18@example.com&quot; and 2 more, which you can't change."), page);
    }

    public static class Mail extends rife.validation.MetaData {
        private Integer id_;
        private String email_;
        private CrudFriend friend_;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("email").notNull(true).maxLength(50).listed(true));
            addConstraint(new rife.validation.ConstrainedProperty("friend").manyToOne().listed(true));
        }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setEmail(String email) { email_ = email; }
        public String getEmail() { return email_; }
        public void setFriend(CrudFriend friend) { friend_ = friend; }
        public CrudFriend getFriend() { return friend_; }
    }

    @Test
    void testEmailsShownThroughAnotherClassOnTheirTableAreChecked() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(Mail.class, e -> e.table("crudemail").role("editor")));
        var browse = conversation.doRequest("/admin/crudFriend").getText();
        assertFalse(browse.contains("/admin/crudFriend/delete/" + ada_), browse);
        conversation.doRequest("/admin/crudFriend/delete/" + ada_, new MockRequest().method(RequestMethod.POST));
        assertNotNull(friends_.restore(ada_));
        assertEquals(ada_, friendOf(adaMail_));
    }

    @Test
    void testAFriendRegisteredTwiceIsStillChecked() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudFriend.class, e -> e.slug("friends2"))
            .entity(CrudEmail.class, e -> e.role("editor")));
        conversation.doRequest("/admin/crudFriend/delete/" + ada_, new MockRequest().method(RequestMethod.POST));
        assertNotNull(friends_.restore(ada_));
        assertEquals(ada_, friendOf(adaMail_));
    }

    @Test
    void testAnEmailIsLockedOnlyWhenNoRegistrationLetsItBeEdited() {
        var mine = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudEmail.class, e -> e.slug("mine"))
            .entity(CrudEmail.class, e -> e.slug("all").role("editor")));
        var graceMail = email("grace@example.com", grace_);
        mine.doRequest("/admin/crudFriend/delete/" + grace_, new MockRequest().method(RequestMethod.POST));
        assertNull(friends_.restore(grace_));
        assertNull(friendOf(graceMail));

        var neither = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudEmail.class, e -> e.slug("mine").editable((c, email) -> false))
            .entity(CrudEmail.class, e -> e.slug("all").role("editor")));
        neither.doRequest("/admin/crudFriend/delete/" + ada_);
        var page = flashAfter(neither);
        assertTrue(page.contains("since it's linked to &quot;ada@example.com&quot;, which"), page);
    }

    @Test
    void testTheListFindsALockedEmailPastTheFirstOnes() {
        for (var i = 0; i < 150; i++) {
            email(String.format("grace%03d@example.com", i), grace_);
        }
        email("ada.last@example.com", grace_);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudFriend.class)
            .entity(CrudEmail.class, e -> e.editable((c, email) -> !email.getEmail().startsWith("ada"))));
        var browse = conversation.doRequest("/admin/crudFriend").getText();
        assertFalse(browse.contains("/admin/crudFriend/delete/" + grace_), browse);
    }
}
