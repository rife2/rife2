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
import rifetestmodels.CrudPost;
import rifetestmodels.CrudTag;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudManyToMany {
    private final Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudPost> posts_;
    private GenericQueryManager<CrudTag> tags_;
    private int zebra_;
    private int api_;
    private int ux_;
    private int notes_;

    @BeforeEach
    void setup() {
        tags_ = GenericQueryManagerFactory.instance(datasource_, CrudTag.class);
        posts_ = GenericQueryManagerFactory.instance(datasource_, CrudPost.class);
        tags_.install();
        posts_.install();
        zebra_ = tag("zebra");
        api_ = tag("api");
        ux_ = tag("ux");
        notes_ = post("Notes", ux_);
    }

    @AfterEach
    void tearDown() {
        posts_.remove();
        tags_.remove();
    }

    private int tag(String name) {
        var tag = new CrudTag();
        tag.setName(name);
        return tags_.save(tag);
    }

    private int post(String title, int... tags) {
        var post = new CrudPost();
        post.setTitle(title);
        var held = new ArrayList<CrudTag>();
        for (var tag : tags) {
            held.add(tags_.restore(tag));
        }
        post.setTags(held);
        return posts_.save(post);
    }

    private List<String> tagsOf(int post) {
        var result = new ArrayList<String>();
        for (var tag : posts_.restore(post).getTags()) {
            result.add(tag.getName());
        }
        result.sort(null);
        return result;
    }

    private List<String> postsOf(int tag) {
        var result = new ArrayList<String>();
        for (var post : tags_.restore(tag).getPosts()) {
            result.add(post.getTitle());
        }
        result.sort(null);
        return result;
    }

    private MockConversation conversation(CrudAdmin admin) {
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    private CrudAdmin both() {
        return new CrudAdmin(datasource_).entity(CrudPost.class).entity(CrudTag.class);
    }

    private static String pick(int value, String name, boolean checked) {
        return pick(value, name, checked, false);
    }

    private static String pick(int value, String name, boolean checked, boolean locked) {
        return "<label class=\"crud-pick\"><input type=\"checkbox\" class=\"crud-checkbox\" name=\"tags\" value=\"" + value + "\"" + (checked ? " checked" : "") + (locked ? " disabled" : "") + "> " + name + "</label>";
    }

    private void submitTags(MockConversation conversation, int post, int... tags) {
        var values = new String[tags.length];
        for (var i = 0; i < tags.length; i++) {
            values[i] = String.valueOf(tags[i]);
        }
        submitTags(conversation, post, values);
    }

    private void submitTags(MockConversation conversation, int post, String... values) {
        conversation.doRequest("/admin/crudPost/edit/" + post, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", posts_.restore(post).getTitle())
            .parameter("crudPicks", "tags")
            .parameter("tags", values));
    }

    @Test
    void testAPostPicksItsTagsByName() {
        var conversation = conversation(both());
        var edit = conversation.doRequest("/admin/crudPost/edit/" + notes_).getText();
        assertTrue(edit.contains("<fieldset class=\"crud-field crud-field-tags crud-picks\" id=\"crud-tags\"><legend>Tags</legend><input type=\"hidden\" name=\"crudPicks\" value=\"tags\">" +
            pick(api_, "api", false) + pick(ux_, "ux", true) + pick(zebra_, "zebra", false) + "</fieldset>"), edit);

        conversation.doRequest("/admin/crudPost/edit/" + notes_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Notes")
            .parameter("crudPicks", "tags")
            .parameter("tags", new String[]{String.valueOf(api_), String.valueOf(zebra_)}));
        assertEquals(List.of("api", "zebra"), tagsOf(notes_));
        // the other instances are only pointed at, never written
        assertEquals("api", tags_.restore(api_).getName());
    }

    @Test
    void testUntickingEveryTagClearsThem() {
        conversation(both()).doRequest("/admin/crudPost/edit/" + notes_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Notes")
            .parameter("crudPicks", "tags"));
        assertEquals(List.of(), tagsOf(notes_));
    }

    @Test
    void testASubmissionWithoutTheFieldKeepsTheTags() {
        conversation(both()).doRequest("/admin/crudPost/edit/" + notes_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Renamed"));
        assertEquals("Renamed", posts_.restore(notes_).getTitle());
        assertEquals(List.of("ux"), tagsOf(notes_));
    }

    @Test
    void testATagPicksItsPosts() {
        var other = post("Other");
        var conversation = conversation(both());
        var edit = conversation.doRequest("/admin/crudTag/edit/" + ux_).getText();
        assertTrue(edit.contains("<legend>Posts</legend><input type=\"hidden\" name=\"crudPicks\" value=\"posts\">" +
            "<label class=\"crud-pick\"><input type=\"checkbox\" class=\"crud-checkbox\" name=\"posts\" value=\"" + notes_ + "\" checked> Notes</label>" +
            "<label class=\"crud-pick\"><input type=\"checkbox\" class=\"crud-checkbox\" name=\"posts\" value=\"" + other + "\"> Other</label></fieldset>"), edit);

        conversation.doRequest("/admin/crudTag/edit/" + ux_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("name", "ux")
            .parameter("crudPicks", "posts")
            .parameter("posts", String.valueOf(other)));
        assertEquals(List.of("Other"), postsOf(ux_));
        assertEquals(List.of(), tagsOf(notes_));
        assertEquals(List.of("ux"), tagsOf(other));
    }

    @Test
    void testATagThatIsntThereIsRefused() {
        var conversation = conversation(both());
        for (var submitted : new String[]{"999", "x"}) {
            var refused = conversation.doRequest("/admin/crudPost/edit/" + notes_, new MockRequest()
                .method(RequestMethod.POST)
                .parameter("title", "Changed")
                .parameter("crudPicks", "tags")
                .parameter("tags", new String[]{String.valueOf(api_), submitted})).getText();
            assertTrue(refused.contains("Tags has to be chosen from the list."), refused);
            // the group is described by its error, while being invalid is
            // only said of a control
            assertTrue(refused.contains("<fieldset class=\"crud-field crud-field-tags crud-picks crud-invalid\" id=\"crud-tags\" aria-describedby=\"crud-tags-error\">"), refused);
            assertTrue(refused.contains("<a href=\"#crud-tags\">Tags has to be chosen from the list.</a>"), refused);
            assertEquals("Notes", posts_.restore(notes_).getTitle());
            assertEquals(List.of("ux"), tagsOf(notes_));
            // what was ticked correctly is still ticked
            assertTrue(refused.contains(pick(api_, "api", true) + pick(ux_, "ux", false)), refused);
        }
    }

    @Test
    void testATagThatCantBeEditedKeepsItsLinks() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudPost.class)
            .entity(CrudTag.class, e -> e.editable((c, tag) -> !"ux".equals(tag.getName()))));
        // a link changes both instances, so ux is shown as it is
        var edit = conversation.doRequest("/admin/crudPost/edit/" + notes_).getText();
        assertTrue(edit.contains(pick(api_, "api", false) + pick(ux_, "ux", true, true) + pick(zebra_, "zebra", false)), edit);

        // a disabled box isn't submitted, which doesn't take ux off
        submitTags(conversation, notes_, api_);
        assertEquals(List.of("api", "ux"), tagsOf(notes_));
        // nor does a forged submission put it on another post
        var other = post("Other");
        submitTags(conversation, other, ux_, zebra_);
        assertEquals(List.of("zebra"), tagsOf(other));
        // whichever way its number is written
        submitTags(conversation, other, "0" + ux_, "+" + ux_);
        assertEquals(List.of(), tagsOf(other));
        submitTags(conversation, notes_, "0" + ux_);
        assertEquals(List.of("ux"), tagsOf(notes_));
    }

    @Test
    void testTagsOfARoleTheUserDoesntHaveAreKept() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudPost.class)
            .entity(CrudTag.class, e -> e.role("editor")));
        var edit = conversation.doRequest("/admin/crudPost/edit/" + notes_).getText();
        assertTrue(edit.contains(pick(api_, "api", false, true) + pick(ux_, "ux", true, true) + pick(zebra_, "zebra", false, true)), edit);
        submitTags(conversation, notes_, api_);
        assertEquals(List.of("ux"), tagsOf(notes_));
        // nor does deleting the post take ux along
        conversation.doRequest("/admin/crudPost/delete/" + notes_, new MockRequest().method(RequestMethod.POST));
        assertNotNull(posts_.restore(notes_));
        var other = post("Other");
        conversation.doRequest("/admin/crudPost/delete/" + other, new MockRequest().method(RequestMethod.POST));
        assertNull(posts_.restore(other));
    }

    @Test
    void testAPostLinkedToTagsTheUserCantEditUnderAnyRegistrationIsntDeleted() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudPost.class)
            .entity(CrudTag.class, e -> e.role("editor"))
            .entity(CrudTag.class, e -> e.slug("moreTags").role("editor")));
        conversation.doRequest("/admin/crudPost/delete/" + notes_, new MockRequest().method(RequestMethod.POST));
        assertNotNull(posts_.restore(notes_));
    }

    @Test
    void testATagSubmittedTwiceIsLinkedOnce() {
        var conversation = conversation(both());
        submitTags(conversation, notes_, api_, api_);
        assertEquals(List.of("api"), tagsOf(notes_));
        submitTags(conversation, notes_, String.valueOf(api_), "0" + api_);
        assertEquals(List.of("api"), tagsOf(notes_));
    }

    @Test
    void testAnAdditionPicksItsTags() {
        var conversation = conversation(both());
        var add = conversation.doRequest("/admin/crudPost/add").getText();
        assertTrue(add.contains(pick(api_, "api", false) + pick(ux_, "ux", false) + pick(zebra_, "zebra", false)), add);

        conversation.doRequest("/admin/crudPost/add", new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Added")
            .parameter("crudPicks", "tags")
            .parameter("tags", new String[]{String.valueOf(ux_), String.valueOf(zebra_)}));
        var added = posts_.restore(posts_.getRestoreQuery().where("title", "=", "Added")).get(0);
        assertEquals(List.of("ux", "zebra"), tagsOf(added.getId()));
    }

    @Test
    void testAListedPropertyShowsTheNamesItHolds() {
        post("Both", zebra_, api_);
        var browse = conversation(both()).doRequest("/admin/crudPost").getText();
        assertTrue(browse.contains("data-label=\"Tags\"><a class=\"crud-reference\" href=\"http://localhost/admin/crudTag/edit/" + api_ + "\">api</a>, " +
            "<a class=\"crud-reference\" href=\"http://localhost/admin/crudTag/edit/" + zebra_ + "\">zebra</a></td>"), browse);
        assertFalse(browse.contains("crudSort=tags"), browse);
    }

    @Test
    void testTheDeletionNamesWhatItHolds() {
        var delete = conversation(both()).doRequest("/admin/crudPost/delete/" + notes_).getText();
        assertTrue(delete.contains(">ux</a>"), delete);
    }

    @Test
    void testTheDeletionNamesTheLinksThatArentListed() {
        // the posts of a tag aren't listed, but they're unlinked with it
        var delete = conversation(both()).doRequest("/admin/crudTag/delete/" + ux_).getText();
        assertTrue(delete.contains(">Notes</a>"), delete);
    }

    @Test
    void testAPageNamesTwentyOfTheLinksAndCountsTheRest() {
        for (var i = 0; i < 22; i++) {
            post(String.format("Post %02d", i), zebra_);
        }
        var delete = conversation(both()).doRequest("/admin/crudTag/delete/" + zebra_).getText();
        assertTrue(delete.contains(">Post 19</a> and 2 more</dd>"), delete);
        assertFalse(delete.contains(">Post 20</a>"), delete);

        // a text of the application can leave the names out of its own
        var counted = conversation(both().texts("rife.crud.texts.Counted")).doRequest("/admin/crudTag/delete/" + zebra_).getText();
        assertTrue(counted.contains(">Post 18</a> / <a "), counted);
        assertTrue(counted.contains(">Post 19</a> / (+2)</dd>"), counted);
    }

    @Test
    void testATagLinkedToAPostThatCantBeChangedIsntDeleted() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudPost.class, e -> e.editable((c, post) -> !"Notes".equals(post.getTitle())))
            .entity(CrudTag.class));
        var browse = conversation.doRequest("/admin/crudTag").getText();
        assertFalse(browse.contains("/admin/crudTag/delete/" + ux_), browse);
        assertTrue(browse.contains("/admin/crudTag/delete/" + api_), browse);

        var refused = "CrudTag \"ux\" can't be deleted, since it's linked to \"Notes\", which you can't change.";
        conversation.doRequest("/admin/crudTag/delete/" + ux_);
        var page = conversation.doRequest("/admin/crudTag").getText();
        assertTrue(page.contains(rife.tools.StringUtils.encodeHtml(refused)), page);
        conversation.doRequest("/admin/crudTag/delete/" + ux_, new MockRequest().method(RequestMethod.POST));
        page = conversation.doRequest("/admin/crudTag").getText();
        assertTrue(page.contains(rife.tools.StringUtils.encodeHtml(refused)), page);
        assertNotNull(tags_.restore(ux_));
        assertEquals(List.of("ux"), tagsOf(notes_));

        // a refusal names at most twenty of them
        for (var i = 0; i < 21; i++) {
            var post = new CrudPost();
            post.setTitle("Notes");
            post.setTags(new ArrayList<>(List.of(tags_.restore(zebra_))));
            posts_.save(post);
        }
        conversation.doRequest("/admin/crudTag/delete/" + zebra_);
        page = conversation.doRequest("/admin/crudTag").getText();
        assertTrue(page.contains("since it's linked to " + "&quot;Notes&quot;, ".repeat(19) + "&quot;Notes&quot; and 1 more, which you can't change."), page);
        var counted = conversation(new CrudAdmin(datasource_)
            .texts("rife.crud.texts.Counted")
            .entity(CrudPost.class, e -> e.editable((c, post) -> !"Notes".equals(post.getTitle())))
            .entity(CrudTag.class));
        counted.doRequest("/admin/crudTag/delete/" + zebra_);
        page = counted.doRequest("/admin/crudTag").getText();
        assertTrue(page.contains("since it's linked to " + "&quot;Notes&quot; / ".repeat(20) + "(+1), which you can't change."), page);

        // a tag of the posts that can be changed is deleted as before
        post("Other", api_);
        conversation.doRequest("/admin/crudTag/delete/" + api_, new MockRequest().method(RequestMethod.POST));
        assertNull(tags_.restore(api_));
    }

    @Test
    void testALinkMadeWhileTheDeletionIsAskedForIsStillNoticed() {
        var linked = new java.util.concurrent.atomic.AtomicBoolean();
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudPost.class, e -> e.editable((c, post) -> !"Notes".equals(post.getTitle())))
            .entity(CrudTag.class, e -> e.deletable((c, tag) -> {
                // the request reads the posts of api, then somebody links
                // api to Notes before the deletion holds the row
                if (!linked.getAndSet(true)) {
                    tag.getPosts().size();
                    var notes = posts_.restore(notes_);
                    var tags = new ArrayList<>(notes.getTags());
                    tags.add(tags_.restore(api_));
                    notes.setTags(tags);
                    posts_.save(notes);
                }
                return true;
            })));
        conversation.doRequest("/admin/crudTag/delete/" + api_, new MockRequest().method(RequestMethod.POST));
        assertTrue(linked.get());
        assertNotNull(tags_.restore(api_));
        assertEquals(List.of("api", "ux"), tagsOf(notes_));
    }

    public static class ShortTag extends rife.validation.MetaData {
        private Integer id_;
        private String name_;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("name").notNull(true).listed(true));
        }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setName(String name) { name_ = name; }
        public String getName() { return name_; }
    }

    @Test
    void testTagsOfAnotherClassOnTheirTableAreNamedAndLocked() {
        var conversation = conversation(new CrudAdmin(datasource_)
            .entity(CrudPost.class)
            .entity(ShortTag.class, e -> e.table(tags_.getTable()).editable((c, tag) -> !"ux".equals(tag.getName()))));
        var response = conversation.doRequest("/admin/crudPost");
        assertEquals(200, response.getStatus());
        // ux isn't editable as a ShortTag, so it isn't a link
        assertTrue(response.getText().contains("<td class=\"crud-col-tags crud-type-reference\" data-label=\"Tags\">ux</td>"), response.getText());

        conversation.doRequest("/admin/crudPost/delete/" + notes_, new MockRequest().method(RequestMethod.POST));
        assertNotNull(posts_.restore(notes_));
        var other = post("Other", api_);
        var delete = conversation.doRequest("/admin/crudPost/delete/" + other);
        assertEquals(200, delete.getStatus());
        assertTrue(delete.getText().contains(">api</a>"), delete.getText());
    }

    public static class Pinned extends rife.validation.MetaData {
        private Integer id_;
        private String title_;
        private List<CrudTag> tags_;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("title").notNull(true).listed(true));
            addConstraint(new rife.validation.ConstrainedProperty("tags").manyToMany().editable(false));
        }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setTags(List<CrudTag> tags) { tags_ = tags; }
        public List<CrudTag> getTags() { return tags_; }
    }

    @Test
    void testTagsThatArentEditableAreKept() {
        var pinned = GenericQueryManagerFactory.instance(datasource_, Pinned.class);
        pinned.install();
        try {
            var instance = new Pinned();
            instance.setTitle("Pinned");
            instance.setTags(new ArrayList<>(List.of(tags_.restore(ux_))));
            var id = pinned.save(instance);

            var conversation = conversation(new CrudAdmin(datasource_).entity(Pinned.class).entity(CrudTag.class));
            var edit = conversation.doRequest("/admin/pinned/edit/" + id).getText();
            assertFalse(edit.contains("crudPicks"), edit);
            conversation.doRequest("/admin/pinned/edit/" + id, new MockRequest()
                .method(RequestMethod.POST)
                .parameter("title", "Renamed")
                .parameter("crudPicks", "tags")
                .parameter("tags", String.valueOf(api_)));
            var stored = pinned.restore(id);
            assertEquals("Renamed", stored.getTitle());
            assertEquals(1, stored.getTags().size());
            assertEquals("ux", stored.getTags().iterator().next().getName());
        } finally {
            pinned.remove();
        }
    }

    @Test
    void testAChangeMadeMeanwhileNamesTheTagsStoredNow() {
        assertTagsStoredNow(both(), "Now stored: api, zebra</p>");
    }

    @Test
    void testTheTagsStoredNowAreSeparatedTheWayTheTextsSay() {
        assertTagsStoredNow(both().texts("rife.crud.texts.Counted"), "Now stored: api / zebra</p>");
    }

    private void assertTagsStoredNow(CrudAdmin admin, String expected) {
        var conversation = conversation(admin);
        var edit = conversation.doRequest("/admin/crudPost/edit/" + notes_).getText();
        var baseline = edit.replaceAll("(?s).*name=\"crudBaseline\" value=\"([^\"]+)\".*", "$1");
        var stored = posts_.restore(notes_);
        stored.setTags(new ArrayList<>(List.of(tags_.restore(api_), tags_.restore(zebra_))));
        posts_.save(stored);

        var refused = conversation.doRequest("/admin/crudPost/edit/" + notes_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("crudBaseline", baseline)
            .parameter("title", "Notes")
            .parameter("crudPicks", "tags")
            .parameter("tags", String.valueOf(ux_))).getText();
        assertTrue(refused.contains(expected), refused);
        assertEquals(List.of("api", "zebra"), tagsOf(notes_));
    }

    @Test
    void testAChangeMadeMeanwhileNamesTwentyOfTheTags() {
        var conversation = conversation(both());
        var edit = conversation.doRequest("/admin/crudPost/edit/" + notes_).getText();
        var baseline = edit.replaceAll("(?s).*name=\"crudBaseline\" value=\"([^\"]+)\".*", "$1");
        var many = new ArrayList<CrudTag>();
        for (var i = 0; i < 22; i++) {
            many.add(tags_.restore(tag(String.format("t%02d", i))));
        }
        var stored = posts_.restore(notes_);
        stored.setTags(many);
        posts_.save(stored);

        var refused = conversation.doRequest("/admin/crudPost/edit/" + notes_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("crudBaseline", baseline)
            .parameter("title", "Notes")
            .parameter("crudPicks", "tags")
            .parameter("tags", String.valueOf(ux_))).getText();
        assertTrue(refused.contains("t18, t19 and 2 more</p>"), refused);
    }

    @Test
    void testWithoutTheEntityOfTheTagsTheyArentPicked() {
        var conversation = conversation(new CrudAdmin(datasource_).entity(CrudPost.class));
        var browse = conversation.doRequest("/admin/crudPost").getText();
        assertTrue(browse.contains("data-label=\"Tags\">" + ux_ + "</td>"), browse);
        var edit = conversation.doRequest("/admin/crudPost/edit/" + notes_).getText();
        assertFalse(edit.contains("crudPicks"), edit);
        conversation.doRequest("/admin/crudPost/edit/" + notes_, new MockRequest()
            .method(RequestMethod.POST)
            .parameter("title", "Renamed")
            .parameter("crudPicks", "tags")
            .parameter("tags", String.valueOf(api_)));
        assertEquals("Renamed", posts_.restore(notes_).getTitle());
        assertEquals(List.of("ux"), tagsOf(notes_));
    }

    @Test
    void testDeletingATagTakesItOffItsPosts() {
        var conversation = conversation(both());
        assertEquals(302, conversation.doRequest("/admin/crudTag/delete/" + ux_, new MockRequest().method(RequestMethod.POST)).getStatus());
        assertNull(tags_.restore(ux_));
        assertEquals("Notes", posts_.restore(notes_).getTitle());
        assertEquals(List.of(), tagsOf(notes_));
    }

    public static class Unpickable extends rife.validation.MetaData {
        private Integer id_;
        private ArrayList<CrudTag> concrete_;
        private List<String> words_;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("concrete").manyToMany(CrudTag.class));
            addConstraint(new rife.validation.ConstrainedProperty("words").manyToMany());
        }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setConcrete(ArrayList<CrudTag> concrete) { concrete_ = concrete; }
        public ArrayList<CrudTag> getConcrete() { return concrete_; }
        public void setWords(List<String> words) { words_ = words; }
        public List<String> getWords() { return words_; }
    }

    @Test
    void testWhatCantBePickedIsSaidOutLoud() {
        var entity = new CrudEntity<>(Unpickable.class, new CrudEntityOptions<>());
        var undisplayable = entity.getUndisplayableProperties();
        assertTrue(undisplayable.get("concrete").contains("a Collection, a List or a Set"), undisplayable.get("concrete"));
        assertTrue(undisplayable.get("words").contains("instances of another bean"), undisplayable.get("words"));
        assertFalse(entity.getEditableProperties().contains("concrete"));
        assertFalse(entity.getEditableProperties().contains("words"));

        var post = new CrudEntity<>(CrudPost.class, new CrudEntityOptions<>());
        assertTrue(post.getEditableProperties().contains("tags"));
        assertTrue(post.getAddableProperties().contains("tags"));
        assertTrue(post.getListedProperties().contains("tags"));
        // without being asked for, it isn't listed
        var tag = new CrudEntity<>(CrudTag.class, new CrudEntityOptions<>());
        assertTrue(tag.getEditableProperties().contains("posts"));
        assertFalse(tag.getListedProperties().contains("posts"));
    }

    public static class Bare extends rife.validation.MetaData {
        private Integer id_;
        private String title_;
        private List<CrudTag> tags_;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("tags").manyToMany());
        }

        public void setId(Integer id) { id_ = id; }
        public Integer getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setTags(List<CrudTag> tags) { tags_ = tags; }
        public List<CrudTag> getTags() { return tags_; }
    }

    @Test
    void testTheTagsArentListedUnlessAskedFor() {
        var bare = new CrudEntity<>(Bare.class, new CrudEntityOptions<>());
        assertEquals(List.of("id", "title"), bare.getListedProperties());
        assertTrue(bare.getEditableProperties().contains("tags"));
    }

    @Test
    void testAPostIsntNamedByItsTags() {
        var untitled = post("", ux_);
        var edit = conversation(both()).doRequest("/admin/crudPost/edit/" + untitled).getText();
        assertTrue(edit.contains("<title>Edit CrudPost " + untitled + " &middot; "), edit);
    }
}
