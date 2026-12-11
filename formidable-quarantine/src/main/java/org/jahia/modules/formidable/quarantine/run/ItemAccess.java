package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;

import java.io.IOException;
import java.io.InputStream;

/**
 * The bytes of the items of one held submission, open while the run holds the session of {@link CheckStore#withItems}
 * around the calls of the checks, and closed otherwise: a check that opens a file at another time, such as in
 * {@code appliesTo}, gets an {@link IOException}. A check runs on a thread of {@link CheckCalls}: a call left behind
 * by a time-out opens no stream once the run ended the bytes, and {@link #end()} waits for an opening in progress, so
 * the run never closes the streams of the session while another thread adds one. After a time-out, the pass opens no
 * other session for the submission, so a call left behind never reaches one.
 */
final class ItemAccess {

    private CheckStore.ItemStreams streams;

    /** Opens the bytes to the checks, until {@link #end()}. */
    synchronized void begin(CheckStore.ItemStreams items) {
        streams = items;
    }

    synchronized void end() {
        streams = null;
    }

    synchronized InputStream open(String heldPath, String itemName) throws IOException {
        CheckStore.ItemStreams open = streams;
        if (open == null) {
            throw new IOException("The bytes of " + heldPath + "/" + itemName
                    + " are read only while the run hands the file to a check");
        }
        try {
            return open.open(itemName);
        } catch (QuarantineStoreException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
