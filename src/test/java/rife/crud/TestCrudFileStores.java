/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.database.Datasource;
import rife.database.TestDatasources;
import rife.database.exceptions.RollbackException;
import rife.database.querymanagers.generic.GenericQueryManager;
import rife.database.querymanagers.generic.GenericQueryManagerFactory;
import rife.engine.Context;
import rife.engine.RequestMethod;
import rife.engine.Site;
import rife.engine.UploadedFile;
import rife.test.MockConversation;
import rife.test.MockFileUpload;
import rife.test.MockRequest;
import rife.tools.StringUtils;
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

// file stores written the way an application would write them, each kept
// somewhere else, to see the administration work with what they need
public class TestCrudFileStores {
    public static class Paper extends MetaData {
        private int id_ = -1;
        private String title_ = null;
        private String scan_ = null;
        private String signature_ = null;

        public void activateMetaData() {
            addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
            addConstraint(new ConstrainedProperty("title").notNull(true).notEmpty(true).maxLength(60).listed(true));
            addConstraint(new ConstrainedProperty("scan").file(true).maxLength(200));
            addConstraint(new ConstrainedProperty("signature").file(true).maxLength(200));
        }

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setTitle(String title) { title_ = title; }
        public String getTitle() { return title_; }
        public void setScan(String scan) { scan_ = scan; }
        public String getScan() { return scan_; }
        public void setSignature(String signature) { signature_ = signature; }
        public String getSignature() { return signature_; }
    }

    public static class PaperFile {
        private int id_ = -1;
        private int paperId_ = -1;
        private String name_ = null;
        private byte[] content_ = null;

        public void setId(int id) { id_ = id; }
        public int getId() { return id_; }
        public void setPaperId(int paperId) { paperId_ = paperId; }
        public int getPaperId() { return paperId_; }
        public void setName(String name) { name_ = name; }
        public String getName() { return name_; }
        public void setContent(byte[] content) { content_ = content; }
        public byte[] getContent() { return content_; }
    }

    // a file on disk under the identifier of its paper, which a new file
    // replaces in place, while the row keeps its type; the type is the one
    // the browser sent, which only the short list of image types makes safe
    // to serve, where ProductPhotos in the examples reads it from the file
    static class IdentifiedOnDisk implements CrudFileStore<Paper> {
        private final Path directory_;

        IdentifiedOnDisk(Path directory) {
            directory_ = directory;
        }

        Path file(Paper paper) {
            return directory_.resolve(String.valueOf(paper.getId()));
        }

        public String check(Context c, Paper paper, UploadedFile file) {
            var type = file.getContentType();
            if (!"image/png".equals(type) && !"image/jpeg".equals(type)) {
                return "A scan is a PNG or a JPEG image.";
            }
            paper.setScan(type);
            return null;
        }

        public void store(Context c, Paper paper, UploadedFile file)
        throws IOException {
            Files.copy(file.getFile().toPath(), file(paper), StandardCopyOption.REPLACE_EXISTING);
        }

        public void download(Context c, Paper paper)
        throws IOException {
            c.setContentType(paper.getScan());
            Files.copy(file(paper), c.outputStream());
        }

        public void remove(Context c, Paper paper)
        throws IOException {
            Files.deleteIfExists(file(paper));
        }
    }

    // a file on disk under a name of its own, which the row keeps
    static class NamedOnDisk implements CrudFileStore<Paper> {
        private final Path directory_;

        NamedOnDisk(Path directory) {
            directory_ = directory;
        }

        public String check(Context c, Paper paper, UploadedFile file) {
            paper.setScan(UUID.randomUUID() + ".bin");
            return null;
        }

        public void store(Context c, Paper paper, UploadedFile file)
        throws IOException {
            Files.copy(file.getFile().toPath(), directory_.resolve(paper.getScan()));
        }

        public void download(Context c, Paper paper)
        throws IOException {
            c.setContentType("application/octet-stream");
            c.setHeader("Content-Disposition", "attachment");
            Files.copy(directory_.resolve(paper.getScan()), c.outputStream());
        }

        public void remove(Context c, Paper paper)
        throws IOException {
            Files.deleteIfExists(directory_.resolve(paper.getScan()));
        }

        public void replaced(Context c, Paper previous, Paper paper)
        throws IOException {
            remove(c, previous);
        }
    }

    // a file in another table of the same database, whose writes are part of
    // the transaction of the paper
    static class InATable implements CrudFileStore<Paper> {
        private final GenericQueryManager<PaperFile> files_;

        InATable(GenericQueryManager<PaperFile> files) {
            files_ = files;
        }

        public String check(Context c, Paper paper, UploadedFile file) {
            paper.setScan(file.getName());
            return null;
        }

        public void store(Context c, Paper paper, UploadedFile file)
        throws IOException {
            files_.delete(files_.getDeleteQuery().where("paperId", "=", paper.getId()));
            var stored = new PaperFile();
            stored.setPaperId(paper.getId());
            stored.setName(file.getName());
            stored.setContent(Files.readAllBytes(file.getFile().toPath()));
            files_.save(stored);
        }

        public void download(Context c, Paper paper)
        throws IOException {
            var stored = files_.restoreFirst(files_.getRestoreQuery().where("paperId", "=", paper.getId()));
            c.setContentType("application/octet-stream");
            c.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + StringUtils.encodeUrl(stored.getName()));
            c.outputStream().write(stored.getContent());
        }

        public void remove(Context c, Paper paper) {
            files_.delete(files_.getDeleteQuery().where("paperId", "=", paper.getId()));
        }
    }

    // a service elsewhere that keeps the files under a key and serves them
    // from signed links
    static class Bucket {
        final Map<String, byte[]> files = new HashMap<>();
        boolean down = false;
        boolean keepsEverything = false;

        void put(String key, byte[] content)
        throws IOException {
            if (down) {
                throw new IOException("The bucket can't be reached.");
            }
            files.put(key, content);
        }

        void delete(String key)
        throws IOException {
            if (down || keepsEverything) {
                throw new IOException("The bucket can't be reached.");
            }
            files.remove(key);
        }

        String signedUrl(String key) {
            return "https://files.example.com/" + key + "?signature=" + Integer.toHexString(key.hashCode());
        }
    }

    static class InABucket implements CrudFileStore<Paper> {
        private final Bucket bucket_;

        InABucket(Bucket bucket) {
            bucket_ = bucket;
        }

        public String check(Context c, Paper paper, UploadedFile file) {
            paper.setScan("papers/" + UUID.randomUUID());
            return null;
        }

        public void store(Context c, Paper paper, UploadedFile file)
        throws IOException {
            bucket_.put(paper.getScan(), Files.readAllBytes(file.getFile().toPath()));
        }

        public void download(Context c, Paper paper) {
            c.redirect(bucket_.signedUrl(paper.getScan()));
        }

        public void remove(Context c, Paper paper)
        throws IOException {
            bucket_.delete(paper.getScan());
        }

        public void replaced(Context c, Paper previous, Paper paper)
        throws IOException {
            bucket_.delete(previous.getScan());
        }
    }

    public static class OrderedPaper extends Paper {
        private int place_ = -1;

        public void activateMetaData() {
            super.activateMetaData();
            addConstraint(new ConstrainedProperty("place").ordinal(true));
        }

        public void setPlace(int place) { place_ = place; }
        public int getPlace() { return place_; }
    }

    // keeps each file under the identifier, and gives another edit the time
    // to store one while a file is being removed
    static class SlowToRemove<P extends Paper> implements CrudFileStore<P> {
        final Map<Integer, byte[]> files = new java.util.concurrent.ConcurrentHashMap<>();
        final CountDownLatch removing = new CountDownLatch(1);
        final CountDownLatch edited = new CountDownLatch(1);

        public String check(Context c, P paper, UploadedFile file) {
            paper.setScan(file.getContentType());
            return null;
        }

        public void store(Context c, P paper, UploadedFile file)
        throws IOException {
            files.put(paper.getId(), Files.readAllBytes(file.getFile().toPath()));
        }

        public void download(Context c, P paper) {
        }

        public void remove(Context c, P paper)
        throws InterruptedException {
            removing.countDown();
            edited.await(300, TimeUnit.MILLISECONDS);
            files.remove(paper.getId());
        }
    }

    // a store that always fails, for the second file of a submission
    static class Unreachable implements CrudFileStore<Paper> {
        public String check(Context c, Paper paper, UploadedFile file) {
            paper.setSignature(file.getName());
            return null;
        }

        public void store(Context c, Paper paper, UploadedFile file)
        throws IOException {
            throw new IOException("The signatures can't be reached.");
        }

        public void download(Context c, Paper paper) {
        }

        public void remove(Context c, Paper paper) {
        }
    }

    private Datasource datasource_ = TestDatasources.H2;
    private GenericQueryManager<Paper> papers_;
    private GenericQueryManager<PaperFile> files_;

    @TempDir
    Path directory_;

    @BeforeEach
    void setup() {
        install(TestDatasources.H2);
    }

    private void install(Datasource datasource) {
        if (papers_ != null) {
            remove();
        }
        datasource_ = datasource;
        papers_ = GenericQueryManagerFactory.instance(datasource_, Paper.class);
        files_ = GenericQueryManagerFactory.instance(datasource_, PaperFile.class);
        remove();
        papers_.install();
        files_.install();
    }

    @AfterEach
    void tearDown() {
        remove();
    }

    private void remove() {
        try {
            files_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        try {
            papers_.remove();
        } catch (Exception e) {
            // nothing to remove
        }
    }

    private MockConversation admin(CrudEntityBuilder<Paper> options) {
        var admin = new CrudAdmin(datasource_).entity(Paper.class, options);
        return new MockConversation(new Site() {
            public void setup() {
                group("/admin", admin);
            }
        });
    }

    private static MockFileUpload upload(String name, String type, byte[] content) {
        return new MockFileUpload(name, new ByteArrayInputStream(content), type);
    }

    private static MockRequest post() {
        return new MockRequest().method(RequestMethod.POST);
    }

    private int add(MockConversation conversation, String title, MockFileUpload scan) {
        var added = conversation.doRequest("/admin/paper/add", post()
            .parameter("title", title)
            .file("scan", scan));
        assertEquals(302, added.getStatus(), added.getText());
        return papers_.restoreFirst(papers_.getRestoreQuery().where("title", "=", title)).getId();
    }

    private List<String> filesOnDisk()
    throws IOException {
        try (Stream<Path> files = Files.list(directory_)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void testAFileOnDiskUnderItsIdentifier()
    throws IOException {
        var conversation = admin(e -> e
            .fileStore("scan", new IdentifiedOnDisk(directory_))
            .showFile("scan", (c, paper, url) -> CrudCell.html("<img src=\"" + StringUtils.encodeHtml(url) + "\" alt=\"\">")));

        var refused = conversation.doRequest("/admin/paper/add", post()
            .parameter("title", "Refused")
            .file("scan", upload("scan.svg", "image/svg+xml", new byte[]{1}))).getText();
        assertTrue(refused.contains("A scan is a PNG or a JPEG image."), refused);
        var invalid = conversation.doRequest("/admin/paper/add", post()
            .parameter("title", "")
            .file("scan", upload("scan.png", "image/png", new byte[]{1}))).getText();
        assertTrue(invalid.contains("crud-errors"), invalid);
        assertEquals(List.of(), filesOnDisk());

        var id = add(conversation, "Lease", upload("lease.png", "image/png", new byte[]{1, 2}));
        assertEquals(List.of(String.valueOf(id)), filesOnDisk());
        assertEquals("image/png", papers_.restore(id).getScan());

        var edit = conversation.doRequest("/admin/paper/edit/" + id).getText();
        assertTrue(edit.contains("<img src=\"http://localhost/admin/paper/file/scan/" + id + "\" alt=\"\">"), edit);
        var download = conversation.doRequest("/admin/paper/file/scan/" + id);
        assertEquals(200, download.getStatus());
        assertTrue(download.getContentType().startsWith("image/png"), download.getContentType());
        assertArrayEquals(new byte[]{1, 2}, download.getBytes());
        assertEquals("nosniff", download.getHeader("X-Content-Type-Options"));

        // a new file takes the place of the old one, with its own type
        var replaced = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .file("scan", upload("lease.jpg", "image/jpeg", new byte[]{3})));
        assertEquals(302, replaced.getStatus(), replaced.getText());
        assertEquals(List.of(String.valueOf(id)), filesOnDisk());
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(directory_.resolve(String.valueOf(id))));
        assertEquals("image/jpeg", papers_.restore(id).getScan());

        // an edit without a file keeps it
        conversation.doRequest("/admin/paper/edit/" + id, post().parameter("title", "Renamed"));
        assertEquals("image/jpeg", papers_.restore(id).getScan());
        assertEquals(List.of(String.valueOf(id)), filesOnDisk());

        var removed = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Renamed")
            .parameter("crudRemove", "scan"));
        assertEquals(302, removed.getStatus(), removed.getText());
        assertNull(papers_.restore(id).getScan());
        assertEquals(List.of(), filesOnDisk());

        var deleted = add(conversation, "Deed", upload("deed.png", "image/png", new byte[]{4}));
        assertEquals(List.of(String.valueOf(deleted)), filesOnDisk());
        conversation.doRequest("/admin/paper/delete/" + deleted, post());
        assertNull(papers_.restore(deleted));
        assertEquals(List.of(), filesOnDisk());
    }

    @Test
    void testAFileOnDiskThatCantBeWritten()
    throws IOException {
        var blocked = directory_.resolve("blocked");
        Files.write(blocked, new byte[0]);
        var conversation = admin(e -> e.fileStore("scan", new IdentifiedOnDisk(blocked)));
        var refused = conversation.doRequest("/admin/paper/add", post()
            .parameter("title", "Lease")
            .file("scan", upload("lease.png", "image/png", new byte[]{1}))).getText();
        assertTrue(refused.contains("Scan couldn't be stored, so this paper hasn't been added."), refused);
        assertEquals(0, papers_.count());
        assertEquals(List.of("blocked"), filesOnDisk());
    }

    @Test
    void testAFileOnDiskUnderANameOfItsOwn()
    throws IOException {
        var conversation = admin(e -> e.fileStore("scan", new NamedOnDisk(directory_)));
        // a first file has nothing to replace
        var empty = conversation.doRequest("/admin/paper/add", post().parameter("title", "Empty"));
        assertEquals(302, empty.getStatus(), empty.getText());
        var empty_id = papers_.restoreFirst(papers_.getRestoreQuery().where("title", "=", "Empty")).getId();
        var filled = conversation.doRequest("/admin/paper/edit/" + empty_id, post()
            .parameter("title", "Empty")
            .file("scan", upload("first.pdf", "application/pdf", new byte[]{9})));
        var flashed = conversation.doRequest(filled.getHeader("Location")).getText();
        assertFalse(flashed.contains("work that follows it failed"), flashed);
        conversation.doRequest("/admin/paper/delete/" + empty_id, post());
        assertEquals(List.of(), filesOnDisk());

        var id = add(conversation, "Lease", upload("lease.pdf", "application/pdf", new byte[]{1}));
        var first = papers_.restore(id).getScan();
        assertEquals(List.of(first), filesOnDisk());
        var download = conversation.doRequest("/admin/paper/file/scan/" + id);
        assertArrayEquals(new byte[]{1}, download.getBytes());

        // an edit that's refused neither stores the new file nor lets go of
        // the one that's stored
        var invalid = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "")
            .file("scan", upload("lease.pdf", "application/pdf", new byte[]{2}))).getText();
        assertTrue(invalid.contains("crud-errors"), invalid);
        assertEquals(first, papers_.restore(id).getScan());
        assertEquals(List.of(first), filesOnDisk());

        var replaced = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .file("scan", upload("lease.pdf", "application/pdf", new byte[]{2})));
        assertEquals(302, replaced.getStatus(), replaced.getText());
        var second = papers_.restore(id).getScan();
        assertNotEquals(first, second);
        assertArrayEquals(new byte[]{2}, conversation.doRequest("/admin/paper/file/scan/" + id).getBytes());
        assertEquals(List.of(second), filesOnDisk());

        conversation.doRequest("/admin/paper/delete/" + id, post());
        assertEquals(List.of(), filesOnDisk());
    }

    @Test
    void testTwoFilesOfOneEdit()
    throws IOException {
        var signatures = directory_.resolve("signatures");
        Files.createDirectory(signatures);
        var conversation = admin(e -> e
            .fileStore("scan", new NamedOnDisk(directory_))
            .fileStore("signature", new CrudFileStore<>() {
                public String check(Context c, Paper paper, UploadedFile file) {
                    paper.setSignature(file.getName());
                    return null;
                }

                public void store(Context c, Paper paper, UploadedFile file)
                throws IOException {
                    Files.copy(file.getFile().toPath(), signatures.resolve(paper.getSignature()));
                }

                public void download(Context c, Paper paper) {
                }

                public void remove(Context c, Paper paper)
                throws IOException {
                    throw new IOException("The signatures are read only.");
                }
            }));
        var added = conversation.doRequest("/admin/paper/add", post()
            .parameter("title", "Lease")
            .file("scan", upload("lease.pdf", "application/pdf", new byte[]{1}))
            .file("signature", upload("signed.png", "image/png", new byte[]{2})));
        assertEquals(302, added.getStatus(), added.getText());
        var paper = papers_.restore().get(0);
        try (var signed = Files.list(signatures)) {
            assertEquals(List.of("signed.png"), signed.map(file -> file.getFileName().toString()).toList());
        }

        // the signature can't be removed, and the scan it replaces is still
        // let go of
        var edited = conversation.doRequest("/admin/paper/edit/" + paper.getId(), post()
            .parameter("title", "Lease")
            .parameter("crudRemove", "signature")
            .file("scan", upload("lease2.pdf", "application/pdf", new byte[]{3})));
        assertEquals(302, edited.getStatus(), edited.getText());
        var flashed = conversation.doRequest(edited.getHeader("Location")).getText();
        assertTrue(flashed.contains("has been updated, but the work that follows it failed."), flashed);
        var stored = papers_.restore(paper.getId());
        assertNull(stored.getSignature());
        assertEquals(List.of(stored.getScan(), "signatures"), filesOnDisk());
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAFileInAnotherTable(Datasource datasource) {
        install(datasource);
        var conversation = admin(e -> e.fileStore("scan", new InATable(files_)));
        var id = add(conversation, "Lease", upload("lease.pdf", "application/pdf", new byte[]{1, 2}));
        assertEquals(1, files_.count());
        var download = conversation.doRequest("/admin/paper/file/scan/" + id);
        assertArrayEquals(new byte[]{1, 2}, download.getBytes());
        assertEquals("attachment; filename*=UTF-8''lease.pdf", download.getHeader("Content-Disposition"));

        conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .file("scan", upload("lease2.pdf", "application/pdf", new byte[]{3})));
        assertEquals(1, files_.count());
        assertArrayEquals(new byte[]{3}, conversation.doRequest("/admin/paper/file/scan/" + id).getBytes());

        conversation.doRequest("/admin/paper/delete/" + id, post());
        assertEquals(0, papers_.count());
        assertEquals(0, files_.count());
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAFileInAnotherTableIsTakenBackWithItsRow(Datasource datasource) {
        install(datasource);
        var conversation = admin(e -> e
            .fileStore("scan", new InATable(files_))
            .fileStore("signature", new Unreachable()));
        var refused = conversation.doRequest("/admin/paper/add", post()
            .parameter("title", "Lease")
            .file("scan", upload("lease.pdf", "application/pdf", new byte[]{1}))
            .file("signature", upload("signed.png", "image/png", new byte[]{2}))).getText();
        assertTrue(refused.contains("Signature couldn't be stored, so this paper hasn't been added."), refused);
        assertEquals(0, papers_.count());
        assertEquals(0, files_.count());

        var id = add(conversation, "Kept", upload("kept.pdf", "application/pdf", new byte[]{3}));
        refused = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Changed")
            .file("scan", upload("changed.pdf", "application/pdf", new byte[]{4}))
            .file("signature", upload("signed.png", "image/png", new byte[]{2}))).getText();
        assertTrue(refused.contains("Signature couldn't be stored, so this paper hasn't been updated."), refused);
        assertEquals("kept.pdf", papers_.restore(id).getScan());
        assertArrayEquals(new byte[]{3}, conversation.doRequest("/admin/paper/file/scan/" + id).getBytes());
    }

    @Test
    void testAFileInABucketThatSignsItsLinks() {
        var bucket = new Bucket();
        var conversation = admin(e -> e.fileStore("scan", new InABucket(bucket)));
        var id = add(conversation, "Lease", upload("lease.pdf", "application/pdf", new byte[]{1}));
        var key = papers_.restore(id).getScan();
        assertArrayEquals(new byte[]{1}, bucket.files.get(key));

        var download = conversation.doRequest("/admin/paper/file/scan/" + id);
        assertEquals(302, download.getStatus());
        assertEquals(bucket.signedUrl(key), download.getHeader("Location"));

        // nobody who may not edit the paper is sent to the bucket
        var locked = admin(e -> e.fileStore("scan", new InABucket(bucket)).editable((c, paper) -> false));
        var refused = locked.doRequest("/admin/paper/file/scan/" + id);
        assertNotEquals(bucket.signedUrl(key), refused.getHeader("Location"));

        var replaced = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .file("scan", upload("lease2.pdf", "application/pdf", new byte[]{3})));
        assertEquals(302, replaced.getStatus(), replaced.getText());
        var replacing = papers_.restore(id).getScan();
        assertArrayEquals(new byte[]{3}, bucket.files.get(replacing));
        assertEquals(1, bucket.files.size());
        assertFalse(bucket.files.containsKey(key));

        // the edit is kept when the previous file can't be let go of
        bucket.keepsEverything = true;
        replaced = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .file("scan", upload("lease3.pdf", "application/pdf", new byte[]{4})));
        assertEquals(302, replaced.getStatus(), replaced.getText());
        var flashed = conversation.doRequest(replaced.getHeader("Location")).getText();
        assertTrue(flashed.contains("has been updated, but the work that follows it failed."), flashed);
        assertArrayEquals(new byte[]{4}, bucket.files.get(papers_.restore(id).getScan()));
        assertTrue(bucket.files.containsKey(replacing));
        bucket.files.remove(replacing);
        bucket.keepsEverything = false;

        bucket.down = true;
        var failed = conversation.doRequest("/admin/paper/add", post()
            .parameter("title", "Deed")
            .file("scan", upload("deed.pdf", "application/pdf", new byte[]{2}))).getText();
        assertTrue(failed.contains("Scan couldn't be stored, so this paper hasn't been added."), failed);
        assertEquals(1, papers_.count());
        assertEquals(1, bucket.files.size());

        // the paper is deleted even when the bucket can't remove its file
        var deleted = conversation.doRequest("/admin/paper/delete/" + id, post());
        assertEquals(302, deleted.getStatus());
        assertEquals(0, papers_.count());
        var flash = conversation.doRequest(deleted.getHeader("Location")).getText();
        assertTrue(flash.contains("but the work that follows it failed."), flash);
        assertEquals(1, bucket.files.size());
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAFileStoredWhileTheOldOneIsRemovedIsKept(Datasource datasource)
    throws Exception {
        storeWhileRemoving(datasource, Paper.class);
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAFileOfAnOrderedEntityStoredWhileTheOldOneIsRemovedIsKept(Datasource datasource)
    throws Exception {
        storeWhileRemoving(datasource, OrderedPaper.class);
    }

    private <P extends Paper> void storeWhileRemoving(Datasource datasource, Class<P> type)
    throws Exception {
        var papers = GenericQueryManagerFactory.instance(datasource, type);
        try {
            papers.remove();
        } catch (Exception e) {
            // nothing to remove
        }
        papers.install();
        try {
            var store = new SlowToRemove<P>();
            var admin = new CrudAdmin(datasource).entity(type, e -> e.slug("paper").fileStore("scan", store));
            var conversation = new MockConversation(new Site() {
                public void setup() {
                    group("/admin", admin);
                }
            });
            conversation.doRequest("/admin/paper/add", post()
                .parameter("title", "Lease")
                .file("scan", upload("old.png", "image/png", new byte[]{1})));
            var id = papers.restore().get(0).getId();
            assertArrayEquals(new byte[]{1}, store.files.get(id));

            var statuses = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
            var removing = new Thread(() -> statuses.put("remove", conversation.doRequest("/admin/paper/edit/" + id, post()
                .parameter("title", "Lease")
                .parameter("crudRemove", "scan")).getStatus()));
            var storing = new Thread(() -> {
                statuses.put("store", conversation.doRequest("/admin/paper/edit/" + id, post()
                    .parameter("title", "Lease")
                    .file("scan", upload("new.png", "image/png", new byte[]{2}))).getStatus());
                store.edited.countDown();
            });
            removing.start();
            assertTrue(store.removing.await(10, TimeUnit.SECONDS));
            storing.start();
            removing.join(30_000);
            storing.join(30_000);

            assertEquals(Map.of("remove", 302, "store", 302), statuses);
            assertEquals("image/png", papers.restore(id).getScan());
            assertArrayEquals(new byte[]{2}, store.files.get(id));
        } finally {
            papers.remove();
        }
    }

    // removes the signature and the scan in one edit, while another edit
    // stores a scan after that was committed and before the old scan is removed
    private int storeBeforeRemoving(CrudFileStore<Paper> scans, MockFileUpload stored) {
        var conversation = new MockConversation[1];
        var signatures = new Unreachable() {
            public void remove(Context c, Paper paper) {
                assertNull(papers_.restore(paper.getId()).getScan());
                assertEquals(302, conversation[0].doRequest("/admin/paper/edit/" + paper.getId(), post()
                    .parameter("title", "Lease")
                    .file("scan", stored)).getStatus());
            }
        };
        conversation[0] = admin(e -> e.fileStore("signature", signatures).fileStore("scan", scans));
        var id = add(conversation[0], "Lease", upload("old.png", "image/png", new byte[]{1}));
        var paper = papers_.restore(id);
        paper.setSignature("signed.png");
        papers_.save(paper);

        var removed = conversation[0].doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .parameter("crudRemove", "signature", "scan"));
        assertEquals(302, removed.getStatus(), removed.getText());
        var flashed = conversation[0].doRequest(removed.getHeader("Location")).getText();
        assertFalse(flashed.contains("work that follows it failed"), flashed);
        return id;
    }

    @Test
    void testARemovalThatRollsBackIsReported() {
        var conversation = admin(e -> e.fileStore("scan", new IdentifiedOnDisk(directory_) {
            public void remove(Context c, Paper paper) {
                throw new RollbackException();
            }
        }));
        var id = add(conversation, "Lease", upload("lease.png", "image/png", new byte[]{1}));
        var removed = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .parameter("crudRemove", "scan"));
        assertEquals(302, removed.getStatus(), removed.getText());
        var flashed = conversation.doRequest(removed.getHeader("Location")).getText();
        assertTrue(flashed.contains("has been updated, but the work that follows it failed."), flashed);
        assertNull(papers_.restore(id).getScan());
    }

    @Test
    void testAFileStoredUnderTheSameNameBeforeTheOldOneIsRemoved()
    throws IOException {
        for (var type : List.of("image/png", "image/jpeg")) {
            var id = storeBeforeRemoving(new IdentifiedOnDisk(directory_), upload("new", type, new byte[]{2}));
            assertEquals(type, papers_.restore(id).getScan());
            assertArrayEquals(new byte[]{2}, Files.readAllBytes(directory_.resolve(String.valueOf(id))));
            papers_.delete(id);
        }
    }

    @Test
    void testAFileStoredUnderANewNameBeforeTheOldOneIsRemoved()
    throws IOException {
        var id = storeBeforeRemoving(new NamedOnDisk(directory_), upload("new.png", "image/png", new byte[]{2}));
        assertEquals(List.of(papers_.restore(id).getScan()), filesOnDisk());
    }

    @Test
    void testAFileStoredAgainUnderItsOwnNameBeforeItIsRemoved()
    throws IOException {
        var id = storeBeforeRemoving(new NamedOnDisk(directory_) {
            public String check(Context c, Paper paper, UploadedFile file) {
                paper.setScan("contents-" + file.getFile().length());
                return null;
            }

            public void store(Context c, Paper paper, UploadedFile file)
            throws IOException {
                Files.copy(file.getFile().toPath(), directory_.resolve(paper.getScan()), StandardCopyOption.REPLACE_EXISTING);
            }
        }, upload("new.png", "image/png", new byte[]{2}));
        assertEquals(List.of(papers_.restore(id).getScan()), filesOnDisk());
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAFileInAnotherTableThatAnEditRemoves(Datasource datasource) {
        install(datasource);
        var conversation = admin(e -> e.fileStore("scan", new InATable(files_)));
        var id = add(conversation, "Lease", upload("lease.pdf", "application/pdf", new byte[]{1}));
        assertEquals(1, files_.count());
        var removed = conversation.doRequest("/admin/paper/edit/" + id, post()
            .parameter("title", "Lease")
            .parameter("crudRemove", "scan"));
        assertEquals(302, removed.getStatus(), removed.getText());
        assertNull(papers_.restore(id).getScan());
        assertEquals(0, files_.count());
    }
}
