/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * Sends the content of a file that an instance holds in a column of its
 * own, as a download, or lets its
 * {@link CrudEntityOptions#fileStore file store} send it.
 * <p>When the file is listed, it's offered in the list and to whoever can
 * see the list. Otherwise it's only offered on the edit page of the
 * instance, to whoever may edit that instance.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class CrudDownload<T> extends CrudElement<T> {
    CrudDownload(CrudAdmin admin, CrudEntity<T> entity) {
        super(admin, entity);
    }

    protected String pageKind() {
        return "download";
    }

    protected void perform(Context c)
    throws Exception {
        var property = c.parameter("crudProperty");
        var listed = entity_.getListedProperties().contains(property);
        if (null == property || !entity_.isFile(property) || !(listed || entity_.getEditableProperties().contains(property))) {
            c.setStatus(404);
            return;
        }
        var instance = restoreInstance(c);
        if (null == instance) {
            missingInstance(c);
            return;
        }
        forceRequestedIdentifier(instance, requestedIdentifier(c));
        // a file that the list doesn't show is only downloaded from the
        // edit page
        if (!listed && !entity_.getOptions().isEditable(c, instance)) {
            warn(c, text(c, "crud.edit.notAllowed", named(c, instance)));
            redirectToBrowse(c);
            return;
        }

        // the instance is read completely before anything is sent, so that
        // a slow download doesn't keep a connection of the pool to itself
        var stored = entity_.rawValue(instance, property);
        if (null == stored) {
            warn(c, text(c, "crud.file.none", named(c, instance), entity_.getPropertyLabel(property)));
            redirectToBrowse(c);
            return;
        }

        if (entity_.hasFileStore(property)) {
            c.setHeader("X-Content-Type-Options", "nosniff");
            c.setHeader("Cache-Control", "private, no-cache");
            entity_.getOptions().fileStores().get(property).download(c, instance);
            return;
        }

        var content = (byte[]) stored;

        c.setContentType("application/octet-stream");
        // a file that somebody uploaded is never shown as a page of the
        // administration, where a script in it would run as its user
        c.setHeader("Content-Disposition", "attachment; filename=\"" + entity_.getSlug() + "-" + requestedIdentifier(c) + "-" + property + "\"");
        c.setHeader("X-Content-Type-Options", "nosniff");
        c.setHeader("Cache-Control", "private, no-cache");
        c.setContentLength(content.length);
        c.outputStream().write(content);
    }
}
