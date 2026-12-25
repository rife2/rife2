/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;
import rife.engine.UploadedFile;

/**
 * A {@code CrudFileStore} keeps the files of a property with a {@code file}
 * constraint somewhere else than in a column of the instance, like on disk
 * or with a storage service, while the administration still offers
 * everything that it offers for a file in a {@code byte[]}: a file field
 * on the forms, a Download link and a Remove checkbox on the edit page,
 * and a Download link in the list when the property is listed.
 * <p>The property holds what the row keeps of the file, like its type or
 * where it was stored, and a file is stored for an instance when the
 * property isn't {@code null}. The property therefore has to be saved in
 * the database.
 * <p>Each method runs at its own moment:
 * <ul>
 * <li>{@link #check check} while the form is read into the instance,
 * before the validation and the transaction, to refuse a file or to set
 * what the row keeps of it;
 * <li>{@link #store store} last inside the transaction, once the row has
 * been written, which gives an instance that's added its identifier, and a
 * store that throws takes the whole submission back;
 * <li>{@link #download download} when the file is downloaded, after the
 * administration has checked that the user may;
 * <li>{@link #remove remove} once the transaction has committed, when
 * the row doesn't keep the file anymore or the instance was deleted;
 * <li>{@link #replaced replaced} once the transaction has committed, when
 * an edit stored a file in the place of another one.
 * </ul>
 * <p>A store that keeps each file under the same name, like the identifier
 * of its instance, replaces it in place and has nothing more to do. One
 * that gives every file a new name removes the previous file in
 * {@code replaced}.
 *
 * @param <T> the type of the bean whose files are stored
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#fileStore(String, CrudFileStore)
 * @since 1.11.0
 */
public interface CrudFileStore<T> {
    /**
     * Checks a file that was chosen for an instance, and sets what the
     * instance keeps of it when it's accepted.
     * <p>It runs while the form is read into the instance, before the
     * {@link CrudPrepareHook prepare hooks} and the validation, so what it
     * sets is validated with the rest of the submission, and the
     * submission can still be refused afterwards. An instance that's added
     * has no identifier yet. Store nothing here, that's what
     * {@link #store store} is for. What this sets on a property that the
     * form doesn't enter is kept as well, also on an edit. When the property
     * is still {@code null} once the row is written, nothing would point at
     * the file, so it isn't stored, and an edit then removes the file that
     * was stored before.
     * <p>An edit that replaces or removes a file is refused as a change made
     * at the same time when the row keeps something else of the file than
     * when the form was shown, so a value that changes with each file, like
     * its name, lets that be noticed.
     * <p>It isn't executed when no file was chosen, nor for a file that's
     * larger than the
     * {@linkplain rife.engine.UploadSettings#getSizeLimit() size limit},
     * which the form reports as too large.
     *
     * @param context  the context of the request that submitted the form
     * @param instance the instance that the file was chosen for
     * @param file     the file that was uploaded, whose name is the one that
     *                 the browser sent, so don't use it as a path
     * @return {@code null} to accept the file; or
     * <p>the message that the form shows on the file field to refuse it
     * @since 1.11.0
     */
    String check(Context context, T instance, UploadedFile file);

    /**
     * Stores a file that was accepted, once the row of the instance has
     * been written.
     * <p>It runs last inside the transaction of the addition or the update,
     * after the validation and every hook of the transaction, so the
     * instance has its identifier. When it throws, the transaction is
     * rolled back and the form says that the file couldn't be stored. When
     * it succeeds, the commit can still fail, and so can the store of
     * another file of the same submission. That leaves an added file without
     * the row that it belongs to, and a file that replaced another one in
     * place stays replaced while the row is taken back. A transaction that
     * your own code opened around the request is rolled back too, with
     * everything that it wrote before.
     * <p>The instance is the row as it was written, read again after the
     * hooks, so a hook that changed the instance without saving it doesn't
     * decide what's stored, and a property that isn't saved holds nothing.
     * What this changes on it isn't saved, so a path
     * that names the file is set by {@link #check check}, and a name that
     * needs the identifier is made from it again wherever the file is
     * read.
     * <p>The uploaded file is deleted when the request ends, so copy or
     * move it to keep it.
     *
     * @param context  the context of the request that submitted the form
     * @param instance the instance as its row was written
     * @param file     the file that was uploaded
     * @throws Exception when the file couldn't be stored
     * @since 1.11.0
     */
    void store(Context context, T instance, UploadedFile file)
    throws Exception;

    /**
     * Sends the file of an instance to the browser.
     * <p>It runs after the administration has checked that the user may
     * download it. It can write the file to the response itself, or
     * redirect to where the site serves it. The response already tells the
     * browser not to guess the type of what it receives. A file that
     * somebody uploaded can hold a script that runs as the user of the
     * administration when the browser shows it as a page, so send such a
     * file as an attachment.
     *
     * @param context  the context of the request that downloads the file
     * @param instance the instance whose file is downloaded, which has a
     *                 file stored
     * @throws Exception when the file couldn't be sent
     * @since 1.11.0
     */
    void download(Context context, T instance)
    throws Exception;

    /**
     * Removes the file of an instance, once that's certain.
     * <p>It runs after the transaction has committed, when the instance was
     * deleted or an edit left the property without a value: the file was
     * removed on the edit page, or a check or a hook cleared the property.
     * Nothing can be
     * taken back anymore at that point, so a remove that throws is logged
     * and the user is told that the operation succeeded but that the work
     * after it failed.
     * <p>After an edit, the row is held while this runs, in a transaction
     * that starts for it. Another edit that stores a file for the same
     * instance waits until this is done, so a store that uses the same name
     * again doesn't lose the new file. Everything else that changes the row
     * waits too, and so do changes to its list when the entity is ordered. A
     * database only waits for so long before it refuses the other change, so
     * leave slow work to something that runs later, and don't wait here for
     * anything that needs the same row on another connection.
     * <p>When another edit already stored a file by then, this isn't
     * executed. {@link #replaced replaced} is executed instead when the row
     * keeps something else of that new file.
     * <p>When your own code opened a transaction around the request, this
     * runs before that transaction commits, which can still take the row
     * back.
     *
     * @param context  the context of the request that removed the file
     * @param instance the instance as it was stored before, which still
     *                 says what the row kept of the file
     * @throws Exception when the file couldn't be removed
     * @since 1.11.0
     */
    void remove(Context context, T instance)
    throws Exception;

    /**
     * Lets go of the file that an edit replaced, once that's certain.
     * <p>It runs after the transaction has committed, when an edit stored a
     * new file for an instance that had one already, and the row keeps
     * something else of it than before. It also runs when an edit removed the
     * file and another edit stored a new one before {@link #remove remove}
     * could run. A store that gives
     * every file a new name removes the previous file here, while one that
     * replaces a file in place leaves this as it is, since the previous file
     * is the one it just wrote. Nothing can be taken back anymore at that
     * point, so a replaced that throws is logged and the user is told that
     * the operation succeeded but that the work after it failed.
     * <p>When your own code opened a transaction around the request, this
     * runs before that transaction commits, which can still take the row
     * back.
     * <p>This does nothing by default.
     *
     * @param context  the context of the request that replaced the file, or
     *                 that removed it when another edit stored the new one
     * @param previous the instance as it was stored before, which still says
     *                 what the row kept of the previous file
     * @param instance the instance as its row is stored, with the new file
     * @throws Exception when the previous file couldn't be let go of
     * @since 1.11.0
     */
    default void replaced(Context context, T previous, T instance)
    throws Exception {
    }
}
