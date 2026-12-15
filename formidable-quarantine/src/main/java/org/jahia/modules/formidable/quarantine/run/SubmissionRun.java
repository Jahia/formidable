package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.chain.ChainCheck;
import org.jahia.modules.formidable.quarantine.chain.ChainDecision;
import org.jahia.modules.formidable.quarantine.chain.ChainReason;
import org.jahia.modules.formidable.quarantine.chain.CheckChain;
import org.jahia.modules.formidable.quarantine.chain.OutcomeKey;
import org.jahia.modules.formidable.quarantine.chain.RecordedOutcome;
import org.jahia.modules.formidable.quarantine.chain.Step;
import org.jahia.modules.formidable.quarantine.api.CheckSettings;
import org.jahia.modules.formidable.quarantine.api.Outcome;
import org.jahia.modules.formidable.quarantine.api.Qualifier;
import org.jahia.modules.formidable.quarantine.api.QuarantinedFile;
import org.jahia.modules.formidable.quarantine.api.Scope;
import org.jahia.modules.formidable.quarantine.api.Submitted;
import org.jahia.modules.formidable.quarantine.state.HeldEvent;
import org.jahia.modules.formidable.quarantine.state.HeldState;
import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.ItemRecord;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One pass of the run over one held submission: the chain decides, the run calls the checks of each step, records
 * each answer under the SHA-256 of intake of the file, and asks the chain again. A pass calls each check at most once
 * for each file: when a pass of steps brings no new {@code PASS} and no terminal decision, the submission waits for
 * the back-off, in state {@code checking}, until the attempts are exhausted. A terminal decision moves the state
 * through the state machine.
 */
final class SubmissionRun {

    private static final Logger log = LoggerFactory.getLogger(SubmissionRun.class);

    /** The reason of a failure when a check threw instead of answering. */
    static final String CHECK_ERROR = "check.error";

    /** The reason of a failure when a check did not answer within the time limit of the run. */
    static final String CHECK_TIMEOUT = "check.timeout";

    private final QuarantineStore store;
    private final CheckStore checkStore;
    private final CheckList checkList;
    private final Function<String, Qualifier> qualifiers;
    private final Transitions transitions;
    private final Release release;
    private final RunSettings settings;
    private final Clock clock;
    private final BooleanSupplier leaseKept;
    private final CheckCalls checkCalls;
    /** Whether the last {@link #run} wrote a new {@code PASS}: a run that failed counts its attempt from it. */
    private boolean wrotePass;

    /**
     * What one pass of the run applies to each of its submissions.
     *
     * @param settings  the settings of the run when the pass started
     * @param clock     the time of the pass
     * @param leaseKept asked before each call of a check and before the release: false stops the pass before the
     *                  call, with a {@link RunStoppedException}
     * @param calls     runs each call of a check within the time limit of the settings
     */
    record PassContext(RunSettings settings, Clock clock, BooleanSupplier leaseKept, CheckCalls calls) {
    }

    SubmissionRun(QuarantineStore store, CheckStore checkStore, CheckList checkList,
                  Function<String, Qualifier> qualifiers, Release release, PassContext context) {
        this.store = store;
        this.checkStore = checkStore;
        this.checkList = checkList;
        this.qualifiers = qualifiers;
        this.transitions = new Transitions(store);
        this.release = release;
        this.settings = context.settings();
        this.clock = context.clock();
        this.leaseKept = context.leaseKept();
        this.checkCalls = context.calls();
    }

    /** Stops the pass before an external call when its lease is lost. */
    private void keepLease(String path) throws RunStoppedException {
        if (!leaseKept.getAsBoolean()) {
            throw new RunStoppedException("the lock of the run is lost before a call for " + path);
        }
    }

    /** What one pass knows of the submission. */
    private static final class Pass {
        final HeldRecord held;
        final List<ItemFile> files = new ArrayList<>();
        final Set<OutcomeKey> called = new HashSet<>();
        final ItemAccess access = new ItemAccess();
        /** A call of this pass passed the time limit and may still run: the pass makes no other call. */
        boolean timedOut;
        Map<OutcomeKey, RecordedOutcome> recorded;
        List<ChainCheck> checks = List.of();
        HeldState state;

        Pass(HeldRecord held) {
            this.held = held;
        }

        String path() {
            return held.path();
        }
    }

    /**
     * @param held a held submission in state {@code held} or {@code checking}
     * @return the state after the pass
     */
    HeldState run(HeldRecord held) throws QuarantineStoreException, RepositoryException {
        wrotePass = false;
        Pass pass = new Pass(held);
        pass.state = HeldState.fromValue(held.state());
        if (pass.state == HeldState.HELD) {
            pass.state = transitions.move(pass.path(), pass.state, HeldEvent.START);
        }
        List<ChainCheck> checks;
        try {
            checks = checksOf(held.formId());
        } catch (ItemNotFoundException gone) {
            return formGone(pass);
        }
        for (ItemRecord item : held.items()) {
            if (item.binaryPresent()) {
                pass.files.add(new ItemFile(pass.path(), item, pass.access));
            }
        }
        pass.checks = checks;
        pass.recorded = OutcomeCodec.recorded(checkStore.outcomes(pass.path()), pass.files, checks);
        CheckChain chain = new CheckChain(settings.allowInProcessFirst(), settings.backoff().maxAttempts());
        ChainDecision decision = chain.decide(checks, pass.files, pass.recorded);
        boolean progressedOnce = false;
        while (decision instanceof ChainDecision.Proceed proceed) {
            boolean progressed = execute(pass, proceed.steps());
            progressedOnce |= progressed;
            decision = chain.decide(checks, pass.files, pass.recorded);
            if ((!progressed || pass.timedOut) && decision instanceof ChainDecision.Proceed waiting) {
                return waitForBackoff(pass, progressedOnce, waiting.steps().get(0));
            }
        }
        return conclude(pass, decision);
    }

    /**
     * The form was deleted since the intake: its checks cannot be read, and no run would ever read them. The submission
     * goes to review with its data, rather than being tried again at every run.
     */
    private HeldState formGone(Pass pass) throws QuarantineStoreException {
        String path = pass.path();
        String formId = pass.held.formId();
        log.info("Held submission {}: its form {} is gone, the checks stopped on {}", path, formId,
                DecisionRecord.FORM_GONE);
        checkStore.writeDecision(path, new DecisionRecord(DecisionRecord.FORM_GONE, null, null, null, null,
                clock.instant()));
        return transitions.move(path, pass.state, HeldEvent.REVIEW);
    }

    private List<ChainCheck> checksOf(String formId) throws RepositoryException {
        List<ChainCheck> checks = new ArrayList<>();
        for (CheckSettings check : checkList.of(formId)) {
            checks.add(new ChainCheck(check, qualifiers.apply(check.nodeType())));
        }
        return checks;
    }

    /**
     * Calls the steps. When a step hands a file to a check that reads bytes, the calls run inside one session of the
     * store, and the bytes of the files are open to the checks until the last call returns.
     *
     * @return true when a step brought a new {@code PASS}
     */
    private boolean execute(Pass pass, List<Step> steps) throws QuarantineStoreException {
        if (steps.stream().noneMatch(SubmissionRun::readsBytes)) {
            return callSteps(pass, steps);
        }
        return checkStore.withItems(pass.path(), items -> {
            pass.access.begin(items);
            try {
                return callSteps(pass, steps);
            } finally {
                pass.access.end();
            }
        });
    }

    /** A poll reads no byte, and neither does a metadata check. */
    static boolean readsBytes(Step step) {
        return step instanceof Step.Submit && step.check().qualifier().scope() != Scope.METADATA;
    }

    private boolean callSteps(Pass pass, List<Step> steps) throws QuarantineStoreException {
        boolean progressed = false;
        // after a time-out, the call left behind may still read the bytes: no other call or session shares them
        Iterator<Step> next = steps.iterator();
        while (next.hasNext() && !pass.timedOut) {
            Step step = next.next();
            OutcomeKey key = OutcomeKey.of(step.file(), step.check());
            if (pass.called.add(key)) {
                progressed |= callStep(pass, step, key);
            }
        }
        return progressed;
    }

    /** @return true when the call brought a new {@code PASS} */
    private boolean callStep(Pass pass, Step step, OutcomeKey key) throws QuarantineStoreException {
        keepLease(pass.path());
        RecordedOutcome outcome = call(pass.path(), step, pass.recorded.get(key));
        pass.recorded.put(key, outcome);
        write(pass, step.check(), key, outcome);
        pass.timedOut = timedOut(outcome);
        return passed(outcome);
    }

    /** Whether the last {@link #run}, one that failed included, wrote a new {@code PASS}. */
    boolean wrotePass() {
        return wrotePass;
    }

    /** The attempts after a pass with no verdict: one more, or the first one when the pass wrote a new {@code PASS}. */
    static int attemptsAfter(HeldRecord held, boolean progressed) {
        return (progressed ? 0 : held.attempts()) + 1;
    }

    private static boolean timedOut(RecordedOutcome outcome) {
        return outcome.outcome() instanceof Outcome.Failed failed && CHECK_TIMEOUT.equals(failed.reason());
    }

    private RecordedOutcome call(String path, Step step, RecordedOutcome previous) throws RunStoppedException {
        int attempts = previous == null ? 0 : previous.attempts();
        String ticket = previous == null ? null : previous.ticket();
        Qualifier qualifier = step.check().qualifier();
        try {
            if (step instanceof Step.Poll poll) {
                return recordOf(timed(() -> qualifier.poll(poll.ticket())), poll.ticket(), attempts);
            }
            QuarantinedFile file = fileFor(qualifier, step.file());
            Submitted submitted = timed(() -> qualifier.submit(file, step.check().settings()));
            if (submitted instanceof Submitted.Ticket answeredLater) {
                return new RecordedOutcome(Outcome.PENDING, answeredLater.id(), attempts);
            }
            return recordOf(((Submitted.Answered) submitted).outcome(), ticket, attempts);
        } catch (TimeoutException e) {
            if (log.isWarnEnabled()) {
                log.warn("Held submission {}: check {} did not answer within {}, a retryable failure", path,
                        step.check().name(), settings.checkTimeout());
            }
            return recordOf(new Outcome.Failed(true, CHECK_TIMEOUT), ticket, attempts);
        } catch (RuntimeException e) {
            log.warn("Held submission {}: check {} threw {} instead of answering", path, step.check().name(),
                    e.getClass().getName());
            return recordOf(new Outcome.Failed(true, CHECK_ERROR), ticket, attempts);
        }
    }

    /** Makes one call of a check, and gives up on it after the time limit of the settings. */
    private <T> T timed(Supplier<T> work) throws TimeoutException, RunStoppedException {
        return checkCalls.call(work, settings.checkTimeout());
    }

    /** A metadata check gets the metadata of the file, and no way to read its bytes. */
    static QuarantinedFile fileFor(Qualifier qualifier, QuarantinedFile file) {
        return qualifier.scope() == Scope.METADATA ? new MetadataOnlyFile(file) : file;
    }

    /** A result starts the failures over; a failure counts one more; a pending answer keeps its ticket. */
    static RecordedOutcome recordOf(Outcome outcome, String ticket, int attempts) {
        if (outcome instanceof Outcome.Result) {
            return new RecordedOutcome(outcome, null, 0);
        }
        if (outcome instanceof Outcome.Failed) {
            return new RecordedOutcome(outcome, ticket, attempts + 1);
        }
        if (ticket == null) {
            // a poll always carries a ticket; a pending answer with none could never be polled
            return new RecordedOutcome(new Outcome.Failed(false, CHECK_ERROR), null, attempts + 1);
        }
        return new RecordedOutcome(outcome, ticket, attempts);
    }

    /**
     * Writes the outcome under every item of the same key: every item whose bytes have the SHA-256 of the key, and for a
     * metadata check, the same name and type too.
     */
    private void write(Pass pass, ChainCheck check, OutcomeKey key, RecordedOutcome outcome)
            throws QuarantineStoreException {
        Instant at = clock.instant();
        for (ItemFile file : pass.files) {
            if (OutcomeKey.of(file, check).equals(key)) {
                checkStore.writeOutcome(pass.path(),
                        OutcomeCodec.encode(file.itemName(), key.checkName(), key.sha256(), outcome, at));
                // each save is its own write: a later one that fails leaves this PASS stored
                wrotePass |= passed(outcome);
            }
        }
    }

    /**
     * Counts one more pass with no new {@code PASS}, from 0 when this pass brought one. Once the count reaches the
     * attempts of the back-off, the run gives up on the check it waits for, as it does on failures: a check that stays
     * pending never keeps the values for ever.
     */
    private HeldState waitForBackoff(Pass pass, boolean progressed, Step waiting) throws QuarantineStoreException {
        int attempts = attemptsAfter(pass.held, progressed);
        if (settings.backoff().exhausted(attempts)) {
            store.setAttempts(pass.path(), attempts, null);
            writeDecision(pass, ChainReason.ATTEMPTS_EXHAUSTED.name(), waiting.file().sha256(),
                    waiting.check().name());
            return transitions.move(pass.path(), pass.state, HeldEvent.REVIEW);
        }
        store.setAttempts(pass.path(), attempts, settings.backoff().nextAttempt(attempts, clock.instant()));
        return transitions.move(pass.path(), pass.state, HeldEvent.CONTINUE);
    }

    private HeldState conclude(Pass pass, ChainDecision decision) throws QuarantineStoreException {
        store.setAttempts(pass.path(), pass.held.attempts(), null);
        if (decision instanceof ChainDecision.Reject reject) {
            writeDecision(pass, reject.reason().name(), reject.sha256(), reject.checkName());
            if (reject.reason() == ChainReason.CHECK_FAILED) {
                FormPolicy policy = release.policy(pass.held.formId());
                if (releasesValues(pass, policy)) {
                    // the decision stays CHECK_FAILED: with the state completed, it records a release with no file
                    return release.releaseValues(pass.path(), pass.state, policy, leaseKept);
                }
            }
            return transitions.finish(pass.path(), pass.state, HeldEvent.CHECK_FAILED);
        }
        if (decision instanceof ChainDecision.Review review) {
            writeDecision(pass, review.reason().name(), review.sha256(), review.checkName());
            return transitions.move(pass.path(), pass.state, HeldEvent.REVIEW);
        }
        return release.release(pass.path(), pass.state, release.policy(pass.held.formId()), leaseKept);
    }

    /**
     * @return true when the policy of the form releases the values on a fail. The run rejects instead, the default,
     *         when an action after release already ran (some action received the files), and, with an error, when a
     *         field of the form has the name of the scan status: a failed file never waits for a manager who could
     *         release it.
     */
    private boolean releasesValues(Pass pass, FormPolicy policy) {
        if (!policy.releasesValues() || Release.mayReleaseValues(pass.held, policy)) {
            return policy.releasesValues();
        }
        if (policy.scanStatusTaken()) {
            if (log.isErrorEnabled()) {
                log.error("Held submission {}: a field of form {} has the name of the scan status {}, the submission "
                        + "is rejected instead of releasing its values", pass.path(), pass.held.formId(),
                        policy.scanStatusName());
            }
        } else if (log.isInfoEnabled()) {
            log.info("Held submission {}: an action after release already ran, the submission is rejected instead "
                    + "of releasing its values", pass.path());
        }
        return false;
    }

    /**
     * The item a decision is about: among the items of those bytes, the first whose outcome of the check is not a
     * {@code PASS}, since a metadata check judges each item apart; else the first item of those bytes.
     */
    private static String itemNameOf(Pass pass, String sha256, String checkName) {
        ChainCheck check = pass.checks.stream().filter(c -> c.name().equals(checkName)).findFirst().orElse(null);
        String first = null;
        for (ItemFile file : pass.files) {
            if (!file.sha256().equals(sha256)) {
                continue;
            }
            first = first == null ? file.itemName() : first;
            if (check != null && !passed(pass.recorded.get(OutcomeKey.of(file, check)))) {
                return file.itemName();
            }
        }
        return first;
    }

    private static boolean passed(RecordedOutcome outcome) {
        return outcome != null && outcome.outcome() instanceof Outcome.Result result
                && result.verdict() == Outcome.Verdict.PASS;
    }

    private void writeDecision(Pass pass, String reason, String sha256, String checkName)
            throws QuarantineStoreException {
        String itemName = itemNameOf(pass, sha256, checkName);
        String path = pass.path();
        log.info("Held submission {}: the checks stopped on {} (item {}, check {})", path, reason, itemName,
                checkName);
        checkStore.writeDecision(path, new DecisionRecord(reason, itemName, checkName, sha256, null,
                clock.instant()));
    }
}
