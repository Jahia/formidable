package org.jahia.modules.formidable.quarantine.files;

import org.jahia.modules.formidable.quarantine.ops.Managers;
import org.jahia.modules.formidable.quarantine.run.InMemoryQuarantine;
import org.jahia.modules.formidable.quarantine.run.SiteLocks;
import org.jahia.modules.formidable.quarantine.store.AuditRecord;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The download of a held file: both permissions, a held file of the site, a file access of download, a submission in
 * review, the SHA-256 of the intake, and the audit before any byte. Each refusal sends no byte and writes no record of a
 * download; an integrity failure writes its own record and moves no state.
 */
class FileDownloadsTest {

    private static final String SITE = InMemoryQuarantine.SITE;
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final String USER = "quarReviewer";
    private static final String CONTENT = "the file of the visitor";
    private static final String ITEM = "item0";

    /** Who the user is: a manager of the site, with or without the file permission, or a server administrator. */
    private static final class FakeManagers implements Managers {
        boolean manager = true;
        boolean files = true;
        boolean administrator;

        @Override
        public String currentUserName() {
            return USER;
        }

        @Override
        public boolean isServerAdministrator() {
            return administrator;
        }

        @Override
        public boolean mayManage(String siteKey) {
            return SITE.equals(siteKey) && (administrator || manager);
        }

        @Override
        public boolean mayAccessFiles(String siteKey) {
            return SITE.equals(siteKey) && (administrator || (manager && files));
        }
    }

    /** The file access of every form: the value the test sets. */
    private static final class FixedAccess implements FileAccessSource {
        FileAccess value = FileAccess.DOWNLOAD;
        boolean unreadable;

        @Override
        public FileAccess ofSite(String siteKey) {
            return value;
        }

        @Override
        public FileAccess ofForm(String siteKey, String formId, FileAccess site) {
            if (unreadable) {
                throw new IllegalStateException("The file access of form " + formId + " cannot be read");
            }
            return value;
        }
    }

    private InMemoryQuarantine stores;
    private InMemoryQuarantine.Held held;
    private final FakeManagers managers = new FakeManagers();
    private final FixedAccess access = new FixedAccess();
    private final SiteLocks siteLocks = new SiteLocks();
    private FileDownloads downloads;
    private String id;

    @BeforeEach
    void setUp() {
        stores = new InMemoryQuarantine();
        held = stores.hold(FORM, CONTENT);
        held.state = HeldStates.NEEDS_REVIEW;
        id = held.path.substring(("/sites/" + SITE + "/formidable-quarantine/").length());
        downloads = new FileDownloads(managers, Clock.fixed(NOW, ZoneOffset.UTC));
        downloads.setStore(stores);
        downloads.setCheckStore(stores);
        downloads.setFiles(stores);
        downloads.setAccess(access);
        downloads.setSiteLocks(siteLocks);
    }

    private DownloadRefusedException.Reason refusal(String siteKey, String heldId, String item) {
        DownloadRefusedException refused = assertThrows(DownloadRefusedException.class,
                () -> downloads.download(siteKey, heldId, item));
        return refused.reason();
    }

    private DownloadRefusedException.Reason refusal() {
        return refusal(SITE, id, ITEM);
    }

    @Test
    void aReviewerWithBothPermissionsGetsTheBytesAndTheAuditNamesTheUserTheItemAndTheTime() throws Exception {
        Download download = downloads.download(SITE, id, ITEM);

        assertArrayEquals(CONTENT.getBytes(StandardCharsets.UTF_8), download.bytes());
        assertEquals("item0.txt", download.fileName());
        assertEquals(List.of(new AuditRecord(AuditRecord.DOWNLOAD, USER, HeldStates.NEEDS_REVIEW,
                HeldStates.NEEDS_REVIEW, NOW, ITEM, null)), held.audit);
        assertEquals(HeldStates.NEEDS_REVIEW, held.state, "a download moves no state");
        assertEquals(List.of(), held.states);
        assertFalse(siteLocks.of(SITE).isLocked(), "the lock of the site is released");
    }

    @Test
    void aManagerWithoutTheFilePermissionGetsTheAnswerOfAFileThatDoesNotExist() {
        managers.files = false;

        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal());
        assertEquals(List.of(), held.audit);
        assertEquals(0, stores.fileReads, "no byte read");
    }

    @Test
    void aUserWhoDoesNotManageTheSiteGetsTheSameAnswer() {
        managers.manager = false;

        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal());
        assertEquals(0, stores.fileReads);
    }

    @Test
    void anUnknownSiteAnIdentifierOfNoSubmissionAndAnItemOfNoFileAreNotFound() {
        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal("otherSite", id, ITEM));
        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal("../x", id, ITEM));
        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal(SITE, "../../../etc", ITEM));
        assertEquals(DownloadRefusedException.Reason.NOT_FOUND,
                refusal(SITE, FORM + "/2026/11/19/held-00000000-0000-4000-8000-999999999999", ITEM));
        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal(SITE, id, "item9"));
        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal(SITE, id, "data"));
        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal(SITE, id, null));
        assertEquals(List.of(), held.audit);
    }

    @Test
    void aSubmissionWhoseRecordNamesAnotherSiteIsNotFound() {
        held.siteKey = "otherSite";

        assertEquals(DownloadRefusedException.Reason.NOT_FOUND, refusal());
        assertEquals(0, stores.fileReads);
    }

    @Test
    void aFileAccessOfNoneRefusesWithNoByteRead() {
        access.value = FileAccess.NONE;

        assertEquals(DownloadRefusedException.Reason.NOT_ALLOWED, refusal());
        assertEquals(0, stores.fileReads);
        assertEquals(List.of(), held.audit);
    }

    @Test
    void aSubmissionThatDoesNotWaitForAReviewIsRefused() {
        for (String state : List.of(HeldStates.HELD, HeldStates.CHECKING, HeldStates.RELEASING, HeldStates.COMPLETED,
                HeldStates.REJECTED)) {
            held.state = state;

            assertEquals(DownloadRefusedException.Reason.NOT_IN_REVIEW, refusal(), state);
        }
        assertEquals(0, stores.fileReads);
        assertEquals(List.of(), held.audit);
    }

    @Test
    void aFileWhoseBytesWereDeletedIsRefused() {
        held.bytes.set(0, null);

        assertEquals(DownloadRefusedException.Reason.NOT_IN_REVIEW, refusal());
        assertEquals(List.of(), held.audit);
    }

    @Test
    void bytesThatDifferFromTheIntakeAreRefusedAndAuditedAndTheSubmissionStaysInReview() {
        held.bytes.set(0, "other bytes".getBytes(StandardCharsets.UTF_8));

        assertEquals(DownloadRefusedException.Reason.INTEGRITY_FAILED, refusal());

        assertEquals(List.of(new AuditRecord(AuditRecord.DOWNLOAD, USER, HeldStates.NEEDS_REVIEW,
                HeldStates.NEEDS_REVIEW, NOW, ITEM, DecisionRecord.INTEGRITY_FAILED)), held.audit);
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertNull(held.decision, "the decision of the review stays");
        assertFalse(siteLocks.of(SITE).isLocked());
    }

    @Test
    void anIntegrityFailureWhoseAuditCannotBeWrittenIsStillRefused() {
        held.bytes.set(0, "other bytes".getBytes(StandardCharsets.UTF_8));
        stores.failingAudit.add(held.path);

        assertEquals(DownloadRefusedException.Reason.INTEGRITY_FAILED, refusal());
    }

    @Test
    void anIntegrityFailureWhoseAuditFailsUncheckedIsStillAnIntegrityFailure() {
        held.bytes.set(0, "other bytes".getBytes(StandardCharsets.UTF_8));
        stores.brokenAudit.add(held.path);

        assertEquals(DownloadRefusedException.Reason.INTEGRITY_FAILED, refusal());
        assertEquals(List.of(), held.audit);
        assertFalse(siteLocks.of(SITE).isLocked());
    }

    @Test
    void aFileAccessThatCannotBeReadIsAFailureWithNoByteAndNoRecord() {
        access.unreadable = true;

        assertThrows(IllegalStateException.class, () -> downloads.download(SITE, id, ITEM));
        assertEquals(0, stores.fileReads);
        assertEquals(List.of(), held.audit);
        assertFalse(siteLocks.of(SITE).isLocked());
    }

    @Test
    void aDownloadWhoseAuditCannotBeWrittenSendsNoByte() {
        stores.failingAudit.add(held.path);

        assertThrows(QuarantineStoreException.class, () -> downloads.download(SITE, id, ITEM));
        assertFalse(siteLocks.of(SITE).isLocked());
    }

    @Test
    void aRejectOnAnotherServerBetweenTheRecordAndTheReadIsAConflictAndNoDownload() {
        stores.beforeFileRead = () -> {
            held.state = HeldStates.REJECTED;
            held.bytes.set(0, null);
        };

        assertEquals(DownloadRefusedException.Reason.CONFLICT, refusal());
        assertEquals(List.of(), held.audit);
    }

    @Test
    void aReadThatAnotherSessionInterruptsIsAConflict() {
        stores.staleOnFileRead.add(held.path);

        assertEquals(DownloadRefusedException.Reason.CONFLICT, refusal());
        assertEquals(List.of(), held.audit);
    }

    @Test
    void aFileDeletedAfterAReadThatDifferedIsAConflictAndNoIntegrityFailureIsRecorded() {
        held.bytes.set(0, "a partial read".getBytes(StandardCharsets.UTF_8));
        stores.beforeFileRead = () -> {
            if (stores.fileReads == 2) {
                // another server rejected the submission between the two reads
                held.state = HeldStates.REJECTED;
                held.bytes.set(0, null);
            }
        };

        assertEquals(DownloadRefusedException.Reason.CONFLICT, refusal());
        assertEquals(List.of(), held.audit);
    }

    @Test
    void aSecondReadThatMatchesTheIntakeIsAConflictAndNoIntegrityFailureIsRecorded() {
        byte[] intake = held.bytes.get(0);
        held.bytes.set(0, "a torn read".getBytes(StandardCharsets.UTF_8));
        stores.beforeFileRead = () -> {
            if (stores.fileReads == 2) {
                held.bytes.set(0, intake);
            }
        };

        assertEquals(DownloadRefusedException.Reason.CONFLICT, refusal());
        assertEquals(List.of(), held.audit);
    }

    @Test
    void aPassOfTheRunOrAnOperationThatHoldsTheSiteIsAConflict() {
        downloads.setSiteLocks(new SiteLocks() {
            @Override
            public boolean tryLock(String siteKey, Duration wait) {
                return false;
            }
        });

        assertEquals(DownloadRefusedException.Reason.CONFLICT, refusal());
        assertEquals(0, stores.fileReads);
    }

    @Test
    void aDownloadWhileAnotherThreadHoldsTheLockOfTheSiteIsAConflictAndReadsNothing() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread operation = new Thread(() -> {
            siteLocks.of(SITE).lock();
            try {
                locked.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                siteLocks.of(SITE).unlock();
            }
        });
        operation.start();
        try {
            assertTrue(locked.await(5, TimeUnit.SECONDS));

            assertEquals(DownloadRefusedException.Reason.CONFLICT, refusal());
            assertEquals(0, stores.fileReads, "no byte read while an operation holds the site");
            assertEquals(List.of(), held.audit);
        } finally {
            release.countDown();
            operation.join();
        }
    }

    @Test
    void aServerAdministratorWithNoRoleIsStillBoundByTheFileAccess() throws Exception {
        managers.manager = false;
        managers.files = false;
        managers.administrator = true;
        access.value = FileAccess.NONE;

        assertEquals(DownloadRefusedException.Reason.NOT_ALLOWED, refusal());
        assertEquals(0, stores.fileReads);

        access.value = FileAccess.DOWNLOAD;
        assertArrayEquals(CONTENT.getBytes(StandardCharsets.UTF_8), downloads.download(SITE, id, ITEM).bytes());
    }

    @Test
    void theReadRunsUnderTheLockOfTheSite() throws Exception {
        boolean[] lockedDuringRead = new boolean[1];
        stores.beforeFileRead = () -> {
            lockedDuringRead[0] = siteLocks.of(SITE).isHeldByCurrentThread();
        };

        downloads.download(SITE, id, ITEM);

        assertTrue(lockedDuringRead[0]);
    }
}
