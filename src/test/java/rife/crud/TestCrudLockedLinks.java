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
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

// a person is ordered, holds tags and is pointed at by tags and mails, so
// that its deletion changes rows of two tables through both kinds of links
public class TestCrudLockedLinks {
    public static class Person extends MetaData {
        private Integer id_;
        private String name_;
        private int ordinal_;
        private List<PersonTag> tags_;
        private List<PersonTag> owned_;
        private List<PersonMail> mails_;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("name").notNull(true).maxLength(20).listed(true));
            addConstraint(new ConstrainedProperty("ordinal").ordinal(true));
            addConstraint(new ConstrainedProperty("tags").manyToManyAssociation(PersonTag.class, "people"));
            addConstraint(new ConstrainedProperty("owned").manyToOneAssociation(PersonTag.class, "person"));
            addConstraint(new ConstrainedProperty("mails").manyToOneAssociation(PersonMail.class, "person"));
        }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setName(String name) { name_ = name; }
        public String getName() { return name_; }
        public void setOrdinal(int ordinal) { ordinal_ = ordinal; }
        public int getOrdinal() { return ordinal_; }
        public void setTags(List<PersonTag> tags) { tags_ = tags; }
        public List<PersonTag> getTags() { return tags_; }
        public void setOwned(List<PersonTag> owned) { owned_ = owned; }
        public List<PersonTag> getOwned() { return owned_; }
        public void setMails(List<PersonMail> mails) { mails_ = mails; }
        public List<PersonMail> getMails() { return mails_; }
    }

    public static class PersonTag extends MetaData {
        private Integer id_;
        private String name_;
        private Person person_;
        private List<Person> people_;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("name").notNull(true).maxLength(20).listed(true));
            addConstraint(new ConstrainedProperty("person").manyToOne());
            addConstraint(new ConstrainedProperty("people").manyToMany(Person.class));
        }

        public void setPeople(List<Person> people) { people_ = people; }
        public List<Person> getPeople() { return people_; }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setName(String name) { name_ = name; }
        public String getName() { return name_; }
        public void setPerson(Person person) { person_ = person; }
        public Person getPerson() { return person_; }
    }

    public static class PersonMail extends MetaData {
        static final java.util.concurrent.atomic.AtomicInteger CREATED = new java.util.concurrent.atomic.AtomicInteger();

        private Integer id_;

        public PersonMail() {
            CREATED.incrementAndGet();
        }

        private String address_;
        private Person person_;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("address").notNull(true).maxLength(50).listed(true));
            addConstraint(new ConstrainedProperty("person").manyToOne());
        }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setAddress(String address) { address_ = address; }
        public String getAddress() { return address_; }
        public void setPerson(Person person) { person_ = person; }
        public Person getPerson() { return person_; }
    }

    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<Person> people_;
    private GenericQueryManager<PersonTag> tags_;
    private GenericQueryManager<PersonMail> mails_;

    @BeforeEach
    void setup() {
        people_ = GenericQueryManagerFactory.instance(datasource_, Person.class);
        tags_ = GenericQueryManagerFactory.instance(datasource_, PersonTag.class);
        mails_ = GenericQueryManagerFactory.instance(datasource_, PersonMail.class);
        people_.install();
        tags_.install();
        mails_.install();
    }

    @AfterEach
    void tearDown() {
        mails_.remove();
        tags_.remove();
        people_.remove();
    }

    private int person(String name) {
        var person = new Person();
        person.setName(name);
        person.setOrdinal(people_.count());
        return people_.save(person);
    }

    private int tag(String name, Integer owner) {
        var tag = new PersonTag();
        tag.setName(name);
        tag.setPerson(null == owner ? null : people_.restore(owner));
        return tags_.save(tag);
    }

    private int mail(String address, int owner) {
        var mail = new PersonMail();
        mail.setAddress(address);
        mail.setPerson(people_.restore(owner));
        return mails_.save(mail);
    }

    private void holds(int person, int tag) {
        var held = tags_.restore(tag);
        held.setPeople(new java.util.ArrayList<>(List.of(people_.restore(person))));
        tags_.save(held);
    }

    private MockConversation conversation(CrudAdmin admin) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    private String flashAfterDeleting(MockConversation conversation, int person) {
        conversation.doRequest("/admin/person/delete/" + person);
        return conversation.doRequest("/admin/person").getText();
    }

    private static boolean unlocked(String name) {
        return !name.startsWith("locked");
    }

    @Test
    void testRowsOfTwoTablesWithTheSameIdentifierAreBothNamed() {
        var ada = person("Ada");
        var tag = tag("locked tag", ada);
        var mail = mail("locked@example.com", ada);
        assertEquals(tag, mail);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(Person.class)
            .entity(PersonTag.class, e -> e.editable((c, t) -> unlocked(t.getName())))
            .entity(PersonMail.class, e -> e.editable((c, m) -> unlocked(m.getAddress()))));
        var page = flashAfterDeleting(conversation, ada);
        assertTrue(page.contains("since it's linked to &quot;locked tag&quot;, &quot;locked@example.com&quot;, which"), page);
    }

    @Test
    void testATagHeldAndPointingBackIsNamedOnce() {
        var ada = person("Ada");
        var tag = tag("locked tag", ada);
        holds(ada, tag);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(Person.class)
            .entity(PersonTag.class, e -> e.editable((c, t) -> unlocked(t.getName()))));
        var page = flashAfterDeleting(conversation, ada);
        assertTrue(page.contains("since it's linked to &quot;locked tag&quot;, which"), page);
    }

    @Test
    void testARowIsLockedOnlyWhenNoEntityOfItsTableLetsItBeEdited() {
        var ada = person("Ada");
        tag("locked tag", ada);
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(Person.class)
            .entity(PersonTag.class, e -> e.editable((c, t) -> unlocked(t.getName())))
            .entity(PersonTag.class, e -> e.slug("allTags").editable((c, t) -> true)));
        conversation.doRequest("/admin/person/delete/" + ada, new MockRequest().method(RequestMethod.POST));
        assertNull(people_.restore(ada));
    }

    @Test
    void testRowsOfAnEntityTheUserCantSeeAreCountedNotNamed() {
        var ada = person("Ada");
        tag("locked tag", ada);
        mail("secret@example.com", ada);
        mail("other@example.com", ada);
        var hidden = conversation(new CrudAdmin(datasource_)
            .entity(Person.class)
            .entity(PersonMail.class, e -> e.role("editor")));
        var page = flashAfterDeleting(hidden, ada);
        assertTrue(page.contains("since it's linked to 2 instances you can't change."), page);
        assertFalse(page.contains("example.com"), page);

        var both = conversation(new CrudAdmin(datasource_)
            .entity(Person.class)
            .entity(PersonTag.class, e -> e.editable((c, t) -> unlocked(t.getName())))
            .entity(PersonMail.class, e -> e.role("editor")));
        page = flashAfterDeleting(both, ada);
        assertTrue(page.contains("since it's linked to &quot;locked tag&quot; and 2 more, which"), page);
        assertFalse(page.contains("example.com"), page);
    }

    @Test
    void testAnOrderedDeletionNoticesAMailAddedMeanwhile() {
        var ada = person("Ada");
        var grace = person("Grace");
        mail("grace@example.com", grace);
        var added = new AtomicBoolean();
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(Person.class)
            .entity(PersonMail.class, e -> e.editable((c, m) -> {
                if (m.getAddress().startsWith("grace") && !added.getAndSet(true)) {
                    mail("locked@example.com", grace);
                }
                return unlocked(m.getAddress());
            })));
        conversation.doRequest("/admin/person/delete/" + grace, new MockRequest().method(RequestMethod.POST));
        assertTrue(added.get());
        assertNotNull(people_.restore(grace));
        conversation.doRequest("/admin/person/delete/" + ada, new MockRequest().method(RequestMethod.POST));
        assertNull(people_.restore(ada));
    }

    @Test
    void testTheListStopsAtTheFirstLockedMail() {
        var ada = person("Ada");
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(Person.class)
            .entity(PersonMail.class, e -> e.editable((c, m) -> {
                asked.incrementAndGet();
                return unlocked(m.getAddress());
            })));
        for (var i = 0; i < 5; i++) {
            mail("locked" + i + "@example.com", ada);
        }
        conversation.doRequest("/admin/person");
        // how many mails the list reads doesn't depend on how many there are
        var created = new int[2];
        for (var round = 0; round < 2; round++) {
            if (1 == round) {
                for (var i = 5; i < 50; i++) {
                    mail("locked" + i + "@example.com", ada);
                }
            }
            asked.set(0);
            var before = PersonMail.CREATED.get();
            var browse = conversation.doRequest("/admin/person").getText();
            created[round] = PersonMail.CREATED.get() - before;
            assertFalse(browse.contains("/admin/person/delete/" + ada), browse);
            assertEquals(1, asked.get());
        }
        assertEquals(created[0], created[1]);
    }
}
