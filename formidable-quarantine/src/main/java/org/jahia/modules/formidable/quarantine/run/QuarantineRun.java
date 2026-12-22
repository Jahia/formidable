package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.engine.api.DeferredActions;
import org.jahia.modules.formidable.quarantine.api.CheckSettings;
import org.jahia.modules.formidable.quarantine.api.Qualifier;
import org.jahia.modules.formidable.quarantine.api.QuarantineRunException;
import org.jahia.modules.formidable.quarantine.api.QuarantineRunInProgressException;
import org.jahia.modules.formidable.quarantine.api.QuarantineRunStoppedException;
import org.jahia.modules.formidable.quarantine.api.QuarantineRunner;
import org.jahia.modules.formidable.quarantine.api.RunReport;
import org.jahia.modules.formidable.quarantine.api.RunnerSettings;
import org.jahia.modules.formidable.quarantine.chain.ChainCheck;
import org.jahia.modules.formidable.quarantine.chain.ChainReason;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace;
import org.jahia.modules.formidable.quarantine.chain.OutcomeKey;
import org.jahia.modules.formidable.quarantine.chain.RecordedOutcome;
import org.jahia.modules.formidable.quarantine.digest.ReviewDigest;
import org.jahia.modules.formidable.quarantine.state.Backoff;
import org.jahia.modules.formidable.quarantine.state.HeldEvent;
import org.jahia.modules.formidable.quarantine.state.HeldState;
import org.jahia.modules.formidable.quarantine.store.AuditRecord;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldIds;
import org.jahia.modules.formidable.quarantine.store.HeldQueries;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.modules.formidable.quarantine.store.RunLock;
import org.jahia.modules.formidable.quarantine.store.StaleStateException;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The run of the checks over the due held submissions of a site, an OSGi service. The scheduled run of the module
 * starts it on the processing server ({@code schedule.RunSchedule}), and "run now" starts it through
 * {@link QuarantineRunner}. One run makes one pass over each due submission ({@link SubmissionRun}), each under the
 * system sessions of the stores. A submission that fails is reported, and the pass goes on with the next one.
 *
 * <p>One pass at a time on a site: a pass takes the lock of its site in this JVM ({@link SiteLocks}), which the
 * operations of a manager take too, then the lock of the run of the site in the repository ({@link RunLock}) before
 * it reads, across the cluster. Before each submission and before each call of a check or of the actions after
 * release, it checks that its lease is still valid, and extends the lease once half of it has gone by; a pass that
 * lost its lease stops before the call. The locks narrow the window; the guard is the compare-and-set of each state
 * move ({@link Transitions}): a submission moved by another run or an operation is skipped.</p>
 *
 * <p>A submission is due when its state is {@code held} or {@code checking}, with no next attempt or a next attempt
 * that is not in the future. A run that ignores the schedule takes every submission in one of these two states. A pass
 * reads only these, the first ones up to its cap, by the queries of {@link HeldQueries#due}, runs them form by form,
 * and checks each again before it runs it.</p>
 *
 * <p>Once a pass released its locks, it hands its report to the {@link ReviewDigest}, a pass that stopped on a lost
 * lease or failed included: only the server that ran the pass sends its digest.</p>
 */
@Component(service = {QuarantineRun.class, QuarantineRunner.class}, configurationPid = QuarantineRun.PID,
        immediate = true)
@Designate(ocd = RunConfig.class)
public class QuarantineRun implements QuarantineRunner {

    private static final Logger log = LoggerFactory.getLogger(QuarantineRun.class);

    /** The PID of the configuration of the run. */
    public static final String PID = "org.jahia.modules.formidable.quarantine.run";
    /** How long the lock of the run of a site stays held after a server stopped without releasing it. */
    static final Duration DEFAULT_LEASE = Duration.ofMinutes(10);
    /** The most due submissions that one pass takes, in the order of {@link HeldQueries#due}. */
    static final int DEFAULT_MAX_PER_PASS = 500;

    private final CheckList checkList;
    private final FormPolicies policies;
    private final Clock clock;
    private final Map<String, Qualifier> qualifiers = new ConcurrentHashMap<>();
    private final AtomicReference<RunSettings> settings = new AtomicReference<>(RunSettings.DEFAULT);
    private final AtomicReference<Duration> lease = new AtomicReference<>(DEFAULT_LEASE);
    private final AtomicInteger maxPerPass = new AtomicInteger(DEFAULT_MAX_PER_PASS);
    private QuarantineStore store;
    private CheckStore checkStore;
    private HeldQueries queries;
    private DeferredActions actions;
    private RunLock runLock;
    private SiteLocks siteLocks = new SiteLocks();
    private final AtomicReference<ReviewDigest> digest = new AtomicReference<>(ReviewDigest.NONE);
    /** The threads of the calls of the checks, so that a call that never returns never holds the run of a site. */
    private final CheckCalls checkCalls = new CheckCalls();

    public QuarantineRun() {
        this(new JcrCheckList(), new JcrFormPolicies(), Clock.systemUTC());
    }

    /** A run whose forms all have the default policy. */
    QuarantineRun(CheckList checkList, Clock clock) {
        this(checkList, formId -> FormPolicy.DEFAULT, clock);
    }

    QuarantineRun(CheckList checkList, FormPolicies policies, Clock clock) {
        this.checkList = checkList;
        this.policies = policies;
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

    /** The query of the due submissions of a pass, so that a pass reads no record that it does not take. */
    @Reference
    public void setQueries(HeldQueries queries) {
        this.queries = queries;
    }

    @Reference
    public void setActions(DeferredActions actions) {
        this.actions = actions;
    }

    @Reference
    public void setRunLock(RunLock runLock) {
        this.runLock = runLock;
    }

    /** The locks per site that the operations share; a test that sets none gets locks of its own. */
    @Reference
    public void setSiteLocks(SiteLocks siteLocks) {
        this.siteLocks = siteLocks;
    }

    /**
     * The review digest that a pass sends once it released its locks. It is optional: a digest that is missing, or whose
     * component failed to start, sends nothing and never stops the run.
     */
    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC, unbind = "unsetDigest")
    public void setDigest(ReviewDigest digest) {
        this.digest.set(digest);
    }

    public void unsetDigest(ReviewDigest digest) {
        this.digest.compareAndSet(digest, ReviewDigest.NONE);
    }

    /** Every qualifier of the platform, matched to a check node by its node type. */
    @Reference(service = Qualifier.class, cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC,
            unbind = "removeQualifier")
    public void addQualifier(Qualifier qualifier) {
        qualifiers.put(qualifier.getNodeType(), qualifier);
    }

    public void removeQualifier(Qualifier qualifier) {
        qualifiers.remove(qualifier.getNodeType(), qualifier);
    }

    /**
     * Why each check of the list of the form has an outcome for each item of a held submission, or has none, for a
     * manager. The list is the one of the live form now, which a contributor may have changed since the run. Each item
     * gets a file as the run builds one, with its bytes closed, whether its bytes are present or not: a qualifier that
     * opens a file in {@code appliesTo} gets an {@link java.io.IOException}.
     *
     * @param outcomes the outcomes the store recorded for the held submission
     * @return the trace of each item, by its name; empty when the form is gone
     * @throws RepositoryException when the list of the form cannot be read
     */
    public Map<String, List<CheckTrace.Traced>> trace(HeldRecord held, List<OutcomeRecord> outcomes)
            throws RepositoryException {
        List<CheckSettings> list;
        try {
            list = checkList.of(held.formId());
        } catch (ItemNotFoundException gone) {
            return Map.of();
        }
        List<ChainCheck> checks = list.stream().map(check -> new ChainCheck(check, qualifiers.get(check.nodeType())))
                .toList();
        boolean decided = !HeldStates.HELD.equals(held.state()) && !HeldStates.CHECKING.equals(held.state());
        ItemAccess closed = new ItemAccess();
        List<ItemFile> files = held.items().stream().map(item -> new ItemFile(held.path(), item, closed)).toList();
        Map<OutcomeKey, RecordedOutcome> recorded = OutcomeCodec.recorded(outcomes, files, checks);
        Map<String, List<CheckTrace.Traced>> traces = new LinkedHashMap<>();
        for (ItemFile file : files) {
            traces.put(file.itemName(), CheckTrace.of(checks, file, recorded, decided));
        }
        return traces;
    }

    @Activate
    @Modified
    public void configure(RunConfig config) {
        RunSettings configured = RunSettings.of(config);
        settings.set(configured);
        if (config.lockLeaseSeconds() > 0) {
            lease.set(Duration.ofSeconds(config.lockLeaseSeconds()));
        } else {
            if (log.isWarnEnabled()) {
                log.warn("lockLeaseSeconds={} is not positive: the lease of the lock of the run is {}",
                        config.lockLeaseSeconds(), DEFAULT_LEASE);
            }
            lease.set(DEFAULT_LEASE);
        }
        if (config.maxSubmissionsPerPass() > 0) {
            maxPerPass.set(config.maxSubmissionsPerPass());
        } else {
            if (log.isWarnEnabled()) {
                log.warn("maxSubmissionsPerPass={} is not positive: a pass takes {} submissions at most",
                        config.maxSubmissionsPerPass(), DEFAULT_MAX_PER_PASS);
            }
            maxPerPass.set(DEFAULT_MAX_PER_PASS);
        }
        if (log.isInfoEnabled()) {
            log.info("Run of the quarantine configured: allowInProcessFirst={}, maxAttempts={}, lease={}, "
                    + "checkTimeout={}, maxSubmissionsPerPass={}", configured.allowInProcessFirst(),
                    configured.backoff().maxAttempts(), lease.get(), configured.checkTimeout(), maxPerPass.get());
        }
    }

    /** Interrupts the calls of the checks still running: a call left behind by a time-out, or a pass that stops. */
    @Deactivate
    public void deactivate() {
        checkCalls.close();
    }

    /** @return how long the lock of the run of a site is leased, from {@code lockLeaseSeconds} */
    public Duration leaseLength() {
        return lease.get();
    }

    /** @return the settings the next run applies */
    public RunSettings settings() {
        return settings.get();
    }

    @Override
    public RunnerSettings runnerSettings() {
        RunSettings current = settings.get();
        return new RunnerSettings(current.allowInProcessFirst(), current.backoff().maxAttempts(),
                current.backoff().delay(1).toSeconds(), current.backoff().delay(Integer.MAX_VALUE).toSeconds());
    }

    @Override
    public RunReport runNow(String siteKey, String formId, boolean ignoreSchedule) throws QuarantineRunException {
        if (!HeldIds.isNodeName(siteKey)) {
            throw new IllegalArgumentException("Not a site key");
        }
        try {
            return run(siteKey, formId, ignoreSchedule);
        } catch (RunLockedException e) {
            throw new QuarantineRunInProgressException(e.getMessage(), e);
        } catch (PassStoppedException e) {
            throw new QuarantineRunStoppedException(e.getMessage(), e.report(), e);
        } catch (QuarantineStoreException e) {
            throw new QuarantineRunException(e.getMessage(), e);
        }
    }

    /**
     * The release of the module, for an operation that releases or resumes a submission by hand: call it with the
     * state {@code releasing}, once the state machine moved the submission there. It reads the policy of the form too,
     * for a reject that releases the values alone.
     */
    public Release release() {
        return new Release(store, checkStore, actions, new Transitions(store), clock, policies);
    }

    /**
     * Makes one pass over the due held submissions of the site, as {@link #tryRun} does, and fails when another run
     * holds the lock of the run of the site.
     *
     * @throws RunLockedException       when another run holds the lock of the site: nothing was read
     * @throws QuarantineStoreException when the tree cannot be read
     */
    public RunReport run(String siteKey, String formId, boolean ignoreSchedule) throws QuarantineStoreException {
        Optional<RunReport> report = tryRun(siteKey, formId, ignoreSchedule);
        if (report.isEmpty()) {
            throw new RunLockedException("A run of the quarantine of site " + siteKey + " is in progress");
        }
        return report.get();
    }

    /**
     * Makes one pass over the due held submissions of the site. One pass at a time on a site: in this JVM, under the
     * lock of the site, which the operations of a manager take too; and across the cluster, under the lock of the run
     * of the site in the repository, taken before the run reads.
     *
     * @param siteKey        the key of the site
     * @param formId         the identifier of the one form to run, or {@code null} for every form of the site
     * @param ignoreSchedule true to take every submission in state {@code held} or {@code checking}, whatever its next
     *                       attempt says
     * @return the submissions processed, with the state of each after the run, or none with no lock of the run taken
     *         when the site has no quarantine tree or no form in it; empty when another run holds the lock of the
     *         site, in this JVM for longer than {@link SiteLocks#OPERATION_WAIT} or in the repository, and nothing
     *         was read
     * @throws PassStoppedException when the pass lost the lock of the run of its site and stopped: it carries the
     *                              report of the submissions processed before the stop
     * @throws QuarantineStoreException when the pass failed: the digest of the submissions it processed before the
     *                                  failure still goes out; or, before any lock and any read, when the site key
     *                                  cannot name a site node ({@link HeldIds#isNodeName})
     */
    public Optional<RunReport> tryRun(String siteKey, String formId, boolean ignoreSchedule)
            throws QuarantineStoreException {
        if (!HeldIds.isNodeName(siteKey)) {
            throw new QuarantineStoreException("Not the name of a site node: " + siteKey);
        }
        List<RunReport.Processed> processed = new ArrayList<>();
        Optional<RunReport> report;
        try {
            report = locked(siteKey, formId, ignoreSchedule, processed);
        } catch (QuarantineStoreException | RuntimeException e) {
            // what the pass did before it stopped or failed is done: its digest goes out, the rest waits for a next pass
            sendDigest(new RunReport(siteKey, formId, processed));
            throw e;
        }
        report.ifPresent(this::sendDigest);
        return report;
    }

    /** Sends the digest of a pass, after the locks: a failure to send is logged, and never fails the run. */
    private void sendDigest(RunReport report) {
        ReviewDigest current = digest.get();
        try {
            current.afterRun(report);
        } catch (RuntimeException e) {
            if (log.isWarnEnabled()) {
                log.warn("Review digest of site {}: failed with {}, the run is not affected", report.siteKey(),
                        e.getClass().getName());
            }
        }
    }

    private Optional<RunReport> locked(String siteKey, String formId, boolean ignoreSchedule,
            List<RunReport.Processed> processed) throws QuarantineStoreException {
        if (!siteLocks.tryLock(siteKey, SiteLocks.OPERATION_WAIT)) {
            log.info("Run of the quarantine of site {} skipped: a run or an operation of this server holds it",
                    siteKey);
            return Optional.empty();
        }
        try {
            if (checkStore.forms(siteKey).isEmpty()) {
                log.info("Run of the quarantine of site {}: no quarantine tree or no form in it, no lock taken",
                        siteKey);
                return Optional.of(new RunReport(siteKey, formId, List.of()));
            }
            Duration leaseLength = lease.get();
            Optional<RunLock.Lease> taken = runLock.take(siteKey, leaseLength);
            if (taken.isEmpty()) {
                log.info("Run of the quarantine of site {} skipped: another run holds its lock", siteKey);
                return Optional.empty();
            }
            try {
                return Optional.of(pass(siteKey, formId, ignoreSchedule,
                        new LeaseKeeper(taken.get(), leaseLength, clock), processed));
            } finally {
                taken.get().release();
            }
        } finally {
            siteLocks.of(siteKey).unlock();
        }
    }

    /** Runs the pass, adding each submission it processed to {@code processed}, which a caller reads after a failure. */
    private RunReport pass(String siteKey, String formId, boolean ignoreSchedule, LeaseKeeper runLease,
            List<RunReport.Processed> processed) throws QuarantineStoreException {
        long started = System.nanoTime();
        Instant now = clock.instant();
        RunSettings current = settings.get();
        SubmissionRun submissionRun = new SubmissionRun(store, checkStore, checkList, qualifiers::get, release(),
                new SubmissionRun.PassContext(current, clock, runLease::kept, checkCalls));
        int cap = maxPerPass.get();
        List<HeldRecord> due = queries.due(siteKey, formId, now, ignoreSchedule, cap);
        try {
            for (HeldRecord heldRecord : byForm(due)) {
                runLease.keptOrStop();
                if (isDue(heldRecord, now, ignoreSchedule)) {
                    processed.add(process(submissionRun, heldRecord));
                }
            }
        } catch (RunStoppedException e) {
            if (log.isWarnEnabled()) {
                log.warn("Run of the quarantine of site {} stopped after {} held submissions: {}", siteKey,
                        processed.size(), e.getMessage());
            }
            throw new PassStoppedException(e.getMessage(), new RunReport(siteKey, formId, processed));
        }
        if (log.isInfoEnabled()) {
            log.info("Run of the quarantine of site {}: {} held submissions processed in {} ms{}", siteKey,
                    processed.size(), Duration.ofNanos(System.nanoTime() - started).toMillis(),
                    due.size() < cap ? "" : ", the cap of the pass reached: the next pass takes the rest");
        }
        return new RunReport(siteKey, formId, processed);
    }

    /** The submissions form by form, each form at the place of its first submission, each in the order given. */
    static List<HeldRecord> byForm(List<HeldRecord> ordered) {
        Map<String, List<HeldRecord>> forms = new LinkedHashMap<>();
        for (HeldRecord held : ordered) {
            forms.computeIfAbsent(held.formId(), form -> new ArrayList<>()).add(held);
        }
        return forms.values().stream().flatMap(List::stream).toList();
    }

    static boolean isDue(HeldRecord held, Instant now, boolean ignoreSchedule) {
        if (!HeldStates.HELD.equals(held.state()) && !HeldStates.CHECKING.equals(held.state())) {
            return false;
        }
        return ignoreSchedule || held.nextAttempt() == null || !held.nextAttempt().isAfter(now);
    }

    private RunReport.Processed process(SubmissionRun submissionRun, HeldRecord held) throws RunStoppedException {
        try {
            HeldState state = submissionRun.run(held);
            auditIfStopped(held, state);
            return new RunReport.Processed(held.path(), held.formId(), held.state(), state.value(), null);
        } catch (RunStoppedException e) {
            throw e;
        } catch (StaleStateException e) {
            // another run or an operation moved it first: it is theirs, and this pass leaves it alone
            if (log.isInfoEnabled()) {
                log.info("Held submission {}: moved by another run or operation, the pass skips it", held.path());
            }
            return new RunReport.Processed(held.path(), held.formId(), held.state(), stateOf(held.path()),
                    RunReport.Processed.MOVED);
        } catch (QuarantineStoreException | RepositoryException e) {
            log.warn("Held submission {}: the run failed, the pass goes on: {}", held.path(), e.toString());
            return failed(held, e.getClass().getSimpleName() + ": " + e.getMessage(), submissionRun.wrotePass());
        } catch (RuntimeException e) {
            // the class alone: the message of an unexpected failure, such as one of an action, may quote a held value
            log.warn("Held submission {}: the run failed with {}, the pass goes on", held.path(),
                    e.getClass().getName());
            return failed(held, e.getClass().getSimpleName(), submissionRun.wrotePass());
        }
    }

    /**
     * @param held      the submission as the pass listed it
     * @param wrotePass whether the pass wrote a new {@code PASS} before it failed
     */
    private RunReport.Processed failed(HeldRecord held, String error, boolean wrotePass) {
        Optional<HeldRecord> stored = storedRecord(held.path());
        if (stored.isEmpty()) {
            return new RunReport.Processed(held.path(), held.formId(), held.state(), null, error);
        }
        HeldRecord storedHeld = stored.get();
        String reached = storedHeld.state();
        if (HeldStates.RELEASING.equals(reached)) {
            // a release that stopped half way: a manager resumes or rejects it, and the audit says how it got there
            writeRunAudit(held, reached);
        } else if (HeldStates.HELD.equals(reached) || HeldStates.CHECKING.equals(reached)) {
            reached = waitForBackoff(held, storedHeld, wrotePass);
            if (HeldStates.NEEDS_REVIEW.equals(reached)) {
                writeRunAudit(held, reached);
            }
        }
        return new RunReport.Processed(held.path(), held.formId(), held.state(), reached, error);
    }

    /**
     * Counts a failed pass as an attempt, by the rule of a pass with no verdict, so the scheduled run comes back after
     * the back-off and not on each tick. The count starts from the attempts the pass listed: a count that the pass
     * wrote before it failed is the same one. Once the attempts are exhausted, the submission goes to review, as it
     * does after passes whose checks never answer.
     *
     * @return the state the submission is left in
     */
    private String waitForBackoff(HeldRecord listed, HeldRecord stored, boolean wrotePass) {
        String path = stored.path();
        int attempts = SubmissionRun.attemptsAfter(listed, wrotePass);
        Backoff backoff = settings.get().backoff();
        String reached = backoff.exhausted(attempts) ? review(stored) : stored.state();
        boolean inReview = HeldStates.NEEDS_REVIEW.equals(reached);
        if (!inReview && !HeldStates.HELD.equals(reached) && !HeldStates.CHECKING.equals(reached)) {
            // another run or an operation moved it: the attempts are no longer the run's to write
            return reached;
        }
        try {
            store.setAttempts(path, attempts, inReview ? null : backoff.nextAttempt(attempts, clock.instant()));
        } catch (QuarantineStoreException e) {
            log.warn("Held submission {}: the next attempt after the failure could not be written: {}", path,
                    e.toString());
        }
        return reached;
    }

    /**
     * Sends a submission whose failed passes exhausted the attempts to review, then writes the decision
     * {@code ATTEMPTS_EXHAUSTED}, with no item and no check. A decision written since the submission entered its
     * state, by a pass that failed after it decided, such as a reject whose deletion failed, stays: the next pass
     * applies it again.
     *
     * @return {@code needsReview}, or the state the submission is left in: the stored one when it keeps its decision,
     *         or the one read again after a failed move
     */
    private String review(HeldRecord stored) {
        String path = stored.path();
        try {
            Optional<DecisionRecord> decided = checkStore.decision(path).filter(decision -> since(decision, stored));
            if (decided.isPresent()) {
                log.info("Held submission {}: its attempts are exhausted, it keeps the decision {} for the next pass",
                        path, decided.get().reason());
                return stored.state();
            }
            moveToReview(stored);
        } catch (QuarantineStoreException e) {
            log.warn("Held submission {}: could not go to review after its failed passes: {}", path, e.toString());
            return stateOf(path);
        } catch (RuntimeException e) {
            log.warn("Held submission {}: could not go to review after its failed passes: {}", path,
                    e.getClass().getName());
            return stateOf(path);
        }
        log.info("Held submission {}: its passes keep failing, the checks stopped on {}", path,
                ChainReason.ATTEMPTS_EXHAUSTED);
        try {
            checkStore.writeDecision(path, new DecisionRecord(ChainReason.ATTEMPTS_EXHAUSTED.name(), null, null, null,
                    null, clock.instant()));
        } catch (QuarantineStoreException e) {
            log.warn("Held submission {}: in review, but its decision {} could not be written: {}", path,
                    ChainReason.ATTEMPTS_EXHAUSTED, e.toString());
        } catch (RuntimeException e) {
            log.warn("Held submission {}: in review, but its decision {} could not be written: {}", path,
                    ChainReason.ATTEMPTS_EXHAUSTED, e.getClass().getName());
        }
        return HeldStates.NEEDS_REVIEW;
    }

    /** A decision with no time, or a submission with no time of change, counts as written since: it stays. */
    private static boolean since(DecisionRecord decision, HeldRecord stored) {
        return decision.at() == null || stored.changedAt() == null || !decision.at().isBefore(stored.changedAt());
    }

    private void moveToReview(HeldRecord stored) throws QuarantineStoreException {
        Transitions transitions = new Transitions(store);
        HeldState from = HeldState.fromValue(stored.state());
        if (from == HeldState.HELD) {
            from = transitions.move(stored.path(), from, HeldEvent.START);
        }
        transitions.move(stored.path(), from, HeldEvent.REVIEW);
    }

    private Optional<HeldRecord> storedRecord(String path) {
        try {
            return store.heldRecord(path);
        } catch (QuarantineStoreException e) {
            log.warn("Held submission {}: its stored state could not be read, the run writes nothing on it: {}", path,
                    e.toString());
            return Optional.empty();
        }
    }

    /**
     * One audit record when the run released, rejected or sent the submission to review, with no user: the run moved
     * the state, not a manager. A submission that keeps checking gets none. A failure to write it is logged: the state
     * already moved.
     */
    private void auditIfStopped(HeldRecord held, HeldState state) {
        if (state == HeldState.COMPLETED || state == HeldState.REJECTED || state == HeldState.NEEDS_REVIEW) {
            writeRunAudit(held, state.value());
        }
    }

    private void writeRunAudit(HeldRecord held, String reached) {
        try {
            checkStore.writeAudit(held.path(), new AuditRecord(AuditRecord.RUN, null, held.state(), reached,
                    clock.instant()));
        } catch (QuarantineStoreException e) {
            log.warn("Held submission {}: the audit record of the run could not be written: {}", held.path(),
                    e.getMessage());
        } catch (RuntimeException e) {
            // the state already moved: the run reports the submission as it is, and logs the class alone
            log.warn("Held submission {}: the audit record of the run could not be written: {}", held.path(),
                    e.getClass().getName());
        }
    }

    private String stateOf(String path) {
        return storedRecord(path).map(HeldRecord::state).orElse(null);
    }
}
