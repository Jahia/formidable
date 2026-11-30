package org.jahia.modules.formidable.quarantine.store;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.jcr.Binary;
import javax.jcr.InvalidItemStateException;
import javax.jcr.RepositoryException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The read of one held file against a mocked live session: the state, the record and the bytes of the item in one
 * session; nothing for a path or an item that names no held file; a conflict when another session changed it.
 */
class JcrHeldFilesTest {

    private static final String HELD_PATH = "/sites/siteA/formidable-quarantine/"
            + "6a1f0c3e-0000-4000-8000-000000000001/2026/11/19/held-1";
    private static final byte[] BYTES = "the bytes".getBytes(StandardCharsets.UTF_8);
    private static final String ITEM = "item0";

    private JCRSessionWrapper session;
    private JCRNodeWrapper held;
    private JCRNodeWrapper item;
    private JcrHeldFiles files;
    private RepositoryException failure;

    @BeforeEach
    void setUp() throws RepositoryException {
        session = mock(JCRSessionWrapper.class);
        held = mock(JCRNodeWrapper.class);
        item = mock(JCRNodeWrapper.class);
        when(session.nodeExists(HELD_PATH)).thenReturn(true);
        when(session.getNode(HELD_PATH)).thenReturn(held);
        when(held.isNodeType(QuarantineTree.HELD_TYPE)).thenReturn(true);
        when(held.hasNode(ITEM)).thenReturn(true);
        when(held.getNode(ITEM)).thenReturn(item);
        when(item.isNodeType(QuarantineTree.ITEM_TYPE)).thenReturn(true);
        string(held, QuarantineTree.SITE_KEY, "siteA");
        string(held, QuarantineTree.FORM_ID, "6a1f0c3e-0000-4000-8000-000000000001");
        string(held, QuarantineTree.STATE, HeldStates.NEEDS_REVIEW);
        string(item, QuarantineTree.FILE_NAME, "claim.pdf");
        string(item, QuarantineTree.SHA256, Sha256.hex(BYTES));
        files = new JcrHeldFiles() {
            @Override
            <T> T inLiveSystemSession(JCRCallback<T> callback) throws RepositoryException {
                if (failure != null) {
                    throw failure;
                }
                return callback.doInJCR(session);
            }
        };
    }

    private static void string(JCRNodeWrapper node, String name, String value) throws RepositoryException {
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        when(property.getString()).thenReturn(value);
        when(node.hasProperty(name)).thenReturn(true);
        when(node.getProperty(name)).thenReturn(property);
    }

    private Binary binary() throws RepositoryException {
        Binary binary = mock(Binary.class);
        ByteArrayInputStream stream = new ByteArrayInputStream(BYTES);
        when(binary.getStream()).thenReturn(stream);
        JCRPropertyWrapper data = mock(JCRPropertyWrapper.class);
        when(data.getBinary()).thenReturn(binary);
        when(item.hasProperty(QuarantineTree.DATA)).thenReturn(true);
        when(item.getProperty(QuarantineTree.DATA)).thenReturn(data);
        return binary;
    }

    @Test
    void theStateTheRecordAndTheBytesAreReadInOneSession() throws Exception {
        Binary binary = binary();

        HeldFile file = files.read(HELD_PATH, ITEM).orElseThrow();

        assertEquals("siteA", file.siteKey());
        assertEquals(HeldStates.NEEDS_REVIEW, file.state());
        assertEquals("claim.pdf", file.fileName());
        assertEquals(Sha256.hex(BYTES), file.sha256());
        assertArrayEquals(BYTES, file.bytes());
        assertTrue(file.bytesPresent());
        verify(binary).dispose();
    }

    @Test
    void anItemWhoseBytesWereDeletedHasNoBytes() throws Exception {
        HeldFile file = files.read(HELD_PATH, ITEM).orElseThrow();

        assertFalse(file.bytesPresent());
    }

    @Test
    void aPathOrAnItemThatNamesNoHeldFileIsEmpty() throws Exception {
        assertEquals(Optional.empty(), files.read(HELD_PATH, "item1"));
        assertEquals(Optional.empty(), files.read(HELD_PATH, null));
        assertEquals(Optional.empty(), files.read("/sites/siteA/other", ITEM));
        when(item.isNodeType(QuarantineTree.ITEM_TYPE)).thenReturn(false);
        assertEquals(Optional.empty(), files.read(HELD_PATH, ITEM));
    }

    @Test
    void aReadThatAnotherSessionInterruptsIsAStaleState() {
        failure = new InvalidItemStateException("removed");

        assertThrows(StaleStateException.class, () -> files.read(HELD_PATH, ITEM));
    }

    @Test
    void anyOtherFailureIsAFailureOfTheStore() {
        failure = new RepositoryException("the repository is down");

        QuarantineStoreException thrown = assertThrows(QuarantineStoreException.class,
                () -> files.read(HELD_PATH, ITEM));
        assertFalse(thrown instanceof StaleStateException);
    }
}
