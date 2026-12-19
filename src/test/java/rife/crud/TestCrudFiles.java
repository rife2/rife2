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
import rife.crud.exceptions.NotAFileException;
import rife.crud.exceptions.UndisplayablePropertyException;
import rife.crud.exceptions.UnknownPropertyException;
import rife.database.Datasource;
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
        assertTrue(edit.contains("<p class=\"crud-filecurrent\" id=\"crud-content-current\">A file of 256 bytes is stored. <a href=\"http://localhost/admin/crudDocument/file/content/" + stored.getId() + "\">Download<span class=\"crud-hidden\"> Content</span></a></p>"), edit);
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
        assertTrue(edit.contains("<label class=\"crud-fileremove\"><input type=\"checkbox\" class=\"crud-checkbox\" name=\"crudRemove\" value=\"content\"> Remove the stored file<span class=\"crud-hidden\"> of Content</span></label>"), edit);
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
            var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
                .upload("attachment", (c, document, file) -> fail("a file that's too large isn't stored"))));
            var refused = conversation.doRequest("/admin/crudDocument/add", post()
                .parameter("title", "Large")
                .file("content", upload("large.bin", everyByte()))
                .file("attachment", upload("large.txt", everyByte()))).getText();
            assertTrue(refused.contains("Content is larger than the 10 bytes that can be uploaded."), refused);
            assertTrue(refused.contains("Attachment is larger than the 10 bytes that can be uploaded."), refused);
            assertEquals(0, documents_.count());
        } finally {
            RifeConfig.engine().setFileUploadSizeLimit(limit);
        }
    }

    @Test
    void testAnUploadStoresTheFileElsewhere() {
        var stored = new ArrayList<String>();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .upload("attachment", (c, document, file) -> {
                stored.add(file.getName());
                document.setAttachment("files/" + file.getName());
            })));
        var add = conversation.doRequest("/admin/crudDocument/add").getText();
        assertTrue(add.contains("<input type=\"file\" class=\"crud-file\" id=\"crud-attachment\" name=\"attachment\">"), add);

        conversation.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Uploaded")
            .file("attachment", upload("notes.txt", new byte[]{65, 66})));
        assertEquals(List.of("notes.txt"), stored);
        var document = documents_.restore().get(0);
        assertEquals("files/notes.txt", document.getAttachment());

        var edit = conversation.doRequest("/admin/crudDocument/edit/" + document.getId()).getText();
        assertTrue(edit.contains("<p class=\"crud-filecurrent\" id=\"crud-attachment-current\">Stored: files/notes.txt</p>"), edit);

        // choosing no file doesn't run it, and keeps what it set
        conversation.doRequest("/admin/crudDocument/edit/" + document.getId(), post().parameter("title", "Kept"));
        assertEquals(1, stored.size());
        assertEquals("files/notes.txt", documents_.restore(document.getId()).getAttachment());

        // the property only holds what the upload sets, never the content
        // of the file itself
        var elsewhere = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .upload("attachment", (c, d, file) -> stored.add(file.getName()))));
        elsewhere.doRequest("/admin/crudDocument/add", post()
            .parameter("title", "Elsewhere")
            .file("attachment", upload("other.txt", new byte[]{65, 66})));
        assertEquals("other.txt", stored.get(1));
        assertNull(documents_.restoreFirst(documents_.getRestoreQuery().where("title", "=", "Elsewhere")).getAttachment());
    }

    @Test
    void testAFileThatsNeitherBytesNorUploadedIsLeftOut() {
        var conversation = documents();
        var add = conversation.doRequest("/admin/crudDocument/add").getText();
        assertFalse(add.contains("name=\"attachment\""), add);
        var entity = new CrudAdmin(datasource_).entity(CrudDocument.class).getEntities().get(0);
        assertTrue(entity.getUndisplayableProperties().get("attachment").contains("byte[]"), entity.getUndisplayableProperties().toString());
    }

    @Test
    void testAnUploadIsOnlyForAFile() {
        assertThrows(UnknownPropertyException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .upload("nosuch", (c, document, file) -> {
            })));
        assertThrows(NotAFileException.class, () -> new CrudAdmin(datasource_).entity(CrudDocument.class, e -> e
            .upload("title", (c, document, file) -> {
            })));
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
        assertTrue(browse.contains("<td class=\"crud-col-content crud-type-file\" data-label=\"Content\"><a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/content/" + stored + "\">Download<span class=\"crud-hidden\"> Content of Stored</span></a></td>"), browse);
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
        assertTrue(delete.contains("<a class=\"crud-download\" href=\"http://localhost/admin/crudDocument/file/content/" + stored + "\">Download<span class=\"crud-hidden\"> Content</span></a>"), delete);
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
    void testAnUploadOfBytesCanStillBeRemoved() {
        var id = addDocument("Scanned", everyByte());
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .upload("content", (c, document, file) -> document.setContent(new byte[]{7}))));
        conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Scanned")
            .file("content", upload("scan.bin", new byte[]{1, 2})));
        assertArrayEquals(new byte[]{7}, documents_.restore(id).getContent());
        var edit = conversation.doRequest("/admin/crudDocument/edit/" + id).getText();
        assertTrue(edit.contains("name=\"crudRemove\" value=\"content\""), edit);
        conversation.doRequest("/admin/crudDocument/edit/" + id, post().parameter("title", "Scanned")
            .parameter("crudRemove", "content"));
        assertNull(documents_.restore(id).getContent());
    }

    @Test
    void testAnUploadedFileIsRemovedAfterTheRequest() {
        var kept = new ArrayList<java.io.File>();
        var conversation = admin(admin -> admin.entity(CrudDocument.class, e -> e
            .upload("attachment", (c, document, file) -> {
                assertTrue(file.getFile().exists());
                kept.add(file.getFile());
                document.setAttachment("stored");
            })));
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
        assertTrue(refused.contains("name=\"crudRemove\" value=\"content\" checked>"), refused);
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
    void testAnUploadSeesTheSubmittedReferences() {
        var document = addDocument("Referenced", null);
        var seen = new ArrayList<CrudDocument>();
        var conversation = admin(admin -> admin.entity(CrudDocument.class).entity(CrudReceipt.class, e -> e
            .upload("scan", (c, receipt, file) -> {
                seen.add(receipt.getDocument());
                receipt.setScan(new byte[]{3});
            })));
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
            assertEquals(0, directory.listFiles().length);
        } finally {
            RifeConfig.engine().setFileUploadPath(previous);
            directory.delete();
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
                .upload("secret", (c, s, file) -> s.setSecret(new byte[]{2})))));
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
            assertTrue(edit.contains("<a class=\"crud-download\" href=\"http://localhost/admin/published/file/secret/" + id + "\">Download<span class=\"crud-hidden\"> Secret</span></a>"), edit);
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
    void testFileSizesReadAsPeopleWriteThem() {
        assertEquals("0 bytes", CrudEntity.fileSize(0));
        assertEquals("1 byte", CrudEntity.fileSize(1));
        assertEquals("999 bytes", CrudEntity.fileSize(999));
        assertEquals("1.0 kB", CrudEntity.fileSize(1000));
        assertEquals("12 kB", CrudEntity.fileSize(12_345));
        assertEquals("1.0 MB", CrudEntity.fileSize(999_999));
        assertEquals("2.5 GB", CrudEntity.fileSize(2_500_000_000L));
        // a size that rounds up to the next unit or the next precision reads
        // as it would there
        assertEquals("9.9 kB", CrudEntity.fileSize(9_949));
        assertEquals("10 kB", CrudEntity.fileSize(9_960));
        assertEquals("999 kB", CrudEntity.fileSize(999_499));
        assertEquals("1.0 MB", CrudEntity.fileSize(999_600));
        assertEquals("1.0 GB", CrudEntity.fileSize(999_949_999));
    }
}
