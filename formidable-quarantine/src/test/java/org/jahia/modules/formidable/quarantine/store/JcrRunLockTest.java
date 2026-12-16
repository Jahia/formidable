package org.jahia.modules.formidable.quarantine.store;

import org.jahia.services.content.JCRCallback;
import org.jahia.services.content.JCRNodeIteratorWrapper;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.jcr.InvalidItemStateException;
import javax.jcr.ItemExistsException;
import javax.jcr.RepositoryException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The lock node of the run of a site, written with a mocked system session. */
class JcrRunLockTest {

    private static final String SITE = "siteA";
    private static final String SITE_PATH = "/sites/siteA";
    private static final String ROOT = SITE_PATH + "/formidable-quarantine";
    private static final String LOCK_PATH = ROOT + "/" + JcrRunLock.LOCK_NAME;
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final Duration LEASE = Duration.ofMinutes(10);
    /** This activation of the lock service on server A. */
    private static final String ACTIVATION = "serverA:act1";

    private JCRSessionWrapper session;
    private JCRNodeWrapper root;
    private JCRNodeWrapper lockNode;
    private JcrRunLock lock;

    @BeforeEach
    void setUp() throws RepositoryException {
        session = mock(JCRSessionWrapper.class);
        root = mock(JCRNodeWrapper.class);
        lockNode = mock(JCRNodeWrapper.class);
        when(session.nodeExists(ROOT)).thenReturn(true);
        when(session.getNode(ROOT)).thenReturn(root);
        when(root.addNode(JcrRunLock.LOCK_NAME, JcrRunLock.LOCK_TYPE)).thenReturn(lockNode);
        lock = new JcrRunLock(Clock.fixed(NOW, ZoneOffset.UTC), ACTIVATION) {
            @Override
            <T> T inLiveSystemSession(JCRCallback<T> callback) throws RepositoryException {
                return callback.doInJCR(session);
            }
        };
    }

    /** The lock node exists, with this owner and this end of its lease. */
    private void existingLease(String owner, Instant until) throws RepositoryException {
        when(root.hasNode(JcrRunLock.LOCK_NAME)).thenReturn(true);
        when(root.getNode(JcrRunLock.LOCK_NAME)).thenReturn(lockNode);
        when(session.nodeExists(LOCK_PATH)).thenReturn(true);
        when(session.getNode(LOCK_PATH)).thenReturn(lockNode);
        when(lockNode.hasProperty(JcrRunLock.OWNER)).thenReturn(true);
        when(lockNode.hasProperty(JcrRunLock.UNTIL)).thenReturn(true);
        JCRPropertyWrapper ownerProperty = mock(JCRPropertyWrapper.class);
        when(ownerProperty.getString()).thenReturn(owner);
        JCRPropertyWrapper untilProperty = mock(JCRPropertyWrapper.class);
        GregorianCalendar calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        calendar.setTimeInMillis(until.toEpochMilli());
        when(untilProperty.getDate()).thenReturn(calendar);
        when(lockNode.getProperty(JcrRunLock.OWNER)).thenReturn(ownerProperty);
        when(lockNode.getProperty(JcrRunLock.UNTIL)).thenReturn(untilProperty);
    }

    /** Takes the lock on a site with no lock node yet, and answers the owner it wrote. */
    private String takeFresh() throws Exception {
        when(root.hasNode(JcrRunLock.LOCK_NAME)).thenReturn(false);
        assertTrue(lock.take(SITE, LEASE).isPresent());
        ArgumentCaptor<String> owner = ArgumentCaptor.forClass(String.class);
        verify(lockNode).setProperty(eq(JcrRunLock.OWNER), owner.capture());
        return owner.getValue();
    }

    /** The ends of lease written on the lock node, in order. */
    private List<Instant> writtenEnds(int count) throws RepositoryException {
        ArgumentCaptor<Calendar> until = ArgumentCaptor.forClass(Calendar.class);
        verify(lockNode, times(count)).setProperty(eq(JcrRunLock.UNTIL), until.capture());
        return until.getAllValues().stream().map(Calendar::toInstant).toList();
    }

    /** The site has no quarantine tree yet: a take creates its root, which this mock returns. */
    private JCRNodeWrapper siteWithNoTree() throws RepositoryException {
        when(session.nodeExists(ROOT)).thenReturn(false);
        JCRNodeWrapper site = mock(JCRNodeWrapper.class);
        when(session.getNode(SITE_PATH)).thenReturn(site);
        when(site.addNode(QuarantineTree.ROOT_NAME, QuarantineTree.ROOT_TYPE)).thenReturn(root);
        return site;
    }

    @Test
    void aSiteWithNoTreeGetsItsRootAndALockNodeSoASecondOwnerWaits() throws Exception {
        siteWithNoTree();

        String first = takeFresh();

        verify(root).setAclInheritanceBreak(true);
        assertEquals(List.of(NOW.plus(LEASE)), writtenEnds(1));
        // the root, then the lock node
        verify(session, times(2)).save();
        when(session.nodeExists(ROOT)).thenReturn(true);
        existingLease(first, NOW.plus(LEASE));
        assertFalse(lock.take(SITE, LEASE).isPresent());
    }

    @Test
    void aRootThatAnotherOwnerCreatedAtTheSameMomentRefusesTheLock() throws Exception {
        JCRNodeWrapper site = siteWithNoTree();
        doThrow(new ItemExistsException("created by another server")).when(session).save();

        assertFalse(lock.take(SITE, LEASE).isPresent());

        verify(session).refresh(false);
        verify(site, never()).getNode(QuarantineTree.ROOT_NAME);
        verify(lockNode, never()).setProperty(anyString(), anyString());
    }

    @Test
    void aRootThatAnotherOwnerCreatedWithItsLockMakesThisOwnerWait() throws Exception {
        JCRNodeWrapper site = siteWithNoTree();
        JCRNodeWrapper concurrentRoot = closedRoot();
        // no root before the save; the other owner saved its root and its lock node in between
        when(site.hasNode(QuarantineTree.ROOT_NAME)).thenReturn(false, true);
        when(site.getNode(QuarantineTree.ROOT_NAME)).thenReturn(concurrentRoot);
        doThrow(new InvalidItemStateException("stale")).doNothing().when(session).save();
        existingLease("serverB:act1:pass1", NOW.plus(LEASE));
        when(concurrentRoot.hasNode(JcrRunLock.LOCK_NAME)).thenReturn(true);
        when(concurrentRoot.getNode(JcrRunLock.LOCK_NAME)).thenReturn(lockNode);

        assertFalse(lock.take(SITE, LEASE).isPresent());

        verify(lockNode, never()).setProperty(anyString(), anyString());
        verify(session, times(1)).save();
    }

    /** A root of the module whose ACL inheritance is cut and that holds no access control entry. */
    private static JCRNodeWrapper closedRoot() throws RepositoryException {
        JCRNodeWrapper closed = mock(JCRNodeWrapper.class);
        when(closed.isNodeType(QuarantineTree.ROOT_TYPE)).thenReturn(true);
        JCRNodeWrapper acl = mock(JCRNodeWrapper.class);
        JCRPropertyWrapper inherit = mock(JCRPropertyWrapper.class);
        when(inherit.getBoolean()).thenReturn(false);
        when(acl.hasProperty("j:inherit")).thenReturn(true);
        when(acl.getProperty("j:inherit")).thenReturn(inherit);
        JCRNodeIteratorWrapper entries = mock(JCRNodeIteratorWrapper.class);
        when(entries.iterator()).thenReturn(Collections.emptyIterator());
        when(acl.getNodes()).thenReturn(entries);
        when(closed.hasNode("j:acl")).thenReturn(true);
        when(closed.getNode("j:acl")).thenReturn(acl);
        return closed;
    }

    @Test
    void theFirstTakeCreatesTheLockNodeWithItsOwnerAndTheEndOfTheLease() throws Exception {
        String owner = takeFresh();

        assertTrue(owner.startsWith(ACTIVATION + ":"), owner);
        assertEquals(List.of(NOW.plus(LEASE)), writtenEnds(1));
        verify(session).save();
    }

    @Test
    void eachTakeIsAnOwnerOfItsOwnSoASecondHolderWaitsForTheLease() throws Exception {
        String first = takeFresh();
        existingLease(first, NOW.plus(LEASE));

        assertFalse(lock.take(SITE, LEASE).isPresent());

        verify(session, times(1)).save();
    }

    @Test
    void aLeaseOfAnotherServerThatHasNotEndedRefusesTheLockAndWritesNothing() throws Exception {
        existingLease("serverB:act1:pass1", NOW.plusSeconds(60));

        assertFalse(lock.take(SITE, LEASE).isPresent());

        verify(lockNode, never()).setProperty(anyString(), anyString());
        verify(session, never()).save();
    }

    @Test
    void anotherActivationOnTheSameServerWaitsForTheLeaseOfTheOneBefore() throws Exception {
        existingLease("serverA:act0:pass1", NOW.plusSeconds(60));

        assertFalse(lock.take(SITE, LEASE).isPresent());

        verify(session, never()).save();
    }

    @Test
    void anEndedLeaseIsTakenOver() throws Exception {
        // a release ends the lease at the time of the release
        existingLease("serverA:act0:pass1", NOW);

        Optional<RunLock.Lease> taken = lock.take(SITE, LEASE);

        assertTrue(taken.isPresent());
        assertEquals(List.of(NOW.plus(LEASE)), writtenEnds(1));
        verify(session).save();
    }

    @Test
    void aSaveThatAnotherOwnerMadeStaleRefusesTheLock() throws Exception {
        existingLease("serverB:act1:pass1", NOW.minusSeconds(1));
        doThrow(new InvalidItemStateException("stale")).when(session).save();

        assertFalse(lock.take(SITE, LEASE).isPresent());
    }

    @Test
    void aRepositoryFailureIsAnErrorOfTheStore() throws Exception {
        when(session.getNode(ROOT)).thenThrow(new RepositoryException("down"));

        assertThrows(QuarantineStoreException.class, () -> lock.take(SITE, LEASE));
    }

    @Test
    void theReleaseEndsTheLeaseNowWhenItsHolderStillHoldsIt() throws Exception {
        String owner = takeFresh();
        existingLease(owner, NOW.plus(LEASE));

        lock.deactivate();

        assertEquals(List.of(NOW.plus(LEASE), NOW), writtenEnds(2));
        verify(session, times(2)).save();
    }

    @Test
    void theReleaseWritesNothingWhenAnotherOwnerTookTheLock() throws Exception {
        takeFresh();
        existingLease("serverB:act1:pass1", NOW.plus(LEASE));

        lock.deactivate();

        verify(session, times(1)).save();
    }

    @Test
    void theHolderExtendsItsLeaseAndCannotOnceReleased() throws Exception {
        when(root.hasNode(JcrRunLock.LOCK_NAME)).thenReturn(false);
        RunLock.Lease lease = lock.take(SITE, LEASE).orElseThrow();
        ArgumentCaptor<String> owner = ArgumentCaptor.forClass(String.class);
        verify(lockNode).setProperty(eq(JcrRunLock.OWNER), owner.capture());
        existingLease(owner.getValue(), NOW.plus(LEASE));

        assertTrue(lease.valid());
        assertTrue(lease.extend(Duration.ofMinutes(20)));
        lease.release();

        assertFalse(lease.valid());
        assertFalse(lease.extend(LEASE));
        assertEquals(List.of(NOW.plus(LEASE), NOW.plus(Duration.ofMinutes(20)), NOW), writtenEnds(3));
    }

    @Test
    void theDeactivationEndsEveryLeaseAndRefusesAnyOther() throws Exception {
        when(root.hasNode(JcrRunLock.LOCK_NAME)).thenReturn(false);
        RunLock.Lease lease = lock.take(SITE, LEASE).orElseThrow();
        ArgumentCaptor<String> owner = ArgumentCaptor.forClass(String.class);
        verify(lockNode).setProperty(eq(JcrRunLock.OWNER), owner.capture());
        existingLease(owner.getValue(), NOW.plus(LEASE));

        lock.deactivate();

        assertFalse(lease.valid());
        assertFalse(lock.take(SITE, LEASE).isPresent());
        // one write at the take, one at the release; none after the deactivation
        verify(session, times(2)).save();
    }

    @Test
    void aLockIsHeldWhileALeaseOfAnyOwnerHasNotEnded() throws Exception {
        assertFalse(lock.isHeld(SITE));

        existingLease("serverB:act1:pass1", NOW.plusSeconds(1));
        assertTrue(lock.isHeld(SITE));

        existingLease("serverB:act1:pass1", NOW);
        assertFalse(lock.isHeld(SITE));
        verify(session, never()).save();
    }

}
