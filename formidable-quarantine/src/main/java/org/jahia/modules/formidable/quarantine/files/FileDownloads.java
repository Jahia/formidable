package org.jahia.modules.formidable.quarantine.files;

import org.jahia.modules.formidable.quarantine.ops.Managers;
import org.jahia.modules.formidable.quarantine.run.SiteLocks;
import org.jahia.modules.formidable.quarantine.store.AuditRecord;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldFile;
import org.jahia.modules.formidable.quarantine.store.HeldFiles;
import org.jahia.modules.formidable.quarantine.store.HeldIds;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.ItemRecord;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.modules.formidable.quarantine.store.Sha256;
import org.jahia.modules.formidable.quarantine.store.StaleStateException;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The download of a held file by a reviewer, an OSGi service. It is not an operation of the state machine: it changes
 * no state, and writes one audit record with the user, the item and the time.
 *
 * <p>It checks, in this order, and each refusal sends no byte:</p>
 * <ol>
 * <li>the user holds {@value Managers#PERMISSION} and {@value Managers#FILE_PERMISSION} on the live site node, and the
 * site, the identifier and the item name a held file of that site: else {@code NOT_FOUND}, the same answer for all of
 * them;</li>
 * <li>the effective file access of the form is {@code download}: else {@code NOT_ALLOWED}; a setting that cannot be
 * read is a failure;</li>
 * <li>the submission is in {@code needsReview} and the file has its bytes: else {@code NOT_IN_REVIEW};</li>
 * <li>the SHA-256 of the bytes is the one of the intake: else the audit records {@code INTEGRITY_FAILED}, or an error
 * line when that record cannot be written, and the answer is {@code INTEGRITY_FAILED}; the submission stays in
 * {@code needsReview};</li>
 * <li>the audit record of the download is written: else a failure, and no byte.</li>
 * </ol>
 *
 * <p>Concurrency. The download holds the lock of the site in this JVM ({@link SiteLocks}), as an operation does, while
 * it reads: no operation and no pass of the run of this server changes the submission meanwhile. A reject or a release
 * of the values alone on another server deletes the bytes in one save: the read sees the bytes whole, or fails, which
 * answers {@code CONFLICT}. A SHA-256 that differs is read again before it is recorded: when the submission left
 * {@code needsReview} or lost its bytes meanwhile, the answer is {@code CONFLICT}, and no {@code INTEGRITY_FAILED} is
 * written for a file that another server deleted. The bytes are read into memory, then sent after the lock is
 * released: the answer never holds the lock while the client reads it.</p>
 */
@Component(service = FileDownloads.class, immediate = true)
public class FileDownloads {

    private static final Logger log = LoggerFactory.getLogger(FileDownloads.class);
    /** The name of an item, as the store writes it. */
    private static final Pattern ITEM = Pattern.compile("item\\d{1,4}");

    private final Managers managers;
    private final Clock clock;
    private QuarantineStore store;
    private CheckStore checkStore;
    private HeldFiles files;
    private FileAccessSource access;
    private SiteLocks siteLocks = new SiteLocks();

    public FileDownloads() {
        this(Managers.ofThePlatform(), Clock.systemUTC());
    }

    FileDownloads(Managers managers, Clock clock) {
        this.managers = managers;
        this.clock = clock;
    }

    @Reference
    public void setStore(QuarantineStore store) {
        this.store = store;
    }

    @Reference
    public void setCheckStore(CheckStore checkStore) {
        this.checkStore = checkStore;
    }

    @Reference
    public void setFiles(HeldFiles files) {
        this.files = files;
    }

    @Reference
    public void setAccess(FileAccessSource access) {
        this.access = access;
    }

    @Reference
    public void setSiteLocks(SiteLocks siteLocks) {
        this.siteLocks = siteLocks;
    }

    /**
     * Reads a held file for the user of the current request, and writes the audit record of the download.
     *
     * @param siteKey  the key of the site
     * @param id       the identifier of the held submission in the site, as the GraphQL API names it
     * @param itemName the item, such as {@code item0}
     * @return the bytes and the name of the file
     * @throws DownloadRefusedException when the download did not run, with its reason
     * @throws QuarantineStoreException when the repository failed, or the audit record could not be written: no byte
     */
    public Download download(String siteKey, String id, String itemName)
            throws DownloadRefusedException, QuarantineStoreException {
        String path = HeldIds.pathOf(siteKey, id);
        if (path == null || itemName == null || !ITEM.matcher(itemName).matches()) {
            throw new DownloadRefusedException(DownloadRefusedException.Reason.NOT_FOUND);
        }
        if (!managers.mayAccessFiles(siteKey)) {
            if (log.isInfoEnabled()) {
                log.info("Download of {} of {} refused to {}, who may not download the files of site {}", itemName,
                        path, managers.currentUserName(), siteKey);
            }
            throw new DownloadRefusedException(DownloadRefusedException.Reason.NOT_FOUND);
        }
        if (!siteLocks.tryLock(siteKey, SiteLocks.OPERATION_WAIT)) {
            throw new DownloadRefusedException(DownloadRefusedException.Reason.CONFLICT);
        }
        try {
            return downloadLocked(siteKey, path, itemName);
        } finally {
            siteLocks.of(siteKey).unlock();
        }
    }

    private Download downloadLocked(String siteKey, String path, String itemName)
            throws DownloadRefusedException, QuarantineStoreException {
        HeldRecord held = store.heldRecord(path).filter(found -> siteKey.equals(found.siteKey()))
                .orElseThrow(() -> new DownloadRefusedException(DownloadRefusedException.Reason.NOT_FOUND));
        Optional<ItemRecord> item = held.items().stream().filter(one -> itemName.equals(one.name())).findFirst();
        if (item.isEmpty()) {
            throw new DownloadRefusedException(DownloadRefusedException.Reason.NOT_FOUND);
        }
        if (access.ofForm(siteKey, held.formId()) != FileAccess.DOWNLOAD) {
            throw new DownloadRefusedException(DownloadRefusedException.Reason.NOT_ALLOWED);
        }
        if (!HeldStates.NEEDS_REVIEW.equals(held.state()) || !item.get().binaryPresent()) {
            throw new DownloadRefusedException(DownloadRefusedException.Reason.NOT_IN_REVIEW);
        }
        HeldFile file = readInReview(path, itemName);
        String user = managers.currentUserName();
        if (!Sha256.hex(file.bytes()).equals(file.sha256())) {
            throw integrityFailed(path, itemName, user);
        }
        // the audit first: a download that the audit does not record sends no byte
        checkStore.writeAudit(path, new AuditRecord(AuditRecord.DOWNLOAD, user, HeldStates.NEEDS_REVIEW,
                HeldStates.NEEDS_REVIEW, clock.instant(), itemName, null));
        if (log.isInfoEnabled()) {
            log.info("Held submission {}: {} downloaded by {}", path, itemName, user);
        }
        return new Download(file.fileName(), file.bytes());
    }

    /**
     * The bytes, read with the state in one session: the submission is still in {@code needsReview} with its bytes, or
     * the answer is a conflict, as for a read that another server's save interrupted.
     */
    private HeldFile readInReview(String path, String itemName)
            throws DownloadRefusedException, QuarantineStoreException {
        Optional<HeldFile> read;
        try {
            read = files.read(path, itemName);
        } catch (StaleStateException e) {
            throw new DownloadRefusedException(DownloadRefusedException.Reason.CONFLICT);
        }
        if (read.isEmpty() || !HeldStates.NEEDS_REVIEW.equals(read.get().state()) || !read.get().bytesPresent()) {
            throw new DownloadRefusedException(DownloadRefusedException.Reason.CONFLICT);
        }
        return read.get();
    }

    /**
     * A SHA-256 that differs: read once more, so that a file that another server deleted or changed state meanwhile
     * answers a conflict. A file that still differs in {@code needsReview} is recorded in the audit; when that record
     * cannot be written, an error line names it, and the download is refused either way.
     */
    private DownloadRefusedException integrityFailed(String path, String itemName, String user)
            throws DownloadRefusedException, QuarantineStoreException {
        HeldFile again = readInReview(path, itemName);
        if (Sha256.hex(again.bytes()).equals(again.sha256())) {
            // the bytes read first were not those of the item any more: no integrity failure to record
            return new DownloadRefusedException(DownloadRefusedException.Reason.CONFLICT);
        }
        try {
            checkStore.writeAudit(path, new AuditRecord(AuditRecord.DOWNLOAD, user, HeldStates.NEEDS_REVIEW,
                    HeldStates.NEEDS_REVIEW, clock.instant(), itemName, DecisionRecord.INTEGRITY_FAILED));
        } catch (QuarantineStoreException | RuntimeException e) {
            // this line stands for the missing record: the refusal stands either way
            if (log.isErrorEnabled()) {
                log.error("Held submission {}: the audit record INTEGRITY_FAILED of a refused download of {} by {} "
                        + "could not be written: {}", path, itemName, user, DownloadServlet.where(e));
            }
        }
        log.warn("Held submission {}: download of {} by {} refused, its SHA-256 differs from the intake", path,
                itemName, user);
        return new DownloadRefusedException(DownloadRefusedException.Reason.INTEGRITY_FAILED);
    }
}
