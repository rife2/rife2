/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.config.RifeConfig;
import rife.crud.exceptions.InvalidPropertyTypeException;
import rife.crud.exceptions.NotAFileException;
import rife.crud.exceptions.UndisplayablePropertyException;
import rife.crud.exceptions.UnknownPropertyException;
import rife.database.Datasource;
import rife.database.DbQueryManager;
import rife.database.TestDatasources;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.test.MockConversation;
import rife.test.MockFileUpload;
import rife.test.MockRequest;
import rifetestmodels.CrudBinder;
import rifetestmodels.CrudDocument;
import rifetestmodels.CrudSlide;
import rifetestmodels.CrudReceipt;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class TestCrudFiles {
    private Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<CrudDocument> documents_;
    private GenericQueryManager<CrudReceipt> receipts_;
    private GenericQueryManager<CrudBinder> binders_;
    private GenericQueryManager<CrudSlide> slides_;

    @BeforeEach
    void setup() {
        install(TestDatasources.H2);
    }

    private void install(Datasource datasource) {
        if (datasource_ != null) {
            remove();
        }
        datasource_ = datasource;
        documents_ = GenericQueryManagerFactory.instance(datasource_, CrudDocument.class);
        receipts_ = GenericQueryManagerFactory.instance(datasource_, CrudReceipt.class);
        binders_ = GenericQueryManagerFactory.instance(datasource_, CrudBinder.class);
        slides_ = GenericQueryManagerFactory.instance(datasource_, CrudSlide.class);
        remove();
        slides_.install();
        documents_.install();
        receipts_.install();
        binders_.install();
    }

    @AfterEach
    void tearDown() {
        remove();
    }

    private void remove() {
        try {
            slides_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        try {
            binders_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        try {
            receipts_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        try {
            documents_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
    }

    private MockConversation admin(Consumer<CrudAdmin> setup) {
        var admin = new CrudAdmin(datasource_);
        setup.accept(admin);
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    private MockConversation documents() {
        return admin(admin -> admin.entity(CrudDocument.class).entity(CrudReceipt.class));
    }

    private static byte[] everyByte() {
        var content = new byte[256];
        for (var i = 0; i < content.length; i++) {
            content[i] = (byte) i;
        }
        return content;
    }

    private static MockFileUpload upload(String name, byte[] content) {
        return new MockFileUpload(name, new ByteArrayInputStream(content), "application/octet-stream");
    }

    private static MockRequest post() {
        return new MockRequest().method(RequestMethod.POST);
    }

    private int addDocument(String title, byte[] content) {
        var document = new CrudDocument();
        document.setTitle(title);
        document.setContent(content);
        return documents_.save(document);
    }

    private int addReceipt(String label, byte[] scan, Integer document) {
        var receipt = new CrudReceipt();
        receipt.setLabel(label);
        receipt.setScan(scan);
        if (document != null) {
            var held = new CrudDocument();
            held.setId(document);
            receipt.setDocument(held);
            receipt.setCopyOf(document);
        }
        return receipts_.save(receipt);
    }

    // keeps the files in memory, by the identifier of their instance, and
    // records what it was asked to do
    static class Store<T> implements CrudFileStore<T> {
        final java.util.Map<Integer, byte[]> files = new java.util.HashMap<>();
        final List<String> calls = new ArrayList<>();
        private final java.util.function.ToIntFunction<T> id_;
        private final java.util.function.BiConsumer<T, String> keep_;
        private final java.util.function.Function<T, Object> kept_;
        String refusal = null;
        boolean failsToStore = false;
        boolean failsToRemove = false;

        Store(java.util.function.ToIntFunction<T> id, java.util.function.BiConsumer<T, String> keep, java.util.function.Function<T, Object> kept) {
            id_ = id;
            keep_ = keep;
            kept_ = kept;
        }

        public String check(rife.engine.Context c, T instance, rife.engine.UploadedFile file) {
            calls.add("check " + file.getName());
            if (refusal != null) {
                return refusal;
            }
            keep_.accept(instance, file.getName());
            return null;
        }

        public void store(rife.engine.Context c, T instance, rife.engine.UploadedFile file)
        throws java.io.IOException {
            calls.add("store " + id_.applyAsInt(instance));
            if (failsToStore) {
                throw new java.io.IOException("The disk is full.");
            }
            files.put(id_.applyAsInt(instance), java.nio.file.Files.readAllBytes(file.getFile().toPath()));
        }

        public void download(rife.engine.Context c, T instance)
        throws java.io.IOException {
            calls.add("download " + id_.applyAsInt(instance));
            c.setContentType("application/octet-stream");
            c.outputStream().write(files.get(id_.applyAsInt(instance)));
        }

        public void remove(rife.engine.Context c, T instance)
        throws java.io.IOException {
            calls.add("remove " + id_.applyAsInt(instance) + " " + kept_.apply(instance));
            if (failsToRemove) {
                throw new java.io.IOException("The disk is gone.");
            }
            files.remove(id_.applyAsInt(instance));
        }

        public void replaced(rife.engine.Context c, T previous, T instance) {
            calls.add("replaced " + id_.applyAsInt(instance) + " " + kept_.apply(previous) + " by " + kept_.apply(instance));
        }
    }

    private static Store<CrudDocument> attachments() {
        return new Store<>(CrudDocument::getId, CrudDocument::setAttachment, CrudDocument::getAttachment);
    }

    private MockConversation attached(Store<CrudDocument> store) {
        return admin(admin -> admin.entity(CrudDocument.class, e -> e.fileStore("attachment", store)));
    }

    private static String baselineOf(String page) {
        var baseline = Pattern.compile("name=\"crudBaseline\" value=\"([0-9a-f]+)\"").matcher(page);
        assertTrue(baseline.find(), page);
        return baseline.group(1);
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAFileIsUploadedStoredAndDownloaded(Datasource datasource) {
        install(datasource);
        var conversation = documents();
        var add = conversation.doRequest("/admin/crudDocument/add").getText();
        assertTrue(add.contains("<form class=\"crud-form\" method=\"post\" action=\"http://localhost/admin/crudDocument/add\" enctype=\"multipart/form-data\">"), add);
        assertTrue(add.contains("<input type=\"file\" class=\"crud-file\" id=\"crud-content\" name=\"content\">"), add);

        var added = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Every byte")
            .file("content", upload("every.bin", everyByte())));
        assertEquals(302, added.getStatus(), added.getText());
        var stored = documents_.restore().get(0);
        assertArrayEquals(everyByte(), stored.getContent());

        var edit = conversation.doRequest("/admin/crudDocument/edit/" + stored.getId()).getText();
        assertTrue(edit.contains("<div class=\"crud-filecurrent\" id=\"crud-content-current\">A file of 256 bytes is stored. <a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/content/" + stored.getId() + "\" aria-label=\"Download Content\">Download</a></div>"), edit);
        assertTrue(edit.contains("aria-describedby=\"crud-content-current\""), edit);

        var download = conversation.doRequest("/admin/crudDocument/file/content/" + stored.getId());
        assertEquals(200, download.getStatus());
        assertArrayEquals(everyByte(), download.getBytes());
        assertTrue(download.getContentType().startsWith("application/octet-stream"), download.getContentType());
        assertEquals("attachment; filename=\"crudDocument-" + stored.getId() + "-content\"", download.getHeader("Content-Disposition"));
        assertEquals("nosniff", download.getHeader("X-Content-Type-Options"));
        assertEquals("private, no-cache", download.getHeader("Cache-Control"));
        assertEquals(256, download.getContentLength());
    }

    @Test
    void testAFormWithoutAFileFieldUploadsNothing() {
        var plain = admin(admin -> admin.entity(rifetestmodels.CrudSubscriber.class, e -> e.slug("subscribers")));
        var add = plain.doRequest("/admin/subscribers/add").getText();
        assertTrue(add.contains("<form class=\"crud-form\" method=\"post\" action=\"http://localhost/admin/subscribers/add\">"), add);
    }

    @Test
    void testChoosingNoFileKeepsTheStoredOne() {
        var id = addDocument("Kept", everyByte());
        var conversation = documents();
        var saved = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Renamed"));
        assertEquals(302, saved.getStatus(), saved.getText());
        var stored = documents_.restore(id);
        assertEquals("Renamed", stored.getTitle());
        assertArrayEquals(everyByte(), stored.getContent());
    }

    @Test
    void testAChosenFileReplacesTheStoredOne() {
        var id = addDocument("Replaced", everyByte());
        var conversation = documents();
        conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Replaced")
            .file("content", upload("new.bin", new byte[]{1, 2, 3})));
        assertArrayEquals(new byte[]{1, 2, 3}, documents_.restore(id).getContent());
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAStoredFileCanBeRemovedUnlessItsRequired(Datasource datasource) {
        install(datasource);
        var id = addDocument("Removed", everyByte());
        var conversation = documents();
        // an optional file that isn't chosen stores none
        var added = conversation.doRequest("/admin/crudDocument/add", post().parameter("title", "Without"));
        assertEquals(302, added.getStatus(), added.getText());
        assertNull(documents_.restoreFirst(documents_.getRestoreQuery().where("title", "=", "Without")).getContent());

        var edit = conversation.doRequest("/admin/crudDocument/edit/" + id).getText();
        assertTrue(edit.contains("<label class=\"crud-fileremove\"><input type=\"checkbox\" class=\"crud-checkbox\" name=\"crudRemove\" value=\"content\" aria-label=\"Remove the stored file of Content\"> Remove the stored file</label>"), edit);
        conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Removed")
            .parameter("crudRemove", "content"));
        assertNull(documents_.restore(id).getContent());
        assertFalse(conversation.doRequest("/admin/crudDocument/edit/" + id).getText().contains("crud-filecurrent"));

        // a file that's chosen at the same time is what's kept
        conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Removed")
            .parameter("crudRemove", "content")
            .file("content", upload("new.bin", new byte[]{7})));
        assertArrayEquals(new byte[]{7}, documents_.restore(id).getContent());

        var receipt = addReceipt("Required", new byte[]{1}, null);
        var receipt_edit = conversation.doRequest("/admin/crudReceipt/edit/" + receipt).getText();
        assertTrue(receipt_edit.contains("A file of 1 byte is stored."), receipt_edit);
        assertFalse(receipt_edit.contains("crud-fileremove"), receipt_edit);
        // a removal that the form never offered can't empty it
        var forged = conversation.doRequest("/admin/crudReceipt/edit/" + receipt, post()
            .parameter("label", "Required")
            .parameter("crudRemove", "scan")).getText();
        assertTrue(forged.contains("Scan is required."), forged);
        assertArrayEquals(new byte[]{1}, receipts_.restore(receipt).getScan());
    }

    @Test
    void testARequiredFileOnlyHasToBeChosenWhenAdding() {
        var conversation = documents();
        var add = conversation.doRequest("/admin/crudReceipt/add").getText();
        assertTrue(add.contains("<input type=\"file\" class=\"crud-file\" id=\"crud-scan\" name=\"scan\" required>"), add);
        var refused = conversation.doRequest("/admin/crudReceipt/add", post().parameter("label", "Missing")).getText();
        assertTrue(refused.contains("Scan is required."), refused);
        assertEquals(0, receipts_.count());

        var id = addReceipt("Stored", new byte[]{1}, null);
        var edit = conversation.doRequest("/admin/crudReceipt/edit/" + id).getText();
        assertTrue(edit.contains("<input type=\"file\" class=\"crud-file\" id=\"crud-scan\" name=\"scan\" aria-describedby=\"crud-scan-current\">"), edit);
    }

    @Test
    void testAFileThatsTooLargeIsRefused() {
        var limit = RifeConfig.engine().getFileUploadSizeLimit();
        RifeConfig.engine().setFileUploadSizeLimit(10);
        try {
            var store = attachments();
            var conversation = attached(store);
            var refused = conversation.doRequest("/admin/crudDocument/add", post()
                .parameter("title", "Large")
                .file("content", upload("large.bin", everyByte()))
                .file("attachment", upload("large.txt", everyByte()))).getText();
            assertTrue(refused.contains("Content is larger than the 10 bytes that can be uploaded."), refused);
            assertTrue(refused.contains("Attachment is larger than the 10 bytes that can be uploaded."), refused);
            assertEquals(0, documents_.count());
            assertEquals(List.of(), store.calls);
        } finally {
            RifeConfig.engine().setFileUploadSizeLimit(limit);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAFileStoreKeepsTheFileElsewhere(Datasource datasource) {
        install(datasource);
        var store = attachments();
        var conversation = attached(store);
        var add = conversation.doRequest("/admin/crudDocument/add").getText();
        assertTrue(add.contains("<input type=\"file\" class=\"crud-file\" id=\"crud-attachment\" name=\"attachment\">"), add);

        var added = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Uploaded")
            .file("attachment", upload("notes.txt", new byte[]{65, 66})));
        assertEquals(302, added.getStatus(), added.getText());
        var document = documents_.restore().get(0);
        // the file is stored once the row is written, which gives it its
        // identifier
        assertEquals(List.of("check notes.txt", "store " + document.getId()), store.calls);
        assertEquals("notes.txt", document.getAttachment());
        assertArrayEquals(new byte[]{65, 66}, store.files.get(document.getId()));

        var edit = conversation.doRequest("/admin/crudDocument/edit/" + document.getId()).getText();
        assertTrue(edit.contains("<div class=\"crud-filecurrent\" id=\"crud-attachment-current\">Stored: notes.txt <a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/attachment/" + document.getId() + "\" aria-label=\"Download Attachment\">Download</a></div>"), edit);
        assertTrue(edit.contains("name=\"crudRemove\" value=\"attachment\""), edit);

        var download = conversation.doRequest("/admin/crudDocument/file/attachment/" + document.getId());
        assertEquals(200, download.getStatus());
        assertArrayEquals(new byte[]{65, 66}, download.getBytes());
        assertEquals("nosniff", download.getHeader("X-Content-Type-Options"));

        // choosing no file doesn't run it, and keeps what it set
        conversation.doRequest("/admin/crudDocument/edit/" + document.getId(), post().parameter("title", "Kept"));
        assertEquals(3, store.calls.size());
        assertEquals("notes.txt", documents_.restore(document.getId()).getAttachment());

        // a chosen file replaces the stored one in place
        conversation.doRequest("/admin/crudDocument/edit/" + document.getId(), post().parameter("title", "Kept")
            .file("attachment", upload("other.txt", new byte[]{67})));
        assertEquals(List.of("check other.txt", "store " + document.getId()), store.calls.subList(3, 5));
        assertEquals("other.txt", documents_.restore(document.getId()).getAttachment());
        assertArrayEquals(new byte[]{67}, store.files.get(document.getId()));
    }

    @Test
    void testARefusedSubmissionStoresNoFile() {
        var store = attachments();
        var conversation = attached(store);
        var refused = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        assertTrue(refused.contains("Title is required."), refused);
        assertEquals(List.of("check notes.txt"), store.calls);
        assertEquals(0, documents_.count());

        var id = addDocument("Stored", null);
        refused = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "x".repeat(61))
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        assertTrue(refused.contains("Title can be at most 60 characters long."), refused);
        assertEquals(List.of("check notes.txt", "check notes.txt"), store.calls);
        assertNull(documents_.restore(id).getAttachment());
        assertTrue(store.files.isEmpty());
    }

    @Test
    void testAFileStoreRefusesAFileWithItsOwnMessage() {
        var store = attachments();
        store.refusal = "An attachment can be 8 MB at most.";
        var conversation = attached(store);
        var refused = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Refused")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        assertTrue(refused.contains("An attachment can be 8 MB at most."), refused);
        assertFalse(refused.contains("Attachment isn't accepted."), refused);
        assertEquals(List.of("check notes.txt"), store.calls);
        assertEquals(0, documents_.count());
    }

    @Test
    void testALongValueOfAFileStoreIsntReportedAsTooLarge() {
        var store = new Store<CrudDocument>(CrudDocument::getId, (document, name) -> document.setAttachment("x".repeat(101)), CrudDocument::getAttachment);
        var refused = attached(store).doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Long")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        assertTrue(refused.contains("Attachment can be at most 100 characters long."), refused);
        assertFalse(refused.contains("can be uploaded"), refused);
        assertEquals(0, documents_.count());
    }

    @Test
    void testALabelIsPutInLowercaseInTheLanguageOfItsText() {
        var store = attachments();
        store.failsToStore = true;
        var conversation = admin(admin -> admin
            .locale(c -> java.util.Locale.forLanguageTag("tr"))
            .entity(CrudDocument.class, e -> e.label("Invoice").fileStore("attachment", store)));
        var refused = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Lost")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        // the text is English, whatever the language of the request
        assertTrue(refused.contains("so this invoice hasn't been added."), refused);
    }

    @Test
    void testATextThatATranslationLeavesToItsBaseFileIsInTheDefaultLanguage() {
        var store = attachments();
        store.failsToStore = true;
        var conversation = admin(admin -> admin
            .texts("rife.crud.texts.Reworded")
            .locale(c -> java.util.Locale.forLanguageTag("tr"))
            .entity(CrudDocument.class, e -> e.label("Invoice").fileStore("attachment", store)));
        var refused = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Lost")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        assertTrue(refused.contains("couldn't be kept, so this invoice hasn't been added."), refused);
    }

    @Test
    void testAFileThatCantBeStoredTakesTheSubmissionBack() {
        var store = attachments();
        store.failsToStore = true;
        var conversation = attached(store);
        var refused = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Lost")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        assertTrue(refused.contains("Attachment couldn't be stored, so this cruddocument hasn't been added."), refused);
        assertEquals(0, documents_.count());

        var id = addDocument("Kept", null);
        refused = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Changed")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
        assertTrue(refused.contains("Attachment couldn't be stored, so this cruddocument hasn't been updated."), refused);
        assertEquals("Kept", documents_.restore(id).getTitle());
        assertNull(documents_.restore(id).getAttachment());
    }

    @Test
    void testAFileThatCantBeStoredTakesBackATransactionAroundTheRequest() {
        var store = attachments();
        store.failsToStore = true;
        var conversation = attached(store);
        var id = addDocument("Kept", null);
        new DbQueryManager(datasource_).inTransaction(() -> {
            var refused = conversation.doRequest("/admin/crudDocument/add", post()
                .parameter("title", "Lost")
                .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
            assertTrue(refused.contains("Attachment couldn't be stored, so this cruddocument hasn't been added."), refused);
        });
        assertEquals(1, documents_.count());

        new DbQueryManager(datasource_).inTransaction(() -> {
            var refused = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
                .parameter("title", "Changed")
                .file("attachment", upload("notes.txt", new byte[]{65}))).getText();
            assertTrue(refused.contains("Attachment couldn't be stored, so this cruddocument hasn't been updated."), refused);
        });
        assertEquals("Kept", documents_.restore(id).getTitle());

        var slides = new Store<CrudSlide>(CrudSlide::getId, (slide, name) -> slide.setImage(new byte[]{9}), CrudSlide::getImage);
        slides.failsToStore = true;
        var ordered = admin(admin -> admin.entity(CrudSlide.class, e -> e.fileStore("image", slides)));
        new DbQueryManager(datasource_).inTransaction(() -> {
            var refused = ordered.doRequest("/admin/crudSlide/add", post()
                .parameter("title", "Lost")
                .file("image", upload("first.png", new byte[]{1}))).getText();
            assertTrue(refused.contains("Image couldn't be stored, so this crudslide hasn't been added."), refused);
        });
        assertEquals(0, slides_.count());
    }

    public static class Counted extends rife.validation.MetaData {
        private int id_ = -1;
        private long size_ = 0;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("size").file(true));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setSize(long size) { size_ = size; }
        public long getSize() { return size_; }
    }

    @Test
    void testAFileStoreNeedsAPropertyThatCanBeNull() {
        var store = new Store<Counted>(Counted::getId, (counted, name) -> counted.setSize(1), Counted::getSize);
        var e = assertThrows(InvalidPropertyTypeException.class, () -> new CrudAdmin(datasource_).entity(Counted.class, o -> o
            .fileStore("size", store)));
        assertEquals("file store", e.getRole());
    }

    @Test
    void testAnOrderedEntityStoresItsFilesInsideTheTransaction() {
        var store = new Store<CrudSlide>(CrudSlide::getId, (slide, name) -> slide.setImage(new byte[]{9}), slide -> slide.getImage() == null ? null : slide.getImage().length);
        var conversation = admin(admin -> admin.entity(CrudSlide.class, e -> e.fileStore("image", store)));
        var added = conversation.doRequest("/admin/crudSlide/add", post()
            .parameter("title", "First")
            .file("image", upload("first.png", new byte[]{1, 2})));
        assertEquals(302, added.getStatus(), added.getText());
        var slide = slides_.restore().get(0);
        assertEquals(List.of("check first.png", "store " + slide.getId()), store.calls);
        assertArrayEquals(new byte[]{1, 2}, store.files.get(slide.getId()));

        store.failsToStore = true;
        var refused = conversation.doRequest("/admin/crudSlide/add", post()
            .parameter("title", "Second")
            .file("image", upload("second.png", new byte[]{3}))).getText();
        assertTrue(refused.contains("Image couldn't be stored, so this crudslide hasn't been added."), refused);
        assertEquals(1, slides_.count());

        refused = conversation.doRequest("/admin/crudSlide/edit/" + slide.getId(), post()
            .parameter("title", "Changed")
            .file("image", upload("third.png", new byte[]{4}))).getText();
        assertTrue(refused.contains("Image couldn't be stored, so this crudslide hasn't been updated."), refused);
        assertEquals("First", slides_.restore(slide.getId()).getTitle());

        store.failsToStore = false;
        var edited = conversation.doRequest("/admin/crudSlide/edit/" + slide.getId(), post()
            .parameter("title", "Changed")
            .file("image", upload("third.png", new byte[]{4})));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertArrayEquals(new byte[]{4}, store.files.get(slide.getId()));
    }

    @Test
    void testRemovingAFileRemovesItFromTheStoreOnceItsCommitted() {
        var store = attachments();
        var conversation = attached(store);
        conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Removed")
            .file("attachment", upload("notes.txt", new byte[]{65})));
        var id = documents_.restore().get(0).getId();

        // a refused edit removes nothing
        conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "")
            .parameter("crudRemove", "attachment"));
        assertEquals(2, store.calls.size());
        assertEquals("notes.txt", documents_.restore(id).getAttachment());

        var removed = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Removed")
            .parameter("crudRemove", "attachment"));
        assertEquals(302, removed.getStatus(), removed.getText());
        // it's told what the row kept before
        assertEquals(List.of("check notes.txt", "store " + id, "remove " + id + " notes.txt"), store.calls);
        assertNull(documents_.restore(id).getAttachment());
        assertTrue(store.files.isEmpty());

        // with nothing stored, there's nothing to remove
        conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Removed")
            .parameter("crudRemove", "attachment"));
        assertEquals(3, store.calls.size());
    }

    @Test
    void testAFailedRemovalIsReported() {
        var store = attachments();
        store.failsToRemove = true;
        var conversation = attached(store);
        conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Failing")
            .file("attachment", upload("notes.txt", new byte[]{65})));
        var id = documents_.restore().get(0).getId();
        var removed = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Failing")
            .parameter("crudRemove", "attachment"));
        assertEquals(302, removed.getStatus(), removed.getText());
        assertTrue(conversation.doRequest(removed.getHeader("Location")).getText().contains("CrudDocument &quot;Failing&quot; has been updated, but the work that follows it failed."));
        assertNull(documents_.restore(id).getAttachment());
    }

    @Test
    void testDeletingAnInstanceRemovesItsFile() {
        var store = attachments();
        var conversation = attached(store);
        conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Deleted")
            .file("attachment", upload("notes.txt", new byte[]{65})));
        var id = documents_.restore().get(0).getId();
        var empty = addDocument("Empty", null);

        assertEquals(302, conversation.doRequest("/admin/crudDocument/delete/" + id, post()).getStatus());
        assertEquals(List.of("check notes.txt", "store " + id, "remove " + id + " notes.txt"), store.calls);
        assertEquals(302, conversation.doRequest("/admin/crudDocument/delete/" + empty, post()).getStatus());
        assertEquals(3, store.calls.size());
        assertEquals(0, documents_.count());
    }

    @Test
    void testADownloadOfAFileStoreChecksItsPermissions() {
        var store = attachments();
        conversationWithFile(store);
        var id = documents_.restore().get(0).getId();
        var locked = admin(admin -> admin.entity(CrudDocument.class, e -> e.fileStore("attachment", store).editable((c, d) -> false)));
        var refused = locked.doRequest("/admin/crudDocument/file/attachment/" + id);
        assertEquals(302, refused.getStatus());
        assertFalse(store.calls.contains("download " + id));

        var empty = addDocument("Empty", null);
        var missing = attached(store).doRequest("/admin/crudDocument/file/attachment/" + empty);
        assertEquals(302, missing.getStatus());
        assertFalse(store.calls.contains("download " + empty));
    }

    private void conversationWithFile(Store<CrudDocument> store) {
        attached(store).doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Downloaded")
            .file("attachment", upload("notes.txt", new byte[]{65})));
    }

    @Test
    void testAFileThatsNeitherBytesNorInAFileStoreIsLeftOut() {
        var conversation = documents();
        var add = conversation.doRequest("/admin/crudDocument/add").getText();
        assertFalse(add.contains("name=\"attachment\""), add);
        var entity = new CrudAdmin(datasource_).entity(CrudDocument.class).getEntities().get(0);
        assertTrue(entity.getUndisplayableProperties().get("attachment").contains("byte[]"), entity.getUndisplayableProperties().toString());
    }

    @Test
    void testAFileStoreIsOnlyForAFile() {
        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .fileStore("nosuch", attachments())));
        var e = assertThrows(NotAFileException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, o -> o
            .fileStore("title", attachments())));
        assertEquals("The property 'title' of bean 'rifetestmodels.CrudDocument' has a file store, while it has no file constraint that makes the form upload a file for it.", e.getMessage());
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAListedFileIsDownloadedFromTheList(Datasource datasource) {
        install(datasource);
        var stored = addDocument("Stored", everyByte());
        var empty = addDocument("Empty", null);
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e.readOnly()));
        CrudDocument.LOADED.set(0);
        var browse = conversation.doRequest("/admin/crudDocument").getText();
        assertEquals(0, CrudDocument.LOADED.get(), "the list");
        assertTrue(browse.contains("<td class=\"crud-col-content crud-type-file\" data-label=\"Content\"><a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/content/" + stored + "\" aria-label=\"Download Content of Stored\">Download</a></td>"), browse);
        assertTrue(browse.contains("<td class=\"crud-col-content crud-type-file\" data-label=\"Content\"></td>"), browse);
        assertFalse(browse.contains("file/content/" + empty), browse);
        // the database can't sort by a file
        assertFalse(browse.contains("crudSort=content"), browse);
        assertTrue(browse.contains("crudSort=title"), browse);

        // whoever sees the list can download it
        var download = conversation.doRequest("/admin/crudDocument/file/content/" + stored);
        assertEquals(200, download.getStatus());
        assertArrayEquals(everyByte(), download.getBytes());
    }

    @Test
    void testTheRowsThatHoldAFileAreAskedForInParts() {
        var stored = new ArrayList<Integer>();
        for (var i = 0; i < 5; i++) {
            stored.add(addDocument("Stored " + i, new byte[]{(byte) i}));
        }
        var empty = addDocument("Empty", null);
        var chunk = CrudBrowse.presenceChunk_;
        // a full part and one that isn't
        CrudBrowse.presenceChunk_ = 4;
        try {
            var browse = documents().doRequest("/admin/crudDocument").getText();
            for (var id : stored) {
                assertTrue(browse.contains("file/content/" + id + "\""), browse);
            }
            assertFalse(browse.contains("file/content/" + empty + "\""), browse);
        } finally {
            CrudBrowse.presenceChunk_ = chunk;
        }
    }

    @Test
    void testAListedFileIsDownloadedFromTheDetails() {
        var stored = addDocument("Stored", everyByte());
        var delete = documents().doRequest("/admin/crudDocument/delete/" + stored).getText();
        assertTrue(delete.contains("<a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/content/" + stored + "\" aria-label=\"Download Content\">Download</a>"), delete);
    }

    @Test
    void testAFileIsOnlyListedWhenAskedFor() {
        var entity = new CrudEntity<>(TestCrudEntity.Pictured.class, new CrudEntityOptions<>());
        assertFalse(entity.getListedProperties().contains("image"), entity.getListedProperties().toString());
        assertTrue(entity.getListedProperties().contains("title"), entity.getListedProperties().toString());
        var listed = new CrudEntity<>(CrudDocument.class, new CrudEntityOptions<>());
        assertTrue(listed.getListedProperties().contains("content"));
        assertEquals("file", listed.valueKind("content"));
        assertFalse(listed.isSortable("content"));
        // nor does a file name an instance
        var slides = new CrudEntity<>(CrudSlide.class, new CrudEntityOptions<>());
        assertEquals("text", slides.valueKind("title"));
        assertEquals("file", slides.valueKind("image"));
    }

    @Test
    void testAFileIsntRenderedAsAValue() {
        assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .column("content", (c, document, value) -> CrudCell.text("file"))));
        assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .details("content")));
        assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .sortBy("content")));
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testOnlyThePagesOfOneInstanceLoadItsFile(Datasource datasource) {
        install(datasource);
        var document = addDocument("Loaded", everyByte());
        for (var i = 0; i < 3; i++) {
            addReceipt("Receipt " + i, new byte[]{1}, document);
        }
        // a receipt that may not be changed keeps the document from being
        // deleted, which every receipt that points at it is checked for
        var conversation = admin(admin -> admin.entity(CrudDocument.class)
            .entity(CrudReceipt.class, e -> e.editable((c, receipt) -> false)));
        CrudDocument.LOADED.set(0);
        CrudReceipt.LOADED.set(0);

        conversation.doRequest("/admin/crudDocument");
        assertEquals(0, CrudDocument.LOADED.get(), "the list");
        // the copy is named from its identifier
        var list = conversation.doRequest("/admin/crudReceipt").getText();
        assertTrue(list.contains("Loaded"), list);
        assertEquals(0, CrudReceipt.LOADED.get(), "the list");
        assertEquals(0, CrudDocument.LOADED.get(), "the names in the list");

        // the select of the documents
        conversation.doRequest("/admin/crudReceipt/add");
        assertEquals(0, CrudDocument.LOADED.get(), "the choices");

        // the receipts that point at the document, named below its form,
        // and the check of whether it can be deleted
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + document).getText();
        assertTrue(edit.contains("Receipt 0"), edit);
        assertEquals(1, CrudDocument.LOADED.get(), "the edited instance");
        var delete = refusal(conversation, "/admin/crudDocument/delete/" + document);
        assertTrue(delete.contains("Receipt 0"), delete);
        assertEquals(0, CrudReceipt.LOADED.get(), "the instances that point at it");

        // and under each bean that shows their table
        var shared = admin(admin -> admin.entity(CrudDocument.class)
            .entity(CrudReceipt.class, e -> e.editable((c, receipt) -> false))
            .entity(SharedReceipt.class, e -> e.table("CrudReceipt").editable((c, receipt) -> false)));
        delete = refusal(shared, "/admin/crudDocument/delete/" + document);
        assertTrue(delete.contains("Receipt 0"), delete);
        assertEquals(0, CrudReceipt.LOADED.get(), "the instances that point at it under another bean");
    }

    public static class SharedReceipt extends CrudReceipt {
    }

    private static String refusal(MockConversation conversation, String url) {
        var response = conversation.doRequest(url);
        assertEquals(302, response.getStatus());
        return conversation.doRequest(response.getHeader("Location")).getText();
    }

    @Test
    void testALinkedInstanceThatAHookSavesKeepsItsFile() {
        var document = addDocument("Linked", everyByte());
        // the hooks get the document that's set as the cover or picked,
        // whole
        var conversation = admin(admin -> admin.entity(CrudDocument.class).entity(CrudBinder.class, e -> e
            .afterAdd((c, binder) -> {
                var cover = binder.getCover();
                cover.setTitle("Used as cover");
                documents_.save(cover);
                var picked = binder.getDocuments().get(0);
                assertArrayEquals(everyByte(), picked.getContent());
            })));
        var added = conversation.doRequest("/admin/crudBinder/add", post()
            .parameter("name", "Binder")
            .parameter("cover", String.valueOf(document))
            .parameter("crudPicks", "documents")
            .parameter("documents", String.valueOf(document)));
        assertEquals(302, added.getStatus(), added.getText());
        assertEquals("Used as cover", documents_.restore(document).getTitle());
        var binder = binders_.restore().get(0);
        assertEquals(document, binder.getCover().getId());
        assertEquals(1, binder.getDocuments().size());
        assertArrayEquals(everyByte(), documents_.restore(document).getContent());
    }

    @Test
    void testARefusedEditStillSaysWhatsStored() {
        var id = addDocument("Stored", everyByte());
        var conversation = documents();
        var refused = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "")
            .file("content", upload("new.bin", new byte[]{1, 2, 3}))).getText();
        assertTrue(refused.contains("Title is required."), refused);
        assertTrue(refused.contains("A file of 256 bytes is stored."), refused);
    }

    @Test
    void testAFileReplacedMeanwhileIsKeptByAnEditThatChoseNone() {
        var id = addDocument("Meanwhile", everyByte());
        var conversation = documents();
        var baseline = baselineOf(conversation.doRequest("/admin/crudDocument/edit/" + id).getText());

        var other = documents_.restore(id);
        other.setContent(new byte[]{9, 9});
        documents_.save(other);
        var saved = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("crudBaseline", baseline)
            .parameter("title", "Renamed"));
        assertEquals(302, saved.getStatus(), saved.getText());
        var stored = documents_.restore(id);
        assertEquals("Renamed", stored.getTitle());
        assertArrayEquals(new byte[]{9, 9}, stored.getContent());

        // what the form does send is still checked
        baseline = baselineOf(conversation.doRequest("/admin/crudDocument/edit/" + id).getText());
        other = documents_.restore(id);
        other.setTitle("Theirs");
        documents_.save(other);
        var conflicted = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("crudBaseline", baseline)
            .parameter("title", "Mine")).getText();
        assertTrue(conflicted.contains("Now stored: Theirs"), conflicted);
        assertFalse(conflicted.contains("crud-content-conflict"), conflicted);

        // a file that's chosen replaces whatever is stored, so it isn't
        // reported as a difference either
        other = documents_.restore(id);
        other.setTitle("Theirs again");
        documents_.save(other);
        conflicted = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("crudBaseline", baseline)
            .parameter("title", "Mine")
            .file("content", upload("mine.bin", new byte[]{5}))).getText();
        assertTrue(conflicted.contains("Now stored: Theirs again"), conflicted);
        assertFalse(conflicted.contains("crud-content-conflict"), conflicted);
    }

    @Test
    void testAFileReplacedWhileAnEditIsSavedIsKept() {
        var id = addDocument("During", everyByte());
        var armed = new java.util.concurrent.atomic.AtomicBoolean();
        // the condition is asked once the edit has read the instance, which
        // is when somebody else replaces the file here
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e.editable((c, document) -> {
            if (armed.getAndSet(false)) {
                var other = documents_.restore(id);
                other.setContent(new byte[]{9, 9});
                documents_.save(other);
            }
            return true;
        })));
        armed.set(true);
        var saved = conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Renamed"));
        assertEquals(302, saved.getStatus(), saved.getText());
        assertEquals("Renamed", documents_.restore(id).getTitle());
        assertArrayEquals(new byte[]{9, 9}, documents_.restore(id).getContent());

        // while a file that's removed or chosen still replaces it
        armed.set(true);
        conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Renamed")
            .file("content", upload("mine.bin", new byte[]{5})));
        assertArrayEquals(new byte[]{5}, documents_.restore(id).getContent());
        armed.set(true);
        conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Renamed")
            .parameter("crudRemove", "content"));
        assertNull(documents_.restore(id).getContent());
    }

    @Test
    void testAFileStoreOfBytesTakesOverTheirColumn() {
        var id = addDocument("Scanned", everyByte());
        var store = new Store<CrudDocument>(CrudDocument::getId, (document, name) -> document.setContent(new byte[]{7}), document -> document.getContent() == null ? null : document.getContent().length);
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e.fileStore("content", store)));
        conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Scanned")
            .file("content", upload("scan.bin", new byte[]{1, 2})));
        assertArrayEquals(new byte[]{7}, documents_.restore(id).getContent());
        assertArrayEquals(new byte[]{1, 2}, store.files.get(id));
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + id).getText();
        assertTrue(edit.contains(">Stored: 1 byte <a class=\"crud-download\" href="), edit);
        assertTrue(edit.contains("name=\"crudRemove\" value=\"content\""), edit);
        // the store downloads it, not the column
        assertArrayEquals(new byte[]{1, 2}, conversation.doRequest("/admin/crudDocument/file/content/" + id).getBytes());
        conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Scanned")
            .parameter("crudRemove", "content"));
        assertNull(documents_.restore(id).getContent());
        assertEquals("remove " + id + " 1", store.calls.get(store.calls.size() - 1));
    }

    @Test
    void testAnUploadedFileIsRemovedAfterTheRequest() {
        var kept = new ArrayList<java.io.File>();
        var store = new Store<CrudDocument>(CrudDocument::getId, CrudDocument::setAttachment, CrudDocument::getAttachment) {
            public void store(rife.engine.Context c, CrudDocument document, rife.engine.UploadedFile file)
            throws java.io.IOException {
                assertTrue(file.getFile().exists());
                kept.add(file.getFile());
                super.store(c, document, file);
            }
        };
        var conversation = attached(store);
        var added = conversation.doRequest("/admin/crudDocument/add", post().parameter("title", "Temporary")
            .file("attachment", upload("notes.txt", new byte[]{65})));
        assertEquals(302, added.getStatus(), added.getText());
        assertEquals(1, kept.size());
        assertFalse(kept.get(0).exists());
    }

    @Test
    void testARefusedEditKeepsTheRemovalTicked() {
        var id = addDocument("Ticked", everyByte());
        var refused = documents().doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "")
            .parameter("crudRemove", "content")).getText();
        assertTrue(refused.contains("Title is required."), refused);
        assertTrue(refused.contains("name=\"crudRemove\" value=\"content\" aria-label=\"Remove the stored file of Content\" checked>"), refused);
        assertArrayEquals(everyByte(), documents_.restore(id).getContent());
    }

    @Test
    void testTheListOfAnOrderedEntityDoesntLoadTheFilesOfTheNeighbours() {
        for (var i = 0; i < 6; i++) {
            var slide = new CrudSlide();
            slide.setTitle("Slide " + i);
            slide.setImage(everyByte());
            slide.setPosition(i);
            slides_.save(slide);
        }
        var conversation = admin(admin -> admin.entity(CrudSlide.class, e -> e
            .pageSize(2).movable((c, slide) -> slide.getTitle().startsWith("Slide"))));
        CrudSlide.LOADED.set(0);
        var list = conversation.doRequest("/admin/crudSlide?crudOffset=2").getText();
        assertTrue(list.contains("Slide 2"), list);
        assertEquals(0, CrudSlide.LOADED.get());
    }

    @Test
    void testInstancesPointingBackOutsideTheAdministrationArentLoadedWithTheirFiles() {
        var document = addDocument("Pointed", everyByte());
        addReceipt("Outside", new byte[]{1}, document);
        var conversation = admin(admin -> admin.entity(CrudDocument.class));
        CrudReceipt.LOADED.set(0);
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + document).getText();
        assertTrue(edit.contains("Receipts"), edit);
        assertEquals(0, CrudReceipt.LOADED.get());
    }

    @Test
    void testAFileStoreSeesTheSubmittedReferences() {
        var document = addDocument("Referenced", null);
        var seen = new ArrayList<CrudDocument>();
        var store = new Store<CrudReceipt>(CrudReceipt::getId, (receipt, name) -> {
            seen.add(receipt.getDocument());
            receipt.setScan(new byte[]{3});
        }, CrudReceipt::getScan);
        var conversation = admin(admin -> admin.entity(CrudDocument.class).entity(CrudReceipt.class, e -> e
            .fileStore("scan", store)));
        var added = conversation.doRequest("/admin/crudReceipt/add", post()
            .parameter("label", "Scanned")
            .parameter("document", String.valueOf(document))
            .file("scan", upload("scan.bin", new byte[]{1})));
        assertEquals(302, added.getStatus(), added.getText());
        assertEquals(document, seen.get(0).getId());
    }

    @Test
    void testAnUploadToAnEntityThatsNotAllowedIsRemoved() throws Exception {
        var directory = java.nio.file.Files.createTempDirectory("crudupload").toFile();
        var previous = RifeConfig.engine().getFileUploadPath();
        RifeConfig.engine().setFileUploadPath(directory.getAbsolutePath());
        try {
            var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e.role("editor")));
            var refused = conversation.doRequest("/admin/crudDocument/add", post()
                .parameter("title", "Refused")
                .file("content", upload("refused.bin", new byte[]{1})));
            assertEquals(403, refused.getStatus());
            assertEquals(List.of(), rife.engine.TestUploadLifecycle.uploads(directory));
        } finally {
            RifeConfig.engine().setFileUploadPath(previous);
            rife.tools.FileUtils.deleteDirectory(directory);
        }
    }

    public static class Sealed extends rife.validation.MetaData {
        private int id_ = -1;
        private String title_ = null;
        private byte[] secret_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("title").listed(true));
            addConstraint(new rife.validation.ConstrainedProperty("secret").file(true).editable(false));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setSecret(byte[] secret) { secret_ = secret; }
        public byte[] getSecret() { return secret_; }
    }

    @Test
    void testAFileThatNoFormEntersIsntDownloaded() {
        var manager = GenericQueryManagerFactory.instance(datasource_, Sealed.class);
        manager.install();
        try {
            var sealed = new Sealed();
            sealed.setTitle("Sealed");
            sealed.setSecret(new byte[]{1});
            var id = manager.save(sealed);
            var conversation = admin(admin -> admin.entity(Sealed.class));
            assertEquals(404, conversation.doRequest("/admin/sealed/file/secret/" + id).getStatus());
            // nor can it be uploaded for
            assertThrows(rife.crud.exceptions.UnenteredPropertyException.class, () -> admin(admin -> admin.entity(Sealed.class, e -> e
                .fileStore("secret", new Store<Sealed>(Sealed::getId, (held, name) -> held.setSecret(new byte[]{2}), Sealed::getSecret)))));
        } finally {
            manager.remove();
        }
    }

    public static class Published extends Sealed {
        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("title").listed(true));
            addConstraint(new rife.validation.ConstrainedProperty("secret").file(true).editable(false).listed(true));
        }
    }

    @Test
    void testAListedFileThatNoFormEntersIsDownloaded() {
        var manager = GenericQueryManagerFactory.instance(datasource_, Published.class);
        manager.install();
        try {
            var published = new Published();
            published.setTitle("Published");
            published.setSecret(new byte[]{1});
            var id = manager.save(published);
            var conversation = admin(admin -> admin.entity(Published.class));
            // the edit form doesn't enter it, so its details show it
            var edit = conversation.doRequest("/admin/published/edit/" + id).getText();
            assertTrue(edit.contains("<a class=\"crud-download\" href=\"http://localhost/admin/published/file/secret/" + id + "\" aria-label=\"Download Secret\">Download</a>"), edit);
            var download = conversation.doRequest("/admin/published/file/secret/" + id);
            assertEquals(200, download.getStatus());
            assertArrayEquals(new byte[]{1}, download.getBytes());
        } finally {
            manager.remove();
        }
    }

    @Test
    void testADownloadOfAFileThatIsntListedNeedsTheEditPage() {
        var slide = new CrudSlide();
        slide.setTitle("Locked");
        slide.setImage(everyByte());
        var id = slides_.save(slide);
        var conversation = admin(admin -> admin.entity(CrudSlide.class, e -> e.editable((c, s) -> false)));
        var browse = conversation.doRequest("/admin/crudSlide").getText();
        assertFalse(browse.contains("file/image"), browse);
        var refused = conversation.doRequest("/admin/crudSlide/file/image/" + id);
        assertEquals(302, refused.getStatus());
        assertTrue(conversation.doRequest(refused.getHeader("Location")).getText().contains("CrudSlide &quot;Locked&quot; can't be edited."));
        assertEquals(200, admin(admin -> admin.entity(CrudSlide.class)).doRequest("/admin/crudSlide/file/image/" + id).getStatus());
    }

    @Test
    void testADownloadOnlyServesAStoredFile() {
        var empty = addDocument("Empty", null);
        var conversation = documents();
        assertEquals(404, conversation.doRequest("/admin/crudDocument/file/title/" + empty).getStatus());
        var missing = conversation.doRequest("/admin/crudDocument/file/content/" + empty);
        assertEquals(302, missing.getStatus());
        assertTrue(conversation.doRequest(missing.getHeader("Location")).getText().contains("CrudDocument &quot;Empty&quot; has no file stored in Content."));
        var gone = conversation.doRequest("/admin/crudDocument/file/content/9999");
        assertEquals(302, gone.getStatus());
        // an entity without stored files has no downloads
        var admin = new CrudAdmin(datasource_).entity(rifetestmodels.CrudSubscriber.class).entity(CrudDocument.class);
        new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
        assertNull(admin.routes(admin.getEntities().get(0)).download);
        assertNotNull(admin.routes(admin.getEntities().get(1)).download);
    }

    @Test
    void testAStoredFileIsShownFromATemplate() {
        var id = addDocument("Shown", everyByte());
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .showFile("content", (c, document, url) -> {
                var t = c.template("crud_templated_file");
                t.setValueEncoded("src", url);
                if (document.getContent().length > 100) {
                    t.setBlock("drawn", "drawn:yes");
                }
                return CrudCell.html(t);
            })));
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + id).getText();
        // the Download link and the Remove checkbox are still added
        assertTrue(edit.contains("<div class=\"crud-filecurrent\" id=\"crud-content-current\"><div class=\"crud-cell-html\"><audio controls src=\"http://localhost/admin/crudDocument/file/content/" + id + "\"></audio><p>The waveform is drawn.</p></div> <a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/content/" + id + "\" aria-label=\"Download Content\">Download</a></div>"), edit);
        assertTrue(edit.contains("name=\"crudRemove\" value=\"content\""), edit);
        // nothing is shown when nothing is stored
        var empty = addDocument("Empty", null);
        assertFalse(conversation.doRequest("/admin/crudDocument/edit/" + empty).getText().contains("<audio"));
    }

    @Test
    void testAStoredFileIsShownAsAnyCell() {
        var store = attachments();
        conversationWithFile(store);
        var id = documents_.restore().get(0).getId();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .showFile("attachment", (c, document, url) -> CrudCell.text("<" + document.getAttachment() + ">"))
            .showFile("content", (c, document, url) -> null)));
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + id).getText();
        assertTrue(edit.contains("<div class=\"crud-filecurrent\" id=\"crud-attachment-current\">&lt;notes.txt&gt; <a class=\"crud-download\" href="), edit);

        var bytes = addDocument("Bytes", everyByte());
        var fallback = conversation.doRequest("/admin/crudDocument/edit/" + bytes).getText();
        assertTrue(fallback.contains(">A file of 256 bytes is stored. <a class=\"crud-download\" href="), fallback);
    }

    @Test
    void testAFileViewIsOnlyForAFileThatsEdited() {
        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .showFile("nosuch", (c, document, url) -> null)));
        var e = assertThrows(NotAFileException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, o -> o
            .showFile("title", (c, document, url) -> null)));
        assertEquals("The property 'title' of bean 'rifetestmodels.CrudDocument' has a file view, while it has no file constraint that makes the form upload a file for it.", e.getMessage());
        assertThrows(rife.crud.exceptions.UnenteredPropertyException.class, () -> new CrudAdmin(datasource_).entity(Sealed.class, o -> o
            .showFile("secret", (c, sealed, url) -> null)));
    }

    public static class Recorded extends rife.validation.MetaData {
        private int id_ = -1;
        private String title_ = null;
        private String recording_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("title").listed(true));
            addConstraint(new rife.validation.ConstrainedProperty("recording").file(true).maxLength(100).listed(true));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setRecording(String recording) { recording_ = recording; }
        public String getRecording() { return recording_; }
    }

    @Test
    void testAListedFileOfAFileStoreIsDownloadedFromTheList() {
        var manager = GenericQueryManagerFactory.instance(datasource_, Recorded.class);
        manager.install();
        try {
            var store = new Store<Recorded>(Recorded::getId, Recorded::setRecording, Recorded::getRecording);
            var conversation = admin(admin -> admin.entity(Recorded.class, e -> e.fileStore("recording", store).editable((c, r) -> false)));
            var recorded = new Recorded();
            recorded.setTitle("Recorded");
            recorded.setRecording("demo.audio");
            var id = manager.save(recorded);
            store.files.put(id, new byte[]{5});
            var silent = new Recorded();
            silent.setTitle("Silent");
            manager.save(silent);

            var browse = conversation.doRequest("/admin/recorded").getText();
            assertTrue(browse.contains("<a class=\"crud-download\" href=\"http://localhost/admin/recorded/file/recording/" + id + "\" aria-label=\"Download Recording of Recorded\">Download</a>"), browse);
            assertEquals(1, browse.split("crud-download").length - 1, browse);
            // seeing the list is enough
            var download = conversation.doRequest("/admin/recorded/file/recording/" + id);
            assertEquals(200, download.getStatus());
            assertArrayEquals(new byte[]{5}, download.getBytes());
            // it isn't listed unless it's asked for, nor sorted by
            var entity = new CrudAdmin(datasource_).entity(Recorded.class, e -> e.fileStore("recording", store)).getEntities().get(0);
            assertFalse(entity.isSortable("recording"));
            assertEquals("file", entity.valueKind("recording"));
            // nor searched, since its column shows nothing to match
            assertEquals(List.of("title"), entity.getSearchableProperties());
            var searched = assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource_).entity(Recorded.class, e -> e
                .fileStore("recording", store).searchAlso("recording")));
            assertEquals("searched property", searched.getRole());
        } finally {
            manager.remove();
        }
    }

    public static class Unlisted extends rife.validation.MetaData {
        private int id_ = -1;
        private String title_ = null;
        private String recording_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("recording").file(true).maxLength(100));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setRecording(String recording) { recording_ = recording; }
        public String getRecording() { return recording_; }
    }

    @Test
    void testAFileOfAFileStoreIsntRenderedAsAValue() {
        var store = new Store<Recorded>(Recorded::getId, Recorded::setRecording, Recorded::getRecording);
        var column = assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource_).entity(Recorded.class, e -> e
            .fileStore("recording", store).column("recording", (c, r, value) -> CrudCell.text(value))));
        assertEquals("column", column.getRole());
        var sort = assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource_).entity(Recorded.class, e -> e
            .fileStore("recording", store).sortBy("recording")));
        assertEquals("sort order", sort.getRole());
        var detail = assertThrows(UndisplayablePropertyException.class, () -> new CrudAdmin(datasource_).entity(Recorded.class, e -> e
            .fileStore("recording", store).details("recording")));
        assertEquals("detail", detail.getRole());

        // nor is it a column that was never asked for
        var unlisted = new CrudAdmin(datasource_).entity(Unlisted.class, e -> e
            .fileStore("recording", new Store<Unlisted>(Unlisted::getId, Unlisted::setRecording, Unlisted::getRecording))).getEntities().get(0);
        assertEquals(List.of("id", "title"), unlisted.getListedProperties());
    }

    @Test
    void testAFileStoreOnlyKeepsWhatItSets() {
        var store = new Store<CrudDocument>(CrudDocument::getId, (document, name) -> {}, CrudDocument::getAttachment);
        attached(store).doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Elsewhere")
            .file("attachment", upload("other.txt", new byte[]{65, 66})));
        var document = documents_.restore().get(0);
        assertNull(document.getAttachment());
        // nothing would point at the file, so it isn't stored
        assertEquals(List.of("check other.txt"), store.calls);

        // what the row keeps stays the same, so the new file was written over
        // the previous one, which isn't let go of
        document.setAttachment("kept.txt");
        documents_.save(document);
        var edited = attached(store).doRequest("/admin/crudDocument/edit/" + document.getId(), post()
            .parameter("title", "Elsewhere")
            .file("attachment", upload("over.txt", new byte[]{67})));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertEquals(List.of("check other.txt", "check over.txt", "store " + document.getId()), store.calls);

        // a check that clears it stores nothing, and the row doesn't keep
        // the previous file anymore
        var clearing = new Store<CrudDocument>(CrudDocument::getId, (cleared, name) -> cleared.setAttachment(null), CrudDocument::getAttachment);
        edited = attached(clearing).doRequest("/admin/crudDocument/edit/" + document.getId(), post()
            .parameter("title", "Elsewhere")
            .file("attachment", upload("gone.txt", new byte[]{68})));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertEquals(List.of("check gone.txt", "remove " + document.getId() + " kept.txt"), clearing.calls);
    }

    @Test
    void testAChosenFileWinsOverRemovingIt() {
        var store = attachments();
        var conversation = attached(store);
        conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Replaced")
            .file("attachment", upload("notes.txt", new byte[]{65})));
        var id = documents_.restore().get(0).getId();
        var replaced = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Replaced")
            .parameter("crudRemove", "attachment")
            .file("attachment", upload("other.txt", new byte[]{66})));
        assertEquals(302, replaced.getStatus(), replaced.getText());
        assertEquals(List.of("check notes.txt", "store " + id, "check other.txt", "store " + id, "replaced " + id + " notes.txt by other.txt"), store.calls);
        assertEquals("other.txt", documents_.restore(id).getAttachment());
        assertArrayEquals(new byte[]{66}, store.files.get(id));
    }

    @Test
    void testAFileIsStoredAfterTheHooksOfTheTransaction() {
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .afterAdd((c, document) -> {
                throw new IllegalStateException("The hook failed.");
            })));
        assertNotEquals(302, conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Hooked")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getStatus());
        assertEquals(List.of("check notes.txt"), store.calls);
        assertEquals(0, documents_.count());

        var id = addDocument("Hooked", null);
        var updating = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .afterUpdate((c, document) -> {
                throw new IllegalStateException("The hook failed.");
            })));
        assertNotEquals(302, updating.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Hooked")
            .file("attachment", upload("notes.txt", new byte[]{65}))).getStatus());
        assertEquals(List.of("check notes.txt", "check notes.txt"), store.calls);

        var slides = new Store<CrudSlide>(CrudSlide::getId, (slide, name) -> slide.setImage(new byte[]{9}), CrudSlide::getImage);
        var ordered = admin(admin -> admin.entity(CrudSlide.class, e -> e
            .fileStore("image", slides)
            .afterAdd((c, slide) -> {
                throw new IllegalStateException("The hook failed.");
            })
            .afterUpdate((c, slide) -> {
                throw new IllegalStateException("The hook failed.");
            })));
        assertNotEquals(302, ordered.doRequest("/admin/crudSlide/add", post()
            .parameter("title", "Hooked")
            .file("image", upload("first.png", new byte[]{1}))).getStatus());
        var slide = new CrudSlide();
        slide.setTitle("Stored");
        var slide_id = slides_.save(slide);
        assertNotEquals(302, ordered.doRequest("/admin/crudSlide/edit/" + slide_id, post()
            .parameter("title", "Hooked")
            .file("image", upload("second.png", new byte[]{2}))).getStatus());
        assertEquals(List.of("check first.png", "check second.png"), slides.calls);
    }

    @Test
    void testAFileThatTheRowStillKeepsIsntRemoved() {
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .prepare((c, document) -> {
                if (null == document.getAttachment()) {
                    document.setAttachment("kept.txt");
                }
            })));
        conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Kept")
            .file("attachment", upload("notes.txt", new byte[]{65})));
        var id = documents_.restore().get(0).getId();
        var edited = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Kept")
            .parameter("crudRemove", "attachment"));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertEquals("kept.txt", documents_.restore(id).getAttachment());
        assertEquals(List.of("check notes.txt", "store " + id), store.calls);
    }

    @Test
    void testARefusedOperationRemovesNoFile() {
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .beforeDelete((c, document) -> "Keep it.")));
        conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Refused")
            .file("attachment", upload("notes.txt", new byte[]{65})));
        var id = documents_.restore().get(0).getId();
        conversation.doRequest("/admin/crudDocument/delete/" + id, post());
        assertEquals(1, documents_.count());

        // an edit that conflicts with one saved meanwhile removes nothing
        var baseline = baselineOf(conversation.doRequest("/admin/crudDocument/edit/" + id).getText());
        var other = documents_.restore(id);
        other.setTitle("Theirs");
        documents_.save(other);
        var conflicted = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("crudBaseline", baseline)
            .parameter("title", "Mine")
            .parameter("crudRemove", "attachment")).getText();
        assertTrue(conflicted.contains("Now stored: Theirs"), conflicted);
        assertEquals("notes.txt", documents_.restore(id).getAttachment());
        assertEquals(List.of("check notes.txt", "store " + id), store.calls);
    }

    @Test
    void testFileSizesReadAsPeopleWriteThem() {
        assertEquals("0 bytes", CrudEntity.fileSize(0, CrudTexts.english()));
        assertEquals("1 byte", CrudEntity.fileSize(1, CrudTexts.english()));
        assertEquals("999 bytes", CrudEntity.fileSize(999, CrudTexts.english()));
        assertEquals("1.0 kB", CrudEntity.fileSize(1000, CrudTexts.english()));
        assertEquals("12 kB", CrudEntity.fileSize(12_345, CrudTexts.english()));
        assertEquals("1.0 MB", CrudEntity.fileSize(999_999, CrudTexts.english()));
        assertEquals("2.5 GB", CrudEntity.fileSize(2_500_000_000L, CrudTexts.english()));
        // a size that rounds up to the next unit or the next precision reads
        // as it would there
        assertEquals("9.9 kB", CrudEntity.fileSize(9_949, CrudTexts.english()));
        // rounded as written, not as the nearest binary number
        assertEquals("1.5 kB", CrudEntity.fileSize(1_450, CrudTexts.english()));
        assertEquals("1.2 kB", CrudEntity.fileSize(1_150, CrudTexts.english()));
        assertEquals("10 kB", CrudEntity.fileSize(9_960, CrudTexts.english()));
        assertEquals("999 kB", CrudEntity.fileSize(999_499, CrudTexts.english()));
        assertEquals("1.0 MB", CrudEntity.fileSize(999_600, CrudTexts.english()));
        assertEquals("1.0 GB", CrudEntity.fileSize(999_949_999, CrudTexts.english()));
    }

    @Test
    void testTheFormsDownloadLinkIsStyledLikeTheListsOne() {
        var id = addDocument("Stored", everyByte());
        var edit = documents().doRequest("/admin/crudDocument/edit/" + id).getText();
        assertTrue(edit.contains("<a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/content/" + id + "\" aria-label=\"Download Content\">Download"), edit);
    }

    @Test
    void testAFilePickerOffersTheTypesItWasGiven() {
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e.fileTypes("content", "image/png", ".jpg")));
        var add = conversation.doRequest("/admin/crudDocument/add").getText();
        assertTrue(add.contains("<input type=\"file\" class=\"crud-file\" id=\"crud-content\" name=\"content\" accept=\"image/png,.jpg\">"), add);
        var id = addDocument("Stored", everyByte());
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + id).getText();
        assertTrue(edit.contains("name=\"content\" accept=\"image/png,.jpg\""), edit);
    }

    @Test
    void testFileTypesAreOnlyForAFileThatsEntered() {
        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .fileTypes("nosuch", "image/png")));
        var e = assertThrows(NotAFileException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, o -> o
            .fileTypes("title", "image/png")));
        assertEquals("The property 'title' of bean 'rifetestmodels.CrudDocument' has a list of file types, while it has no file constraint that makes the form upload a file for it.", e.getMessage());
        assertThrows(rife.crud.exceptions.UnenteredPropertyException.class, () -> new CrudAdmin(datasource_).entity(Sealed.class, o -> o
            .fileTypes("secret", "image/png")));
        assertThrows(IllegalArgumentException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, o -> o
            .fileTypes("content")));
        assertThrows(IllegalArgumentException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, o -> o
            .fileTypes("content", "image/png", " ")));
    }

    @Test
    void testARefusedFormSaysToChooseTheFileAgain() {
        var store = attachments();
        var conversation = attached(store);
        var refused = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "")
            .file("content", upload("chosen.bin", new byte[]{1, 2, 3}))).getText();
        assertTrue(refused.contains("Title is required."), refused);
        assertTrue(refused.contains("<input type=\"file\" class=\"crud-file\" id=\"crud-content\" name=\"content\" aria-describedby=\"crud-content-again\"><p class=\"crud-fileagain\" id=\"crud-content-again\">The browser doesn't keep a chosen file, so choose it again before saving.</p>"), refused);
        assertTrue(refused.contains("id=\"crud-attachment\" name=\"attachment\">"), refused);
        assertFalse(refused.contains("crud-attachment-again"), refused);

        var id = addDocument("Stored", everyByte());
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "")
            .file("content", upload("chosen.bin", new byte[]{1, 2, 3}))).getText();
        assertTrue(edit.contains("aria-describedby=\"crud-content-current crud-content-again\""), edit);
        assertTrue(edit.contains("id=\"crud-content-again\""), edit);
        assertFalse(conversation.doRequest("/admin/crudDocument/edit/" + id).getText().contains("crud-content-again"));

        // a file that was refused has its own error instead
        store.refusal = "Not this one.";
        var rejected = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Titled")
            .file("attachment", upload("chosen.txt", new byte[]{1, 2, 3}))).getText();
        assertTrue(rejected.contains("Not this one."), rejected);
        assertFalse(rejected.contains("crud-attachment-again"), rejected);
    }

    @Test
    void testAFileThatAHookClearsIsRemoved() {
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .prepare((c, document) -> {
                if ("Cleared".equals(document.getTitle())) {
                    document.setAttachment(null);
                }
            })));
        var document = new CrudDocument();
        document.setTitle("Kept");
        document.setAttachment("kept.txt");
        var id = documents_.save(document);
        var edited = conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Kept"));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertEquals(List.of(), store.calls);
        edited = conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Cleared"));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertNull(documents_.restore(id).getAttachment());
        assertEquals(List.of("remove " + id + " kept.txt"), store.calls);
    }

    @Test
    void testAFileThatOnlyTheInstanceLetGoOfIsntRemoved() {
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .afterUpdate((c, document) -> document.setAttachment(null))));
        var document = new CrudDocument();
        document.setTitle("Kept");
        document.setAttachment("kept.txt");
        var id = documents_.save(document);
        var edited = conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Kept"));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertEquals("kept.txt", documents_.restore(id).getAttachment());
        assertEquals(List.of(), store.calls);
    }

    @Test
    void testTheRowDecidesWhatsStoredAfterTheHooks() {
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .afterAdd((c, document) -> document.setAttachment(null))
            .afterUpdate((c, document) -> document.setAttachment("Put back".equals(document.getTitle()) ? "elsewhere.txt" : null))));

        var added = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Added")
            .file("attachment", upload("first.txt", new byte[]{1})));
        assertEquals(302, added.getStatus(), added.getText());
        var id = documents_.restore().get(0).getId();
        assertEquals("first.txt", documents_.restore(id).getAttachment());
        assertEquals(List.of("check first.txt", "store " + id), store.calls);

        store.calls.clear();
        var edited = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Replaced")
            .file("attachment", upload("second.txt", new byte[]{2})));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertEquals("second.txt", documents_.restore(id).getAttachment());
        assertEquals(List.of("check second.txt", "store " + id, "replaced " + id + " first.txt by second.txt"), store.calls);

        store.calls.clear();
        edited = conversation.doRequest("/admin/crudDocument/edit/" + id, post()
            .parameter("title", "Put back")
            .parameter("crudRemove", "attachment"));
        assertEquals(302, edited.getStatus(), edited.getText());
        assertNull(documents_.restore(id).getAttachment());
        assertEquals(List.of("remove " + id + " second.txt"), store.calls);
    }

    @Test
    void testTheRowThatWasWrittenDecidesWhateverIdentifierAHookLeft() {
        var other = new CrudDocument();
        other.setTitle("Other");
        var other_id = documents_.save(other);
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .afterAdd((c, document) -> document.setId(other_id))));
        var added = conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Added")
            .file("attachment", upload("first.txt", new byte[]{1})));
        assertEquals(302, added.getStatus(), added.getText());
        var added_id = documents_.restore().stream().filter(d -> "Added".equals(d.getTitle())).findFirst().orElseThrow().getId();
        assertEquals("first.txt", documents_.restore(added_id).getAttachment());
        assertEquals(List.of("check first.txt", "store " + added_id), store.calls);
        assertNull(documents_.restore(other_id).getAttachment());
    }

    public static class Waved extends rife.validation.MetaData {
        private int id_ = -1;
        private String title_ = null;
        private String recording_ = null;
        private String waveform_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("title"));
            addConstraint(new rife.validation.ConstrainedProperty("recording").file(true).maxLength(100));
            addConstraint(new rife.validation.ConstrainedProperty("waveform").editable(false));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setRecording(String recording) { recording_ = recording; }
        public String getRecording() { return recording_; }
        public void setWaveform(String waveform) { waveform_ = waveform; }
        public String getWaveform() { return waveform_; }
    }

    @Test
    void testWhatACheckSetsOutsideTheFormIsKept() {
        var manager = GenericQueryManagerFactory.instance(datasource_, Waved.class);
        manager.install();
        try {
            var store = new Store<Waved>(Waved::getId, (waved, name) -> {
                waved.setRecording(name);
                waved.setWaveform("wave of " + name);
            }, Waved::getRecording);
            var conversation = admin(admin -> admin.entity(Waved.class, e -> e.fileStore("recording", store)));
            var added = conversation.doRequest("/admin/waved/add", post()
                .parameter("title", "Take")
                .file("recording", upload("first.wav", new byte[]{1})));
            assertEquals(302, added.getStatus(), added.getText());
            var id = manager.restore().get(0).getId();
            assertEquals("wave of first.wav", manager.restore(id).getWaveform());

            var edited = conversation.doRequest("/admin/waved/edit/" + id, post()
                .parameter("title", "Take")
                .file("recording", upload("second.wav", new byte[]{2})));
            assertEquals(302, edited.getStatus(), edited.getText());
            assertEquals("second.wav", manager.restore(id).getRecording());
            assertEquals("wave of second.wav", manager.restore(id).getWaveform());

            // an edit that chose no file leaves it as it's stored
            var waved = manager.restore(id);
            waved.setWaveform("stored meanwhile");
            manager.save(waved);
            edited = conversation.doRequest("/admin/waved/edit/" + id, post().parameter("title", "Renamed"));
            assertEquals(302, edited.getStatus(), edited.getText());
            assertEquals("Renamed", manager.restore(id).getTitle());
            assertEquals("stored meanwhile", manager.restore(id).getWaveform());
        } finally {
            manager.remove();
        }
    }

    public static class Capped extends rife.validation.MetaData {
        private int id_ = -1;
        private byte[] content_ = null;

        public void activateMetaData() {
            addConstraint(new rife.validation.ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new rife.validation.ConstrainedProperty("content").file(true).minLength(2).maxLength(2));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setContent(byte[] content) { content_ = content; }
        public byte[] getContent() { return content_; }
    }

    @Test
    void testAFileLargerThanItsPropertyAllowsIsRefused() {
        var manager = GenericQueryManagerFactory.instance(datasource_, Capped.class);
        manager.install();
        try {
            var conversation = admin(admin -> admin.entity(Capped.class));
            var refused = conversation.doRequest("/admin/capped/add", post()
                .file("content", upload("large.bin", new byte[3]))).getText();
            assertTrue(refused.contains("Content can be 2 bytes at most."), refused);
            assertEquals(0, manager.count());
            refused = conversation.doRequest("/admin/capped/add", post()
                .file("content", upload("small.bin", new byte[1]))).getText();
            assertTrue(refused.contains("Content has to be at least 2 bytes."), refused);
            assertEquals(0, manager.count());
            // a byte is no number whose digits would be counted
            var added = conversation.doRequest("/admin/capped/add", post()
                .file("content", upload("small.bin", new byte[]{100, 100})));
            assertEquals(302, added.getStatus(), added.getText());
            assertEquals(2, manager.restore().get(0).getContent().length);

            // a file that's larger than what can be uploaded says so
            var limit = RifeConfig.engine().getFileUploadSizeLimit();
            RifeConfig.engine().setFileUploadSizeLimit(1);
            try {
                refused = conversation.doRequest("/admin/capped/add", post()
                    .file("content", upload("large.bin", new byte[3]))).getText();
                assertTrue(refused.contains("Content is larger than the 1 byte that can be uploaded."), refused);
            } finally {
                RifeConfig.engine().setFileUploadSizeLimit(limit);
            }

            // the administration can have its own limit
            var limited = admin(admin -> {
                admin.uploads(u -> u.sizeLimit(2));
                admin.entity(Capped.class);
            });
            refused = limited.doRequest("/admin/capped/add", post()
                .file("content", upload("large.bin", new byte[3]))).getText();
            assertTrue(refused.contains("Content is larger than the 2 bytes that can be uploaded."), refused);
        } finally {
            manager.remove();
        }
    }

    private static String fileBaselineOf(String page, String property) {
        var baseline = Pattern.compile("name=\"crudFileBaseline\" value=\"(" + property + ":[0-9a-f]+)\"").matcher(page);
        assertTrue(baseline.find(), page);
        return baseline.group(1);
    }

    private static MockRequest resubmitted(String page) {
        return post()
            .parameter("crudBaseline", baselineOf(page))
            .parameter("crudFileBaseline", fileBaselineOf(page, "attachment"));
    }

    private int storeAttachment(int id, String attachment) {
        var document = documents_.restore(id);
        document.setAttachment(attachment);
        return documents_.save(document);
    }

    @Test
    void testAFileStoreThatKeptNothingMeanwhileSaysSo() {
        var conversation = attached(attachments());
        var document = new CrudDocument();
        document.setTitle("Stored");
        document.setAttachment("first.txt");
        var id = documents_.save(document);
        var url = "/admin/crudDocument/edit/" + id;
        var form = conversation.doRequest(url).getText();
        storeAttachment(id, "");
        var refused = conversation.doRequest(url, resubmitted(form)
            .parameter("title", "Stored")
            .file("attachment", upload("mine.txt", new byte[]{1}))).getText();
        assertTrue(refused.contains("id=\"crud-attachment-conflict\">Now stored: nothing.</p>"), refused);
    }

    @Test
    void testWhatAFileStoreKeptMeanwhileIsSaidInItsOwnText() {
        var store = attachments();
        var conversation = admin(admin -> admin
            .texts("rife.crud.texts.FileStore")
            .entity(CrudDocument.class, e -> e.fileStore("attachment", store)));
        var document = new CrudDocument();
        document.setTitle("Stored");
        document.setAttachment("first.txt");
        var id = documents_.save(document);
        var url = "/admin/crudDocument/edit/" + id;
        var form = conversation.doRequest(url).getText();
        storeAttachment(id, "8f14e45fceea167a5a36dedd4bea2543");
        var refused = conversation.doRequest(url, resubmitted(form)
            .parameter("title", "Stored")
            .file("attachment", upload("mine.txt", new byte[]{1}))).getText();
        assertTrue(refused.contains("id=\"crud-attachment-conflict\">Now stored: another file</p>"), refused);
    }

    @Test
    void testAFileStoredMeanwhileIsntOverwrittenUnknowingly() {
        var store = attachments();
        var conversation = attached(store);
        var document = new CrudDocument();
        document.setTitle("Stored");
        document.setAttachment("first.txt");
        var id = documents_.save(document);
        var url = "/admin/crudDocument/edit/" + id;

        // choosing another file
        var form = conversation.doRequest(url).getText();
        storeAttachment(id, "other.txt");
        var refused = conversation.doRequest(url, resubmitted(form)
            .parameter("title", "Stored")
            .file("attachment", upload("mine.txt", new byte[]{1}))).getText();
        assertTrue(refused.contains("was changed while you were editing it"), refused);
        assertTrue(refused.contains("<p class=\"crud-conflict\" id=\"crud-attachment-conflict\">Now stored: other.txt</p>"), refused);
        assertEquals("other.txt", documents_.restore(id).getAttachment());
        assertEquals(List.of("check mine.txt"), store.calls);
        // saving again overwrites it knowingly
        var saved = conversation.doRequest(url, resubmitted(refused)
            .parameter("title", "Stored")
            .file("attachment", upload("mine.txt", new byte[]{1})));
        assertEquals(302, saved.getStatus(), saved.getText());
        assertEquals("mine.txt", documents_.restore(id).getAttachment());

        // removing it
        form = conversation.doRequest(url).getText();
        storeAttachment(id, "third.txt");
        refused = conversation.doRequest(url, resubmitted(form)
            .parameter("title", "Stored")
            .parameter("crudRemove", "attachment")).getText();
        assertTrue(refused.contains("Now stored: third.txt"), refused);
        assertEquals("third.txt", documents_.restore(id).getAttachment());

        // a form that leaves the file alone keeps whichever one is stored
        form = conversation.doRequest(url).getText();
        storeAttachment(id, "fourth.txt");
        saved = conversation.doRequest(url, resubmitted(form).parameter("title", "Renamed"));
        assertEquals(302, saved.getStatus(), saved.getText());
        assertEquals("Renamed", documents_.restore(id).getTitle());
        assertEquals("fourth.txt", documents_.restore(id).getAttachment());
    }

    @Test
    void testAFileInItsColumnStoredMeanwhileIsntOverwrittenUnknowingly() {
        var id = addDocument("Stored", everyByte());
        var conversation = documents();
        var url = "/admin/crudDocument/edit/" + id;
        var form = conversation.doRequest(url).getText();
        var other = documents_.restore(id);
        other.setContent(new byte[]{1, 2, 3});
        documents_.save(other);
        var refused = conversation.doRequest(url, post()
            .parameter("crudBaseline", baselineOf(form))
            .parameter("crudFileBaseline", fileBaselineOf(form, "content"))
            .parameter("title", "Stored")
            .file("content", upload("mine.bin", new byte[]{9}))).getText();
        assertTrue(refused.contains("<p class=\"crud-conflict\" id=\"crud-content-conflict\">Now stored: a file of 3 bytes</p>"), refused);
        assertArrayEquals(new byte[]{1, 2, 3}, documents_.restore(id).getContent());
    }

    @Test
    void testAFileStoredWhileAnEditIsSubmittedIsStillNoticed() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var proceed = new java.util.concurrent.CountDownLatch(1);
        var store = attachments();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .fileStore("attachment", store)
            .action("hold", "Hold", (c, document) -> {
                entered.countDown();
                try {
                    proceed.await();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                document.setAttachment("other.txt");
                documents_.save(document);
                return null;
            })));
        var document = new CrudDocument();
        document.setTitle("Stored");
        document.setAttachment("first.txt");
        var id = documents_.save(document);
        var form = conversation.doRequest("/admin/crudDocument/edit/" + id).getText();

        var holder = new Thread(() -> conversation.doRequest("/admin/crudDocument/action/hold/" + id, post()));
        holder.start();
        entered.await();
        var response = new rife.test.MockResponse[1];
        var waiting = new Thread(() -> response[0] = conversation.doRequest("/admin/crudDocument/edit/" + id, resubmitted(form)
            .parameter("title", "Stored")
            .file("attachment", upload("mine.txt", new byte[]{1}))));
        waiting.start();
        TestCrudAdmin.awaitWaitingForLock(waiting);
        proceed.countDown();
        holder.join(30_000);
        waiting.join(30_000);

        var refused = response[0].getText();
        assertTrue(refused.contains("Now stored: other.txt"), refused);
        assertEquals("other.txt", documents_.restore(id).getAttachment());
        assertFalse(store.calls.contains("store " + id), store.calls.toString());
    }
}
