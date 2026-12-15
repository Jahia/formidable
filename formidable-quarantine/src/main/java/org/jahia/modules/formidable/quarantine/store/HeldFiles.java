package org.jahia.modules.formidable.quarantine.store;

import java.util.Optional;

/** The read of one held file for a download, an OSGi service. It writes nothing and logs no value. */
public interface HeldFiles {

    /**
     * Reads the state and the record of the held submission and the bytes of one of its items, in one session of the
     * live workspace, into memory: the engine bounds an upload, and the download computes the SHA-256 of the bytes
     * before it sends one.
     *
     * @param path     the path of the held submission
     * @param itemName the name of the item, such as {@code item0}
     * @return empty when no held submission is at the path, or it has no such item
     */
    Optional<HeldFile> read(String path, String itemName) throws QuarantineStoreException;
}
