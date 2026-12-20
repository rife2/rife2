/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud;

import rife.crud.CrudFileStore;
import rife.engine.Context;
import rife.engine.UploadedFile;
import rife.examples.crud.models.Product;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/**
 * Keeps the photo of each product in a directory, in a file named after the
 * product, while the row of the product keeps the type of the photo.
 */
public class ProductPhotos implements CrudFileStore<Product> {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    private final Path directory_;

    public ProductPhotos(Path directory) {
        directory_ = directory;
    }

    public String check(Context c, Product product, UploadedFile file) {
        // the type is read from the file itself, since a browser sends
        // whatever type it guesses from the name
        var type = imageType(file.getFile().toPath());
        if (null == type) {
            return "A photo is a PNG or a JPEG image.";
        }
        product.setPhoto(type);
        return null;
    }

    public void store(Context c, Product product, UploadedFile file)
    throws IOException {
        Files.copy(file.getFile().toPath(), photo(product), StandardCopyOption.REPLACE_EXISTING);
    }

    public void download(Context c, Product product)
    throws IOException {
        c.setContentType(product.getPhoto());
        Files.copy(photo(product), c.outputStream());
    }

    public void remove(Context c, Product product)
    throws IOException {
        Files.deleteIfExists(photo(product));
    }

    private Path photo(Product product) {
        return directory_.resolve("product-" + product.getId());
    }

    private static String imageType(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            var start = in.readNBytes(PNG.length);
            if (Arrays.equals(start, PNG)) {
                return "image/png";
            }
            if (start.length >= JPEG.length && Arrays.equals(Arrays.copyOf(start, JPEG.length), JPEG)) {
                return "image/jpeg";
            }
            return null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
