package org.jahia.modules.formidable.quarantine.graphql;

import org.jahia.modules.formidable.quarantine.chain.CheckTrace;
import org.jahia.modules.formidable.quarantine.files.FileAccess;
import org.jahia.modules.formidable.quarantine.files.FileAccessSource;
import org.jahia.modules.formidable.quarantine.ops.Managers;
import org.jahia.modules.formidable.quarantine.ops.Operation;
import org.jahia.modules.formidable.quarantine.ops.OperationRefusedException;
import org.jahia.modules.formidable.quarantine.ops.OperationResult;
import org.jahia.modules.formidable.quarantine.ops.QuarantineRetention;
import org.jahia.modules.formidable.quarantine.run.RunStoppedException;
import org.jahia.modules.formidable.quarantine.state.HeldState;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.HeldDetails;
import org.jahia.modules.formidable.quarantine.store.HeldIds;
import org.jahia.modules.formidable.quarantine.store.HeldQueries;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.modules.graphql.provider.dxm.BaseGqlClientException;
import org.jahia.modules.graphql.provider.dxm.DataFetchingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * The quarantine of one site, for a user that the resolver found to be a manager of it: every read and every operation
 * of a GraphQL request goes through one instance, which never reads outside the quarantine root of its site. The
 * instance lives for one request: it keeps what it read of each form, and reads the records of the held submissions
 * it answered in one session, on the first field that needs them. An operation reads the records and the form of its
 * submission before it answers, so that a failure of that read says that the operation ran.
 *
 * <p>Any failure answers a GraphQL error with a fixed message, but the trace of the checks: its failure answers the
 * recorded outcomes of each file with {@code checksListed} false. The log line names the site and the class of the
 * failure, or the path, never a value.</p>
 */
final class SiteQuarantine {

    static final int DEFAULT_LIMIT = 25;
    static final int MAX_LIMIT = 100;
    static final String READ_FAILED = "The quarantine tree could not be read";
    static final String OPERATION_FAILED = "The operation failed";
    static final String RAN_NOT_READ = "The operation ran, but the held submission could not be read again";
    static final String RUN_STOPPED = "A run of the quarantine of the site took its lock back before the actions after"
            + " release, which did not run: reload the held submission";
    static final String NOT_FOUND = "No held submission %s that the user manages";
    static final String ADMINISTRATORS_ONLY = "Server administrators only";
    static final String TOO_MANY_STATES = "states names each state once at most";
    private static final String READ_ACCESS = "read the file access";

    /** Runs an operation of a manager, as {@code QuarantineOperations.apply}. */
    @FunctionalInterface
    interface Operator {
        OperationResult apply(String path, Operation operation)
                throws OperationRefusedException, QuarantineStoreException;
    }

    /** Purges the old finished submissions of a site, as {@code QuarantineRetention.purge}. */
    @FunctionalInterface
    interface Purger {
        QuarantineRetention.Report purge(String siteKey, Integer olderThanDays) throws QuarantineStoreException;
    }

    /** Traces the checks of a held submission, as {@code QuarantineRun.trace}. */
    @FunctionalInterface
    interface CheckTracer {

        /** No trace: the files show the recorded outcomes alone. */
        CheckTracer NONE = (held, outcomes) -> Map.of();

        Map<String, List<CheckTrace.Traced>> trace(HeldRecord held, List<OutcomeRecord> outcomes)
                throws RepositoryException;
    }

    /** The services of the module that a request reads and changes the quarantine through. */
    record Services(QuarantineStore store, CheckStore checkStore, HeldQueries queries, Operator operator,
                    Purger purger, Managers managers, FormReader forms) {
    }

    @FunctionalInterface
    private interface StoreCall<T> {
        T call() throws QuarantineStoreException;
    }

    private static final HeldDetails NO_DETAILS = new HeldDetails(List.of(), null, List.of(), Map.of());

    private final String siteKey;
    private final Services services;
    private final Logger log;
    /** The file access of the platform, the site and the forms; none unless the API sets it. */
    private FileAccessSource fileAccess = FileAccessSource.NONE;
    /** The trace of the checks; none unless the API sets it. */
    private CheckTracer tracer = CheckTracer.NONE;
    /** Whether the user may download the files of the site, read once per request. */
    private Boolean mayAccessFiles;
    private FileAccess siteAccess;
    private final Map<String, GqlFileAccess> formAccess = new HashMap<>();
    private final Map<String, FormFacts> formFacts = new HashMap<>();
    /** The form of each held submission this request answered, by path. */
    private final Map<String, String> answered = new LinkedHashMap<>();
    private final Map<String, HeldDetails> details = new HashMap<>();
    /** The trace of the checks of each held submission whose checks this request read, by path. */
    private final Map<String, Map<String, List<CheckTrace.Traced>>> traces = new HashMap<>();
    /**
     * The totals this request counted, by form and states: each alias of a field reads the count once. An operation or
     * a purge forgets them.
     */
    private final Map<String, Long> totals = new HashMap<>();
    /** The forms of the folders below the root, listed once per request; an operation or a purge forgets them. */
    private List<String> formIds;

    SiteQuarantine(String siteKey, Services services) {
        this(siteKey, services, LoggerFactory.getLogger(SiteQuarantine.class));
    }

    SiteQuarantine(String siteKey, Services services, Logger log) {
        this.siteKey = siteKey;
        this.services = services;
        this.log = log;
    }

    String siteKey() {
        return siteKey;
    }

    /** Sets the trace of the checks that the field {@code files} reads. */
    SiteQuarantine withTracer(CheckTracer tracer) {
        this.tracer = tracer;
        return this;
    }

    /**
     * Why each check of the list of the form has an outcome for each item of the held submission, or has none: read
     * once per request. A failure gives no trace, and each file says that its checks are the recorded outcomes alone.
     */
    synchronized Map<String, List<CheckTrace.Traced>> traces(HeldRecord held, HeldDetails details) {
        return traces.computeIfAbsent(held.path(), path -> trace(held, details));
    }

    private Map<String, List<CheckTrace.Traced>> trace(HeldRecord held, HeldDetails details) {
        try {
            return tracer.trace(held, details.outcomes());
        } catch (RepositoryException | RuntimeException e) {
            // the class alone, as every failure of the API
            if (log.isWarnEnabled()) {
                log.warn("Could not trace the checks of {} in site {}: {}", held.path(), siteKey,
                        e.getClass().getName());
            }
            return Map.of();
        }
    }

    /** The trace reads a check as recorded for a file, and no outcome of the same content is found. */
    void recordNotFound(HeldRecord held, String itemName, String checkName) {
        log.warn("The check {} is recorded for the item {} of {} in site {}, and no outcome of its content was found",
                checkName, itemName, held.path(), siteKey);
    }

    /** Sets the file access that the fields {@code fileAccess} and {@code canAccessFiles} read. */
    SiteQuarantine withFileAccess(FileAccessSource source) {
        this.fileAccess = source;
        return this;
    }

    /** The effective file access of the site: the platform value, lowered by the site; read once per request. */
    synchronized GqlFileAccess siteFileAccess() {
        return GqlFileAccess.of(siteAccess());
    }

    private synchronized FileAccess siteAccess() {
        if (siteAccess == null) {
            siteAccess = guarded(READ_ACCESS, () -> fileAccess.ofSite(siteKey));
        }
        return siteAccess;
    }

    /**
     * The effective file access of a form of the site: the value of the site, read once per request, lowered by the
     * form; read once per form and request.
     */
    synchronized GqlFileAccess formFileAccess(String formId) {
        return formAccess.computeIfAbsent(formId == null ? "" : formId, key -> HeldIds.isFormId(key)
                ? guarded(READ_ACCESS, () -> GqlFileAccess.of(fileAccess.ofForm(siteKey, key, siteAccess())))
                : GqlFileAccess.NONE);
    }

    /**
     * Whether the user holds the file permission next to the manager permission on the site, read once per request. A
     * failure of the repository answers an error, never "no".
     */
    synchronized boolean mayAccessFiles() {
        if (mayAccessFiles == null) {
            mayAccessFiles = guarded("check the file permission", () -> services.managers().mayAccessFiles(siteKey));
        }
        return mayAccessFiles;
    }

    /**
     * The number of held submissions of the site in each state, every state listed: one count query per state, run
     * once per request whatever the number of aliases.
     */
    List<GqlStateCount> counts() {
        return guarded("count", () -> {
            List<GqlStateCount> counts = new ArrayList<>();
            for (GqlState state : GqlState.values()) {
                long count = total(null, Set.of(stored(state)));
                counts.add(new GqlStateCount(state, (int) Math.min(count, Integer.MAX_VALUE)));
            }
            return counts;
        });
    }

    /**
     * The forms of the site that have held submissions, each with their number, by title then identifier: one query of
     * the folders of the forms, then one count per form, read once per request as the counts are. A folder whose
     * identifier is not one of a form, or whose submissions the retention purged, is left out.
     */
    List<GqlForm> forms() {
        return guarded("list the forms", () -> {
            List<GqlForm> forms = new ArrayList<>();
            for (String formId : new TreeSet<>(formIds())) {
                long count = HeldIds.isFormId(formId) ? total(formId, Set.of()) : 0;
                if (count > 0) {
                    forms.add(new GqlForm(this, formId, (int) Math.min(count, Integer.MAX_VALUE)));
                }
            }
            forms.sort(Comparator.comparing((GqlForm form) -> form.getFormTitle() == null ? "" : form.getFormTitle(),
                    String.CASE_INSENSITIVE_ORDER));
            return forms;
        });
    }

    /** The identifiers of the folders of the forms, listed once per request. */
    private synchronized List<String> formIds() {
        if (formIds == null) {
            formIds = read(() -> services.queries().formIds(siteKey));
        }
        return formIds;
    }

    /** The count of the query of the form and the states, counted once per request. */
    private synchronized long total(String formId, Set<String> stored) {
        String key = formId + "|" + new TreeSet<>(stored);
        return totals.computeIfAbsent(key, ignored -> read(() -> services.queries().count(siteKey, formId, stored)));
    }

    /**
     * A page of the held submissions of the site, or of one of its forms, by time of intake, by a query of the
     * repository.
     *
     * @param formId the form, or {@code null} for every form; a value that is not a form identifier matches nothing
     * @param states the states to keep, each once at most, or {@code null} or empty for every state
     * @param offset the index of the first item; a negative or missing value is 0
     * @param limit  the size of the page, {@value #DEFAULT_LIMIT} when missing, at most {@value #MAX_LIMIT}
     * @param newestFirst {@code true} for the newest first; {@code null} or {@code false} for the oldest first
     */
    GqlSubmissionPage page(String formId, List<GqlState> states, Integer offset, Integer limit, Boolean newestFirst) {
        boolean newest = Boolean.TRUE.equals(newestFirst);
        int from = offset == null ? 0 : Math.max(0, offset);
        int size = limit == null ? DEFAULT_LIMIT : Math.min(Math.max(0, limit), MAX_LIMIT);
        if (states != null && states.size() > GqlState.values().length) {
            throw new DataFetchingException(TOO_MANY_STATES);
        }
        if (formId != null && !HeldIds.isFormId(formId)) {
            return new GqlSubmissionPage(0, from, size, List.of());
        }
        return guarded("list", () -> {
            Set<String> stored = new HashSet<>();
            if (states != null && !states.isEmpty()) {
                EnumSet.copyOf(states).forEach(state -> stored.add(stored(state)));
            }
            long total = total(formId, stored);
            List<HeldRecord> records = total == 0 || from >= total ? List.of()
                    : read(() -> services.queries().page(siteKey, formId, stored, from, size, newest));
            List<GqlHeldSubmission> items = records.stream().map(this::answer).toList();
            return new GqlSubmissionPage((int) Math.min(total, Integer.MAX_VALUE), from, size, items);
        });
    }

    /**
     * The held submission of the site with this identifier, or {@code null} when the site has none: the identifier
     * names a path below the root of the site, and the record names the site, as the query of a page requires.
     */
    GqlHeldSubmission submission(String id) {
        String path = HeldIds.pathOf(siteKey, id);
        if (path == null) {
            return null;
        }
        return guarded("read", () -> read(() -> services.store().heldRecord(path))
                .filter(held -> siteKey.equals(held.siteKey())).map(this::answer).orElse(null));
    }

    /**
     * Runs the operation as the user of the request, then answers the held submission as the operation left it. The
     * operations check the permission on the site again, and write the audit record with the name of the user.
     *
     * @throws BaseGqlClientException the error of {@link Refusal#of}, with the code NOT_FOUND when the site has no such
     *                               held submission, or CONFLICT when the state does not allow the operation, or a
     *                               run holds the site, moved the submission first or took its lock back before the
     *                               actions after release ({@link #RUN_STOPPED}): no action after release ran
     * @throws DataFetchingException when the operation failed, or, with its own message, when it ran but the
     *                               submission could not be read again
     */
    GqlHeldSubmission operate(String id, GqlOperation operation) {
        String path = HeldIds.pathOf(siteKey, id);
        if (path == null || operation == null) {
            throw Refusal.of(String.format(NOT_FOUND, id), Refusal.Code.NOT_FOUND);
        }
        apply(id, path, operation);
        forget(path);
        forgetTotals();
        GqlHeldSubmission after;
        try {
            after = submission(id);
            if (after != null) {
                // read now what the fields of the answer read, so a failure says that the operation ran
                details(path);
                form(after.getFormId());
            }
        } catch (RuntimeException e) {
            log.warn("The operation {} on {} ran, and the submission could not be read again", operation, path);
            throw new DataFetchingException(RAN_NOT_READ);
        }
        if (after == null) {
            throw new DataFetchingException(RAN_NOT_READ);
        }
        return after;
    }

    /** Runs the operation, and answers each refusal or failure of it with its GraphQL error. */
    private void apply(String id, String path, GqlOperation operation) {
        try {
            services.operator().apply(path, operation.operation());
        } catch (OperationRefusedException e) {
            throw e.reason() == OperationRefusedException.Reason.CONFLICT
                    ? Refusal.of(e.getMessage(), Refusal.Code.CONFLICT)
                    : Refusal.of(String.format(NOT_FOUND, id), Refusal.Code.NOT_FOUND);
        } catch (RunStoppedException e) {
            // a conflict with the run, not a failure: no action after release ran, and the submission waits
            if (log.isInfoEnabled()) {
                log.info("The operation {} on {} stopped: {}", operation, path, e.getMessage());
            }
            throw Refusal.of(RUN_STOPPED, Refusal.Code.CONFLICT);
        } catch (QuarantineStoreException e) {
            if (log.isWarnEnabled()) {
                log.warn("The operation {} on {} failed: {}", operation, path, e.getMessage());
            }
            throw new DataFetchingException(OPERATION_FAILED);
        } catch (RuntimeException e) {
            // the class alone: the message of an action that a release or a resume ran may quote a held value
            if (log.isWarnEnabled()) {
                log.warn("The operation {} on {} failed with {}", operation, path, e.getClass().getName());
            }
            throw new DataFetchingException(OPERATION_FAILED);
        }
    }

    /**
     * Purges the completed and rejected held submissions of the site older than the limit, and says whose limit
     * applied: a limit of the platform kept because the settings of the site could not be read is
     * {@link GqlRetentionLimit#PLATFORM_UNREAD}. Server administrators only: the retention is a setting of the
     * platform.
     *
     * @param olderThanDays the limit for this call, or {@code null} for the limit of the site; never negative
     */
    GqlPurgeReport purge(Integer olderThanDays) {
        if (!services.managers().isServerAdministrator()) {
            throw Refusal.of(ADMINISTRATORS_ONLY, Refusal.Code.FORBIDDEN);
        }
        if (olderThanDays != null && olderThanDays < 0) {
            throw new DataFetchingException("olderThanDays is a number of days");
        }
        return guarded("purge", () -> {
            QuarantineRetention.Report report = read(() -> services.purger().purge(siteKey, olderThanDays));
            forgetTotals();
            return new GqlPurgeReport(report.retentionDays(), GqlRetentionLimit.of(report.limit()),
                    ids(report.purged()), ids(report.failed()));
        });
    }

    FormFacts form(String formId) {
        return guarded("read a form", () -> formFacts.computeIfAbsent(formId, this::readForm));
    }

    private FormFacts readForm(String formId) {
        try {
            return HeldIds.isFormId(formId) ? services.forms().read(siteKey, formId) : FormFacts.NONE;
        } catch (RepositoryException e) {
            if (log.isWarnEnabled()) {
                log.warn("Could not read form {} of site {}: {}", formId, siteKey, e.getMessage());
            }
            throw new DataFetchingException(READ_FAILED);
        }
    }

    /**
     * The records of the held submission: read with those of every submission this request answered and has not read
     * yet, in one session, and the public values of those whose form shows them.
     */
    synchronized HeldDetails details(String path) {
        HeldDetails known = details.get(path);
        if (known != null) {
            return known;
        }
        return guarded("read the records", () -> {
            List<String> batch = new ArrayList<>();
            Set<String> withValues = new HashSet<>();
            for (Map.Entry<String, String> held : answered.entrySet()) {
                if (!details.containsKey(held.getKey())) {
                    batch.add(held.getKey());
                    if (form(held.getValue()).showValues()) {
                        withValues.add(held.getKey());
                    }
                }
            }
            if (!batch.contains(path)) {
                batch.add(path);
            }
            Map<String, HeldDetails> read = read(() -> services.checkStore().details(batch, withValues));
            batch.forEach(one -> details.put(one, read.getOrDefault(one, NO_DETAILS)));
            return details.get(path);
        });
    }

    /** Runs a read of a field, and answers any failure but a GraphQL error with the fixed message. */
    <T> T guarded(String what, Supplier<T> call) {
        try {
            return call.get();
        } catch (BaseGqlClientException e) {
            throw e;
        } catch (RuntimeException e) {
            // the class alone: a message may name a property or quote a value
            if (log.isWarnEnabled()) {
                log.warn("Could not {} in the quarantine of site {}: {}", what, siteKey, e.getClass().getName());
            }
            throw new DataFetchingException(READ_FAILED);
        }
    }

    /** An operation changed the held submission: the next read reads its records and traces its checks again. */
    private synchronized void forget(String path) {
        details.remove(path);
        traces.remove(path);
    }

    /** An operation or a purge changed the counts: the next read counts again, and lists the forms again. */
    private synchronized void forgetTotals() {
        totals.clear();
        formIds = null;
    }

    private GqlHeldSubmission answer(HeldRecord held) {
        answered.put(held.path(), held.formId());
        return new GqlHeldSubmission(this, held);
    }

    private static String stored(GqlState state) {
        return HeldState.valueOf(state.name()).value();
    }

    private List<String> ids(List<String> paths) {
        return paths.stream().map(path -> HeldIds.idOf(siteKey, path)).toList();
    }

    private <T> T read(StoreCall<T> call) {
        try {
            return call.call();
        } catch (QuarantineStoreException e) {
            if (log.isWarnEnabled()) {
                log.warn("Could not read the quarantine tree of site {}: {}", siteKey, e.getMessage());
            }
            throw new DataFetchingException(READ_FAILED);
        }
    }
}
