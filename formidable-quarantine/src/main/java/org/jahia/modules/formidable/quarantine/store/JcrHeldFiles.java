package org.jahia.modules.formidable.quarantine.store;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.osgi.service.component.annotations.Component;

import javax.jcr.Binary;
import javax.jcr.InvalidItemStateException;
import javax.jcr.RepositoryException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

/** The {@link HeldFiles} of the module, on the live workspace, with a system session. */
@Component(service = HeldFiles.class, immediate = true)
public class JcrHeldFiles implements HeldFiles {

    /** Runs the callback in a system session of the live workspace. A unit test overrides it with a mocked session. */
    <T> T inLiveSystemSession(JCRCallback<T> callback) throws RepositoryException {
        return JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, JcrQuarantineStore.LIVE_WORKSPACE, null,
                callback);
    }

    @Override
    public Optional<HeldFile> read(String path, String itemName) throws QuarantineStoreException {
        try {
            return inLiveSystemSession(session -> fileOf(session, path, itemName));
        } catch (InvalidItemStateException e) {
            // another session removed the item or its bytes while this one read them
            throw new StaleStateException("Could not read the item " + itemName + " of the held submission at " + path
                    + ": the held submission changed", e);
        } catch (RepositoryException e) {
            throw new QuarantineStoreException("Could not read the item " + itemName + " of the held submission at "
                    + path, e);
        }
    }

    static Optional<HeldFile> fileOf(JCRSessionWrapper session, String path, String itemName)
            throws RepositoryException {
        JCRNodeWrapper held = JcrQuarantineStore.heldOrNull(session, path);
        if (held == null || itemName == null || !held.hasNode(itemName)) {
            return Optional.empty();
        }
        JCRNodeWrapper item = held.getNode(itemName);
        if (!item.isNodeType(QuarantineTree.ITEM_TYPE)) {
            return Optional.empty();
        }
        byte[] bytes = item.hasProperty(QuarantineTree.DATA) ? bytesOf(item) : null;
        return Optional.of(new HeldFile(string(held, QuarantineTree.SITE_KEY), string(held, QuarantineTree.FORM_ID),
                string(held, QuarantineTree.STATE), string(item, QuarantineTree.FILE_NAME),
                string(item, QuarantineTree.SHA256), bytes));
    }

    private static byte[] bytesOf(JCRNodeWrapper item) throws RepositoryException {
        Binary binary = item.getProperty(QuarantineTree.DATA).getBinary();
        try (InputStream in = binary.getStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new RepositoryException("Could not read the bytes of the item " + item.getPath(), e);
        } finally {
            binary.dispose();
        }
    }

    private static String string(JCRNodeWrapper node, String property) throws RepositoryException {
        return node.hasProperty(property) ? node.getProperty(property).getString() : null;
    }
}
