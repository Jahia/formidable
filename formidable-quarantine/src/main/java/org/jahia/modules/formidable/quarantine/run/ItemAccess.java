package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The bytes of the items of one held submission, open while the run holds the session of {@link CheckStore#withItems}
 * around the calls of the checks, and closed otherwise: a check that opens a file at another time, such as in
 * {@code appliesTo}, gets an {@link IOException}. A check runs on a thread of {@link CheckCalls}: a call left behind
 * by a time-out sees the bytes closed once the run ended them.
 */
final class ItemAccess {

    private final AtomicReference<CheckStore.ItemStreams> streams = new AtomicReference<>();

    /** Opens the bytes to the checks, until {@link #end()}. */
    void begin(CheckStore.ItemStreams items) {
        streams.set(items);
    }

    void end() {
        streams.set(null);
    }

    InputStream open(String heldPath, String itemName) throws IOException {
        CheckStore.ItemStreams open = streams.get();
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
