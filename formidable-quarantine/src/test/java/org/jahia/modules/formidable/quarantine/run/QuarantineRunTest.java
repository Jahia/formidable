package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.engine.api.DeferredActionException;
import org.jahia.modules.formidable.engine.api.DeferredActions;
import org.jahia.modules.formidable.engine.api.HeldSubmission;
import org.jahia.modules.formidable.engine.api.SubmissionOrigin;
import org.jahia.modules.formidable.engine.api.SubmittedFile;
import org.jahia.modules.formidable.quarantine.check.AllowListQualifier;
import org.jahia.modules.formidable.quarantine.chain.ChainCheck;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace;
import org.jahia.modules.formidable.quarantine.chain.OutcomeKey;
import org.jahia.modules.formidable.quarantine.chain.RecordedOutcome;
import org.jahia.modules.formidable.quarantine.api.CheckSettings;
import org.jahia.modules.formidable.quarantine.api.OnInconclusive;
import org.jahia.modules.formidable.quarantine.api.OnUnavailable;
import org.jahia.modules.formidable.quarantine.api.Outcome;
import org.jahia.modules.formidable.quarantine.api.Qualifier;
import org.jahia.modules.formidable.quarantine.api.RunReport;
import org.jahia.modules.formidable.quarantine.api.QuarantinedFile;
import org.jahia.modules.formidable.quarantine.api.Scope;
import org.jahia.modules.formidable.quarantine.api.Submitted;
import org.jahia.modules.formidable.quarantine.run.InMemoryQuarantine.Held;
import org.jahia.modules.formidable.quarantine.state.Backoff;
import org.jahia.modules.formidable.quarantine.state.HeldState;
import org.jahia.modules.formidable.quarantine.state.IllegalTransitionException;
import org.jahia.modules.formidable.quarantine.store.AuditRecord;
import org.jahia.modules.formidable.quarantine.store.DecisionRecord;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.ItemRecord;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.jahia.modules.formidable.quarantine.store.Sha256;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.jcr.ItemNotFoundException;
import javax.jcr.RepositoryException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The run of the checks over held submissions, with the two stores in memory, the marker checks of
 * {@link MarkerQualifier}, and a recording double of the engine's {@link DeferredActions}: each decision of the
 * chain leads to its state, the release re-hashes the bytes, checkpoints each action, keeps the index of a failure,
 * and leaves no value and no byte behind.
 */
class QuarantineRunTest {

    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final String OTHER_FORM = "6a1f0c3e-0000-4000-8000-000000000002";
    private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");

    private InMemoryQuarantine stores;
    private MarkerQualifier.Calls calls;
    private MarkerQualifier.Outage outage;
    private final Map<String, List<CheckSettings>> lists = new HashMap<>();
    private final List<String> broken = new ArrayList<>();
    /** The forms deleted since their submissions were held. */
    private final List<String> gone = new ArrayList<>();
    /** What the double of the engine received: the files of each run, and the index each run started from. */
    private final List<HeldSubmission> released = new ArrayList<>();
    private final List<Integer> releasedFrom = new ArrayList<>();
    private DeferredActions actions;
    private final FakeRunLock runLock = new FakeRunLock();
    private QuarantineRun run;
    /** The cap of a pass that the next {@link #newRun} configures. */
    private int maxPerPass = QuarantineRun.DEFAULT_MAX_PER_PASS;
    /** The policy of every form, as the run reads it when it concludes. */
    private FormPolicy policy = FormPolicy.DEFAULT;

    @BeforeEach
    void setUp() {
        stores = new InMemoryQuarantine();
        calls = new MarkerQualifier.Calls();
        outage = new MarkerQualifier.Outage();
        actions = twoActions();
        lists.put(FORM, List.of(remote("remoteCheck")));
        run = newRun(RunSettings.DEFAULT);
    }

    private QuarantineRun newRun(RunSettings settings) {
        QuarantineRun created = new QuarantineRun(formId -> {
            if (broken.contains(formId)) {
                throw new RepositoryException("The list of form " + formId + " cannot be read");
            }
            if (gone.contains(formId)) {
                throw new ItemNotFoundException(formId);
            }
            return lists.getOrDefault(formId, List.of());
        }, formId -> policy, Clock.fixed(NOW, ZoneOffset.UTC));
        created.setStore(stores);
        created.setCheckStore(stores);
        created.setQueries(stores);
        created.setActions((submission, from, completed) -> actions.run(submission, from, completed));
        created.addQualifier(MarkerQualifier.remote(calls, outage));
        created.addQualifier(MarkerQualifier.inProcess(calls, outage));
        created.setRunLock(runLock);
        created.configure(config(settings, maxPerPass));
        return created;
    }

    private static RunConfig config(RunSettings settings, int maxPerPass) {
        return new RunConfig() {
            @Override
            public Class<? extends Annotation> annotationType() {
                return RunConfig.class;
            }

            @Override
            public boolean allowInProcessFirst() {
                return settings.allowInProcessFirst();
            }

            @Override
            public long backoffInitialSeconds() {
                return settings.backoff().delay(1).toSeconds();
            }

            @Override
            public double backoffFactor() {
                return settings.backoff().factor();
            }

            @Override
            public long backoffCapSeconds() {
                return settings.backoff().delay(Integer.MAX_VALUE).toSeconds();
            }

            @Override
            public int maxAttempts() {
                return settings.backoff().maxAttempts();
            }

            @Override
            public long periodSeconds() {
                return 0;
            }

            @Override
            public long lockLeaseSeconds() {
                return QuarantineRun.DEFAULT_LEASE.toSeconds();
            }

            @Override
            public long checkTimeoutSeconds() {
                return settings.checkTimeout().toSeconds();
            }

            @Override
            public int maxSubmissionsPerPass() {
                return maxPerPass;
            }
        };
    }

    /** Two actions after release, each checkpointed. */
    private DeferredActions twoActions() {
        return (submission, from, completed) -> {
            released.add(submission);
            releasedFrom.add(from);
            for (int index = from; index < 2; index++) {
                completed.accept(index);
            }
        };
    }

    private static CheckSettings remote(String name) {
        return CheckSettings.withDefaults(MarkerQualifier.REMOTE_TYPE, name);
    }

    private static CheckSettings inProcess(String name) {
        return CheckSettings.withDefaults(MarkerQualifier.IN_PROCESS_TYPE, name);
    }

    private RunReport runNow() throws Exception {
        return run.run(InMemoryQuarantine.SITE, null, false);
    }

    private RunReport runIgnoringSchedule() throws Exception {
        return run.run(InMemoryQuarantine.SITE, null, true);
    }

    @Test
    void everyCheckPassesAndTheSubmissionIsReleasedThenCompleted() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS\nA note");

        RunReport report = runNow();

        assertEquals(HeldStates.COMPLETED, held.state);
        assertEquals(List.of(HeldStates.CHECKING, HeldStates.RELEASING, HeldStates.COMPLETED), held.states);
        assertEquals(1, released.size());
        assertEquals("VERDICT:PASS\nA note",
                new String(released.get(0).files().get(0).data(), StandardCharsets.UTF_8));
        assertEquals(OutcomeRecord.PASS, held.outcomes.get("item0/remoteCheck").outcome());
        assertEquals(held.sha256s.get(0), held.outcomes.get("item0/remoteCheck").sha256());
        assertEquals(List.of(new RunReport.Processed(held.path, FORM, HeldStates.HELD, HeldStates.COMPLETED, null)),
                report.processed());
    }

    @Test
    void aCompletedSubmissionKeepsNoValueAndNoByteButKeepsItsOutcomes() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertFalse(held.valuesPresent);
        assertFalse(held.anyBytes());
        assertEquals(1, held.outcomes.size());
        assertEquals(64, held.sha256s.get(0).length());
    }

    @Test
    void aFailRejectsTheSubmissionRunsNoActionAndDeletesTheValues() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:FAIL");

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        assertTrue(released.isEmpty());
        assertEquals("CHECK_FAILED", held.decision.reason());
        assertEquals("item0", held.decision.itemName());
        assertEquals("remoteCheck", held.decision.checkName());
        assertEquals(OutcomeRecord.FAIL, held.outcomes.get("item0/remoteCheck").outcome());
        assertEquals("stub.marker", held.outcomes.get("item0/remoteCheck").reason());
        assertFalse(held.valuesPresent);
        assertFalse(held.anyBytes());
    }

    @Test
    void aReleaseWhoseDeletionFailsStaysReleasingWithItsData() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        stores.failingDeletion.add(held.path);

        runNow();

        // never completed with its data: a manager resumes or rejects a release that stopped in releasing
        assertEquals(HeldStates.RELEASING, held.state);
        assertFalse(held.states.contains(HeldStates.COMPLETED), held.states.toString());
        assertTrue(held.valuesPresent);
        assertTrue(held.anyBytes());
    }

    @Test
    void aRejectWhoseDeletionFailsStaysCheckingWithItsData() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:FAIL");
        stores.failingDeletion.add(held.path);

        runNow();

        // never rejected with its data: the next pass of the run decides again
        assertEquals(HeldStates.CHECKING, held.state);
        assertFalse(held.states.contains(HeldStates.REJECTED), held.states.toString());
        assertTrue(held.valuesPresent);
        assertTrue(held.anyBytes());
    }

    @Test
    void anInconclusiveAnswerGoesToReviewByDefaultAndKeepsTheValues() throws Exception {
        Held held = stores.hold(FORM, "INCONCLUSIVE");

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals("INCONCLUSIVE", held.decision.reason());
        assertTrue(held.valuesPresent);
        assertTrue(released.isEmpty());
    }

    @Test
    void anInconclusiveAnswerRejectsWhenTheCheckSaysSo() throws Exception {
        lists.put(FORM, List.of(new CheckSettings(MarkerQualifier.REMOTE_TYPE, "remoteCheck",
                OnInconclusive.REJECT, OnUnavailable.RETRY)));
        Held held = stores.hold(FORM, "INCONCLUSIVE");

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
    }

    @Test
    void anOutageKeepsTheSubmissionCheckingAndSchedulesTheNextAttempt() throws Exception {
        Held held = stores.hold(FORM, "DOWN");

        runNow();

        assertEquals(HeldStates.CHECKING, held.state);
        assertEquals(1, held.attempts);
        assertEquals(NOW.plus(Duration.ofMinutes(1)), held.nextAttempt);
        OutcomeRecord outcome = held.outcomes.get("item0/remoteCheck");
        assertEquals(OutcomeRecord.FAILED, outcome.outcome());
        assertTrue(outcome.retryable());
        assertEquals(1, outcome.attempts());
        assertTrue(released.isEmpty());
    }

    @Test
    void aSubmissionWhoseNextAttemptIsAheadIsNotDueUnlessTheScheduleIsIgnored() throws Exception {
        Held held = stores.hold(FORM, "DOWN");
        runNow();

        assertTrue(runNow().processed().isEmpty());
        assertEquals(1, held.outcomes.get("item0/remoteCheck").attempts());

        runIgnoringSchedule();
        assertEquals(2, held.outcomes.get("item0/remoteCheck").attempts());
        assertEquals(2, held.attempts);
        assertEquals(HeldStates.CHECKING, held.state);
    }

    @Test
    void theAttemptsExhaustedSendTheSubmissionToReview() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 2)));
        Held held = stores.hold(FORM, "DOWN");

        runIgnoringSchedule();
        assertEquals(HeldStates.CHECKING, held.state);
        runIgnoringSchedule();

        // the second retryable failure since the last result reaches maxAttempts
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals("ATTEMPTS_EXHAUSTED", held.decision.reason());
        assertNull(held.nextAttempt);
    }

    /** The run with a time limit of one second on each call of a check, and a check whose service hangs. */
    private HangingQualifier hangingCheck(boolean hangOnPoll) {
        run = newRun(new RunSettings(false, Backoff.DEFAULT, Duration.ofSeconds(1)));
        HangingQualifier hanging = new HangingQualifier(hangOnPoll);
        run.addQualifier(hanging);
        lists.put(FORM, List.of(CheckSettings.withDefaults(HangingQualifier.TYPE, "hangingCheck")));
        return hanging;
    }

    @Test
    void aCheckThatNeverAnswersNoLongerHoldsTheRunOfTheSite() throws InterruptedException {
        // before the time limit, the pass waited for the call, and held the lock of the site, for as long as it lasted
        HangingQualifier hanging = hangingCheck(false);
        Held held = stores.hold(FORM, "VERDICT:PASS");
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(10), this::runIgnoringSchedule);

            // the check went on waiting through the interrupt: its call is left behind, and the pass did not wait
            assertTrue(hanging.leftBehind(Duration.ofSeconds(5)));
            assertEquals(HeldStates.CHECKING, held.state);
            assertEquals(1, held.attempts);
            OutcomeRecord outcome = held.outcomes.get("item0/hangingCheck");
            assertEquals(OutcomeRecord.FAILED, outcome.outcome());
            assertTrue(outcome.retryable());
            assertEquals(SubmissionRun.CHECK_TIMEOUT, outcome.reason());

            // the lock of the site is free: the next pass takes it and submits the file again
            assertTimeoutPreemptively(Duration.ofSeconds(10), this::runIgnoringSchedule);
            assertEquals(2, hanging.submits());
            assertEquals(2, held.outcomes.get("item0/hangingCheck").attempts());
        } finally {
            hanging.open();
            run.deactivate();
        }
    }

    @Test
    void aCallLeftBehindEndsThePassOfItsSubmissionAndFindsTheBytesClosed() throws InterruptedException {
        HangingQualifier hanging = hangingCheck(false).answersAtOnce("FAST");
        lists.put(FORM, List.of(CheckSettings.withDefaults(HangingQualifier.TYPE, "hangingCheck"),
                remote("remoteCheck")));
        Held held = stores.hold(FORM, "FAST", "VERDICT:PASS");
        try {
            // the check passes item0 and hangs on item1; before, the pass went on with remoteCheck on item0 in a new
            // session of the bytes, which the call left behind could open too
            assertTimeoutPreemptively(Duration.ofSeconds(10), this::runIgnoringSchedule);

            assertEquals(1, stores.itemSessions, "the pass opens no other session after the time-out");
            assertNull(held.outcomes.get("item0/remoteCheck"));
            assertEquals(SubmissionRun.CHECK_TIMEOUT, held.outcomes.get("item1/hangingCheck").reason());
            assertEquals(HeldStates.CHECKING, held.state);

            hanging.open();
            assertTrue(hanging.lateOpenRefused(Duration.ofSeconds(5)), "the late call opens no byte");
        } finally {
            hanging.open();
            run.deactivate();
        }
    }

    @Test
    void aTimeOutSkipsTheLaterStepsOfItsBatch() {
        HangingQualifier hanging = hangingCheck(false).answersAtOnce("FAST");
        Held held = stores.hold(FORM, "VERDICT:PASS", "FAST");
        try {
            // one batch holds the check on item0, which hangs, then on item1, which would pass at once
            assertTimeoutPreemptively(Duration.ofSeconds(10), this::runIgnoringSchedule);

            assertEquals(1, hanging.submits(), "the call left behind shares the bytes with no later step");
            assertEquals(SubmissionRun.CHECK_TIMEOUT, held.outcomes.get("item0/hangingCheck").reason());
            assertNull(held.outcomes.get("item1/hangingCheck"));
        } finally {
            hanging.open();
            run.deactivate();
        }
    }

    @Test
    void aCallThatCannotBeMadeStopsThePassWithNoAttempt() {
        // the threads of the checks are closed, as when the module stops, or busy with calls left behind
        run.deactivate();
        Held held = stores.hold(FORM, "VERDICT:PASS");

        PassStoppedException stopped = assertThrows(PassStoppedException.class, this::runIgnoringSchedule);

        assertTrue(stopped.getMessage().contains("stopped with the module"), stopped.getMessage());
        assertTrue(held.outcomes.isEmpty(), "no outcome, so no attempt, is recorded");
        assertTrue(released.isEmpty());
    }

    @Test
    void aPollPastTheTimeLimitKeepsItsTicket() {
        HangingQualifier hanging = hangingCheck(true);
        Held held = stores.hold(FORM, "VERDICT:PASS");
        try {
            // the first pass submits and gets the ticket; the next two poll it, and each poll passes the limit
            for (int pass = 0; pass < 3; pass++) {
                assertTimeoutPreemptively(Duration.ofSeconds(10), this::runIgnoringSchedule);
            }

            assertEquals(1, hanging.submits(), "the ticket is polled again, the file is not submitted again");
            assertEquals(2, hanging.polls());
            assertEquals(SubmissionRun.CHECK_TIMEOUT, held.outcomes.get("item0/hangingCheck").reason());
            assertEquals(HeldStates.CHECKING, held.state);
        } finally {
            hanging.open();
            run.deactivate();
        }
    }

    @Test
    void anOutageLiftedReleasesTheSubmission() throws Exception {
        Held held = stores.hold(FORM, "DOWN");
        runNow();

        outage.lift();
        runIgnoringSchedule();

        assertEquals(HeldStates.COMPLETED, held.state);
    }

    @Test
    void aPendingAnswerIsPolledAtTheNextRun() throws Exception {
        Held held = stores.hold(FORM, "PENDING:1");

        runNow();
        assertEquals(HeldStates.CHECKING, held.state);
        assertNotNull(held.outcomes.get("item0/remoteCheck").ticket());

        runIgnoringSchedule();
        assertEquals(HeldStates.CHECKING, held.state);
        runIgnoringSchedule();
        assertEquals(HeldStates.COMPLETED, held.state);
        assertEquals(List.of(MarkerQualifier.Kind.SUBMIT, MarkerQualifier.Kind.POLL, MarkerQualifier.Kind.POLL),
                calls.calls().stream().map(MarkerQualifier.Call::kind).toList());
    }

    @Test
    void aCheckThatStaysPendingSendsTheSubmissionToReviewOnceTheAttemptsAreExhausted() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 2)));
        Held held = stores.hold(FORM, "PENDING:1000");

        runIgnoringSchedule();
        assertEquals(HeldStates.CHECKING, held.state);
        runIgnoringSchedule();

        // two runs in a row brought no new answer: the run gives up, as it does on failures
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals("ATTEMPTS_EXHAUSTED", held.decision.reason());
        assertEquals("item0", held.decision.itemName());
        assertEquals("remoteCheck", held.decision.checkName());
        assertNull(held.nextAttempt);
        assertTrue(held.valuesPresent);
    }

    @Test
    void aRunThatBringsANewPassStartsTheAttemptsOver() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 3)));
        lists.put(FORM, List.of(remote("firstCheck"), remote("secondCheck")));
        // each check answers with a ticket, pending at its first poll, and passes at its second poll
        Held held = stores.hold(FORM, "PENDING:1");

        runIgnoringSchedule();
        runIgnoringSchedule();
        assertEquals(2, held.attempts);
        // the first check passes, then the second answers with a ticket: a new PASS, so the count starts over
        runIgnoringSchedule();
        assertEquals(1, held.attempts);
        assertEquals(HeldStates.CHECKING, held.state);
        runIgnoringSchedule();
        runIgnoringSchedule();

        assertEquals(HeldStates.COMPLETED, held.state);
    }

    @Test
    void aCheckThatThrowsCountsAsARetryableFailure() throws Exception {
        ScriptedQualifier scripted = new ScriptedQualifier();
        scripted.answers.add(new IllegalStateException("the engine of the check broke"));
        run.addQualifier(scripted);
        lists.put(FORM, List.of(CheckSettings.withDefaults(ScriptedQualifier.NODE_TYPE, "scriptedCheck")));
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.CHECKING, held.state);
        OutcomeRecord outcome = held.outcomes.get("item0/scriptedCheck");
        assertEquals(OutcomeRecord.FAILED, outcome.outcome());
        assertEquals(SubmissionRun.CHECK_ERROR, outcome.reason());
        assertTrue(outcome.retryable());
        assertEquals(1, outcome.attempts());
        assertTrue(released.isEmpty());
    }

    @Test
    void aMetadataCheckReadsTheMetadataAndNoByte() throws Exception {
        MetadataProbe probe = new MetadataProbe();
        run.addQualifier(probe);
        // the remote check applies to the text file alone: its submit of the text shares a batch, and so the open
        // session of the bytes, with the submit of the metadata check for the image
        lists.put(FORM, List.of(remote("remoteCheck"),
                CheckSettings.withDefaults(MetadataProbe.NODE_TYPE, "metadataCheck")));
        Held held = stores.hold(FORM, "VERDICT:PASS");
        stores.addItem(held, "scan.png", "image/png", new byte[]{(byte) 0x89, 'P', 'N', 'G'});

        runNow();

        assertEquals(HeldStates.COMPLETED, held.state);
        assertEquals(List.of("scan.png image/png 10", "item0.txt text/plain 10"), probe.seen);
        assertEquals(2, probe.refusedOpens, "a metadata check read a byte while the session of the batch was open");
        assertEquals(OutcomeRecord.PASS, held.outcomes.get("item0/metadataCheck").outcome());
        assertEquals(OutcomeRecord.PASS, held.outcomes.get("item1/metadataCheck").outcome());
    }

    @Test
    void aListOfMetadataChecksOpensNoSessionOfTheBytes() throws Exception {
        MetadataProbe probe = new MetadataProbe();
        run.addQualifier(probe);
        lists.put(FORM, List.of(CheckSettings.withDefaults(MetadataProbe.NODE_TYPE, "metadataCheck")));
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.COMPLETED, held.state);
        assertEquals(0, stores.itemSessions, "a session opened for a metadata check");
    }

    @Test
    void aLargeFileStreamsToTheCheck() throws Exception {
        StreamingQualifier streaming = new StreamingQualifier();
        run.addQualifier(streaming);
        lists.put(FORM, List.of(CheckSettings.withDefaults(StreamingQualifier.NODE_TYPE, "streamingCheck")));
        // its stream refuses readAllBytes, through the scope of the store too: a check or a store that reads the
        // stream whole fails the test. The release reads the item into memory for the engine, which this does not
        // cover: the hash of the release is computed over the bytes it releases.
        Held held = stores.holdLarge(FORM, new InMemoryQuarantine.LargeBytes(8L * 1024 * 1024, (byte) 'x'));

        runNow();

        assertEquals(HeldStates.COMPLETED, held.state);
        assertEquals(List.of(held.sha256s.get(0)), streaming.hashes);
        assertEquals(1, stores.itemSessions, "one session for the check, none for the release");
    }

    @Test
    void aStreamOrAFileKeptByACheckCannotBeReadOnceTheBatchOfCallsEnded() throws Exception {
        StreamingQualifier streaming = new StreamingQualifier();
        streaming.keepStream = true;
        run.addQualifier(streaming);
        lists.put(FORM, List.of(CheckSettings.withDefaults(StreamingQualifier.NODE_TYPE, "streamingCheck")));
        stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertFalse(stores.itemSessionOpen);
        InputStream kept = streaming.kept;
        assertNotNull(kept);
        assertThrows(IOException.class, kept::read);
        QuarantinedFile file = streaming.file;
        assertThrows(IOException.class, file::open);
    }

    @Test
    void aMetadataCheckIsHandedNoStreamEvenWhileTheBytesAreOpen() throws Exception {
        ItemAccess access = new ItemAccess();
        access.begin(itemName -> new ByteArrayInputStream("VERDICT:PASS".getBytes(StandardCharsets.UTF_8)));
        ItemFile file = new ItemFile("/sites/site/held-0",
                new ItemRecord("item0", "document", "item0.txt", "text/plain", 12, "aaa", true), access);

        try (InputStream in = SubmissionRun.fileFor(MarkerQualifier.remote(calls, outage), file).open()) {
            assertEquals('V', in.read());
        }
        QuarantinedFile metadataOnly = SubmissionRun.fileFor(new MetadataProbe(), file);
        assertEquals("item0.txt", metadataOnly.fileName());
        assertThrows(IOException.class, metadataOnly::open);
    }

    @Test
    void anAllowListJudgesEachFileOfTheSameBytesByItsOwnNameAndType() throws Exception {
        run.addQualifier(new AllowListQualifier());
        Map<String, List<String>> allowed = Map.of("extensions", List.of("pdf"), "mimeTypes", List.of("application/pdf"));
        lists.put(FORM, List.of(new CheckSettings(AllowListQualifier.NODE_TYPE, "allowList", OnInconclusive.REVIEW,
                OnUnavailable.RETRY, allowed)));
        Held held = stores.hold(FORM);
        byte[] same = "%PDF-1.7 the same bytes".getBytes(StandardCharsets.UTF_8);
        stores.addItem(held, "doc.pdf", "application/pdf", same);
        stores.addItem(held, "doc.exe", "application/x-msdownload", same);

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        assertEquals("CHECK_FAILED", held.decision.reason());
        assertEquals("item1", held.decision.itemName());
        assertEquals(OutcomeRecord.PASS, held.outcomes.get("item0/allowList").outcome());
        assertEquals(OutcomeRecord.FAIL, held.outcomes.get("item1/allowList").outcome());
        assertTrue(released.isEmpty());
    }

    @Test
    void aStoredMetadataVerdictCountsOnlyForTheItemItWasRecordedUnder() throws Exception {
        Held held = stores.hold(FORM);
        byte[] same = "the same bytes".getBytes(StandardCharsets.UTF_8);
        stores.addItem(held, "doc.pdf", "application/pdf", same);
        stores.addItem(held, "doc.exe", "application/x-msdownload", same);
        ItemAccess access = new ItemAccess();
        List<ItemFile> files = new ArrayList<>();
        for (ItemRecord item : stores.heldRecord(held.path).orElseThrow().items()) {
            files.add(new ItemFile(held.path, item, access));
        }
        ChainCheck allowList = new ChainCheck(CheckSettings.withDefaults(AllowListQualifier.NODE_TYPE, "allowList"),
                new AllowListQualifier());
        ChainCheck scan = new ChainCheck(remote("remoteCheck"), MarkerQualifier.remote(calls, outage));
        String sha256 = held.sha256s.get(0);
        List<OutcomeRecord> stored = List.of(
                new OutcomeRecord("item0", "allowList", sha256, OutcomeRecord.PASS, "allowList.allowed", false, null, 0,
                        NOW),
                new OutcomeRecord("item0", "remoteCheck", sha256, OutcomeRecord.PASS, "stub.marker", false, null, 0,
                        NOW));

        Map<OutcomeKey, RecordedOutcome> recorded = OutcomeCodec.recorded(stored, files, List.of(allowList, scan));

        assertNotNull(recorded.get(OutcomeKey.of(files.get(0), allowList)));
        assertNull(recorded.get(OutcomeKey.of(files.get(1), allowList)), "doc.exe took the verdict of doc.pdf");
        assertNotNull(recorded.get(OutcomeKey.of(files.get(1), scan)), "the same bytes share a verdict on the bytes");
    }

    @Test
    void anAllowListWithNoListSendsTheSubmissionToReviewAndKeepsItsData() throws Exception {
        run.addQualifier(new AllowListQualifier());
        lists.put(FORM, List.of(CheckSettings.withDefaults(AllowListQualifier.NODE_TYPE, "allowList")));
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals("UNAVAILABLE", held.decision.reason());
        assertEquals("allowList", held.decision.checkName());
        assertTrue(held.valuesPresent);
        assertTrue(held.anyBytes());
        assertTrue(released.isEmpty());
    }

    @Test
    void aFileThatTheReadOfTheReleaseMissesRefusesTheRelease() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS", "VERDICT:PASS\nA second file");
        // the record still says the bytes are there, and the read for the engine finds no binary
        stores.lostOnRead.add(held.path + "/item1");

        runNow();

        assertTrue(released.isEmpty(), "the actions after release ran without the second file");
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(DecisionRecord.INTEGRITY_FAILED, held.decision.reason());
        assertEquals(Release.ITEM_COUNT, held.decision.itemName());
        assertTrue(held.valuesPresent);
    }

    @Test
    void theReleaseComparesTheCountAndTheHashOfTheBytesItReleases() {
        byte[] bytes = "VERDICT:PASS".getBytes(StandardCharsets.UTF_8);
        ItemRecord item = new ItemRecord("item0", "document", "a.txt", "text/plain", bytes.length,
                Sha256.hex(bytes), true);
        HeldRecord held = new HeldRecord("/p", FORM, InMemoryQuarantine.SITE, HeldStates.CHECKING, NOW, 0, null, 0,
                List.of(), List.of(), true, List.of(item), NOW);

        assertNull(Release.firstChanged(held, submissionOf(new SubmittedFile("document", "a.txt", "text/plain",
                bytes))));
        assertEquals(Release.ITEM_COUNT, Release.firstChanged(held, submissionOf()).name());
        assertEquals("item0", Release.firstChanged(held, submissionOf(new SubmittedFile("document", "a.txt",
                "text/plain", "VERDICT:PASS but changed".getBytes(StandardCharsets.UTF_8)))).name());
    }

    private static HeldSubmission submissionOf(SubmittedFile... files) {
        return new HeldSubmission(FORM, InMemoryQuarantine.SITE, Locale.ENGLISH, Map.of(), Map.of(), List.of(files),
                new SubmissionOrigin(null, null, null));
    }

    @Test
    void aPendingAnswerWithNoTicketIsAFailureThatNoRetryCanMend() {
        RecordedOutcome recorded = SubmissionRun.recordOf(Outcome.PENDING, null, 3);

        assertEquals(new Outcome.Failed(false, SubmissionRun.CHECK_ERROR), recorded.outcome());
        assertNull(recorded.ticket());
        assertEquals(4, recorded.attempts());
    }

    @Test
    void anItemWhoseBytesAreGoneRefusesTheRelease() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS", "VERDICT:PASS");
        // the bytes of the second file go after intake: the checks see the first file only
        held.bytes.set(1, null);

        runNow();

        assertTrue(released.isEmpty(), "the actions after release ran without the second file");
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(DecisionRecord.INTEGRITY_FAILED, held.decision.reason());
        assertEquals("item1", held.decision.itemName());
        assertTrue(held.valuesPresent);
    }

    @Test
    void aReleaseFromAStateItCannotLeaveRunsNoAction() {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        held.state = HeldStates.NEEDS_REVIEW;
        Release release = run.release();

        assertThrows(IllegalTransitionException.class,
                () -> release.release(held.path, HeldState.NEEDS_REVIEW, FormPolicy.DEFAULT));

        assertTrue(released.isEmpty(), "the actions after release ran from state needsReview");
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
    }

    /**
     * A remote check that hashes the stream of each file a buffer at a time, and passes the file when the hash is the
     * SHA-256 of intake. It may keep the stream and the file it was handed.
     */
    private static final class StreamingQualifier implements Qualifier {

        static final String NODE_TYPE = "test:streamingCheck";

        final List<String> hashes = new ArrayList<>();
        boolean keepStream;
        InputStream kept;
        QuarantinedFile file;

        @Override
        public String getNodeType() {
            return NODE_TYPE;
        }

        @Override
        public Scope scope() {
            return Scope.REMOTE;
        }

        @Override
        public boolean appliesTo(QuarantinedFile file, CheckSettings settings) {
            return true;
        }

        @Override
        public Submitted submit(QuarantinedFile handed, CheckSettings settings) {
            file = handed;
            try (InputStream in = handed.open()) {
                String hash = Sha256.hex(in);
                if (keepStream) {
                    // closed here, then ended with the session: the read after the call must still throw
                    kept = in;
                }
                hashes.add(hash);
                return Submitted.answered(hash.equals(handed.sha256()) ? Outcome.pass("stream.ok", null)
                        : Outcome.fail("stream.differs", null));
            } catch (IOException e) {
                return Submitted.answered(new Outcome.Failed(false, "stream.unreadable"));
            }
        }

        @Override
        public Outcome poll(String ticket) {
            throw new AssertionError("A streaming check answers at once");
        }
    }

    /** A metadata check that records what it saw of each file, tries to open it, and passes it. */
    private static final class MetadataProbe implements Qualifier {

        static final String NODE_TYPE = "test:metadataCheck";

        final List<String> seen = new ArrayList<>();
        int refusedOpens;

        @Override
        public String getNodeType() {
            return NODE_TYPE;
        }

        @Override
        public Scope scope() {
            return Scope.METADATA;
        }

        @Override
        public boolean appliesTo(QuarantinedFile file, CheckSettings settings) {
            return true;
        }

        @Override
        public Submitted submit(QuarantinedFile file, CheckSettings settings) {
            seen.add(file.fileName() + " " + file.mimeType() + " " + file.size());
            try (InputStream in = file.open()) {
                in.read();
            } catch (IOException expected) {
                refusedOpens++;
            }
            return Submitted.answered(Outcome.pass("metadata.ok", null));
        }

        @Override
        public Outcome poll(String ticket) {
            throw new AssertionError("A metadata check answers at once");
        }
    }

    /** A remote check that answers what the test scripts, one answer per call; a scripted exception is thrown. */
    private static final class ScriptedQualifier implements Qualifier {

        static final String NODE_TYPE = "test:scriptedCheck";

        final Deque<Object> answers = new ArrayDeque<>();

        @Override
        public String getNodeType() {
            return NODE_TYPE;
        }

        @Override
        public Scope scope() {
            return Scope.REMOTE;
        }

        @Override
        public boolean appliesTo(QuarantinedFile file, CheckSettings settings) {
            return true;
        }

        @Override
        public Submitted submit(QuarantinedFile file, CheckSettings settings) {
            return (Submitted) next();
        }

        @Override
        public Outcome poll(String ticket) {
            return (Outcome) next();
        }

        private Object next() {
            Object answer = answers.removeFirst();
            if (answer instanceof RuntimeException e) {
                throw e;
            }
            return answer;
        }
    }

    @Test
    void aFileNoCheckAppliesToIsWithheldAndNoCheckIsCalled() throws Exception {
        Held held = stores.hold(FORM);
        stores.addItem(held, "image/png", new byte[]{(byte) 0x89, 'P', 'N', 'G'});

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals("FILE_WITHHELD", held.decision.reason());
        assertTrue(calls.calls().isEmpty());
        assertTrue(held.anyBytes());
    }

    @Test
    void twoChecksPassInTheOrderOfTheListAndTheActionsRunOnce() throws Exception {
        lists.put(FORM, List.of(remote("firstCheck"), remote("secondCheck")));
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();
        runIgnoringSchedule();

        assertEquals(List.of("firstCheck", "secondCheck"),
                calls.calls().stream().map(MarkerQualifier.Call::checkName).toList());
        assertEquals(1, released.size());
        assertEquals(HeldStates.COMPLETED, held.state);
    }

    @Test
    void aFailOfTheFirstCheckNeverReachesTheSecond() throws Exception {
        lists.put(FORM, List.of(remote("firstCheck"), remote("secondCheck")));
        Held held = stores.hold(FORM, "VERDICT:FAIL");

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        assertEquals(1, calls.callsOf("firstCheck").size());
        assertTrue(calls.callsOf("secondCheck").isEmpty());
    }

    @Test
    void anInProcessCheckPlacedFirstSendsToReviewAndNoCheckIsCalled() throws Exception {
        lists.put(FORM, List.of(inProcess("inProcessCheck"), remote("remoteCheck")));
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals("IN_PROCESS_FIRST", held.decision.reason());
        assertEquals("inProcessCheck", held.decision.checkName());
        assertTrue(calls.calls().isEmpty());
    }

    @Test
    void anInProcessCheckPlacedFirstRunsWhenTheOperatorAllowsIt() throws Exception {
        run = newRun(new RunSettings(true, Backoff.DEFAULT));
        lists.put(FORM, List.of(inProcess("inProcessCheck"), remote("remoteCheck")));
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.COMPLETED, held.state);
    }

    @Test
    void aCheckThatNoQualifierServesSendsToReview() throws Exception {
        lists.put(FORM, List.of(CheckSettings.withDefaults("other:check", "unknownCheck")));
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals("QUALIFIER_MISSING", held.decision.reason());
    }

    @Test
    void aHashDifferenceRefusesTheReleaseAndNeverCallsTheActions() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS\nA note");
        // the bytes change after intake, and still carry the marker: every check passes them
        held.bytes.set(0, "VERDICT:PASS\nchanged after intake".getBytes(StandardCharsets.UTF_8));

        runNow();

        assertTrue(released.isEmpty(), "the actions after release ran on bytes that changed after intake");
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(DecisionRecord.INTEGRITY_FAILED, held.decision.reason());
        assertEquals("item0", held.decision.itemName());
        assertTrue(held.valuesPresent);
        assertTrue(held.anyBytes());
    }

    @Test
    void aCheckpointIsWrittenAfterEachAction() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(List.of(1, 2), held.checkpoints);
        assertEquals(2, held.completedActions);
        assertEquals(List.of(0), releasedFrom);
    }

    @Test
    void aFailedActionStopsAtReviewWithTheIndexToResumeFrom() throws Exception {
        actions = (submission, from, completed) -> {
            completed.accept(0);
            throw new DeferredActionException("Action 1 failed", 1, 2, null);
        };
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(1, held.completedActions);
        assertEquals(DecisionRecord.ACTION_FAILED, held.decision.reason());
        assertEquals(1, held.decision.failedAction());
        assertTrue(held.valuesPresent, "the values wait for the resume");
        assertTrue(held.anyBytes());
    }

    @Test
    void aReleaseOfAReleasingSubmissionResumesFromTheRecordedIndex() throws Exception {
        actions = twoActions();
        Held held = stores.hold(FORM, "VERDICT:PASS");
        held.state = HeldStates.RELEASING;
        held.completedActions = 1;

        run.release().release(held.path, HeldState.RELEASING, FormPolicy.DEFAULT);

        assertEquals(List.of(1), releasedFrom);
        assertEquals(HeldStates.COMPLETED, held.state);
    }

    @Test
    void aRefusedListKeepsTheIndexOfTheCheckpoint() throws Exception {
        actions = (submission, from, completed) -> {
            throw new DeferredActionException("The list was refused", DeferredActionException.NO_ACTION,
                    DeferredActionException.NO_ACTION, null);
        };
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(0, held.completedActions);
        assertEquals(0, held.decision.failedAction());
    }

    @Test
    void aFailingSubmissionDoesNotStopThePass() throws Exception {
        lists.put(OTHER_FORM, List.of(remote("remoteCheck")));
        Held first = stores.hold(FORM, "VERDICT:PASS");
        Held second = stores.hold(FORM, "VERDICT:PASS");
        Held third = stores.hold(OTHER_FORM, "VERDICT:PASS");
        stores.broken.add(first.path);
        broken.add(OTHER_FORM);

        RunReport report = runNow();

        assertEquals(3, report.processed().size());
        assertNotNull(report.processed().get(0).error());
        assertEquals(HeldStates.COMPLETED, second.state);
        assertNull(report.processed().get(1).error());
        assertNotNull(report.processed().get(2).error());
        assertEquals(HeldStates.CHECKING, third.state);
    }

    @Test
    void aPassThatFailsInCheckingWaitsForTheBackoffBeforeTheScheduledRunTriesAgain() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        broken.add(FORM);

        RunReport first = runNow();

        assertNotNull(first.processed().get(0).error());
        assertEquals(HeldStates.CHECKING, held.state);
        assertEquals(1, held.attempts);
        assertEquals(NOW.plus(Duration.ofMinutes(1)), held.nextAttempt);
        assertTrue(runNow().processed().isEmpty(), "the scheduled run waits for the back-off");
    }

    @Test
    void aSubmissionWhosePassesKeepFailingGoesToReviewOnceTheAttemptsAreExhausted() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 2)));
        Held held = stores.hold(FORM, "VERDICT:PASS");
        broken.add(FORM);

        runNow();
        RunReport second = runIgnoringSchedule();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(HeldStates.NEEDS_REVIEW, second.processed().get(0).state());
        assertNotNull(second.processed().get(0).error());
        assertEquals(2, held.attempts);
        assertNull(held.nextAttempt);
        assertEquals("ATTEMPTS_EXHAUSTED", held.decision.reason());
        assertNull(held.decision.itemName());
        assertEquals(List.of(new AuditRecord(AuditRecord.RUN, null, "checking", "needsReview", NOW)), held.audit);
    }

    /** The next state write throws, as a session that breaks. */
    private void breakNextStateWrite() {
        stores.beforeStateWrite = () -> {
            throw new IllegalStateException("the session broke");
        };
    }

    @Test
    void aPassThatWroteItsAttemptBeforeItFailedCountsOneAttemptAndNotTwo() throws Exception {
        Held held = stores.hold(FORM, "PENDING:1000");
        held.state = HeldStates.CHECKING;
        held.attempts = 4;
        // the pass writes 5 attempts for its pending check, then its move to checking again fails
        breakNextStateWrite();

        runNow();

        assertEquals(HeldStates.CHECKING, held.state);
        assertEquals(5, held.attempts);
        assertEquals(NOW.plus(Backoff.DEFAULT.delay(5)), held.nextAttempt);
    }

    @Test
    void aPassThatBroughtANewPassBeforeItFailedStartsTheAttemptsOver() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 10)));
        Held held = stores.hold(FORM, "VERDICT:PASS");
        held.state = HeldStates.CHECKING;
        held.attempts = 9;
        // the check passes, then the move to releasing fails
        breakNextStateWrite();

        runNow();

        assertEquals(HeldStates.CHECKING, held.state);
        assertNull(held.decision);
        assertEquals(1, held.attempts);
        assertEquals(NOW.plus(Duration.ofMinutes(1)), held.nextAttempt);
    }

    @Test
    void aPassThatSavedAPassBeforeTheSaveOfAnotherFileFailedStartsTheAttemptsOver() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 10)));
        // two files with the same content share one outcome key: the pass saves one outcome for each
        Held held = stores.hold(FORM, "VERDICT:PASS", "VERDICT:PASS");
        held.state = HeldStates.CHECKING;
        held.attempts = 9;
        stores.failingOutcome.add("item1");

        runNow();

        assertEquals(HeldStates.CHECKING, held.state);
        assertNull(held.decision);
        assertEquals(1, held.attempts);
        assertEquals(NOW.plus(Duration.ofMinutes(1)), held.nextAttempt);
    }

    @Test
    void aRejectWhoseDeletionFailsAtTheLastAttemptKeepsItsDecisionAndNeverGoesToReview() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 1)));
        Held held = stores.hold(FORM, "VERDICT:FAIL");
        stores.failingDeletion.add(held.path);

        runNow();

        // a review would offer the release of a file that a check failed: the next pass rejects it again
        assertEquals(HeldStates.CHECKING, held.state);
        assertEquals("CHECK_FAILED", held.decision.reason());
        assertEquals(1, held.attempts);
        assertEquals(NOW.plus(Duration.ofMinutes(1)), held.nextAttempt);
    }

    @Test
    void anExhaustedSubmissionWhoseMoveToReviewFailsWritesNoDecisionAndWaitsForTheBackoff() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 1)));
        Held held = stores.hold(FORM, "VERDICT:PASS");
        held.state = HeldStates.CHECKING;
        broken.add(FORM);
        breakNextStateWrite();

        RunReport report = runNow();

        assertEquals(HeldStates.CHECKING, held.state);
        assertEquals(HeldStates.CHECKING, report.processed().get(0).state());
        assertNull(held.decision);
        assertEquals(1, held.attempts);
        assertEquals(NOW.plus(Duration.ofMinutes(1)), held.nextAttempt);
        assertTrue(held.audit.isEmpty());
    }

    @Test
    void anExhaustedSubmissionWhoseDecisionCannotBeWrittenStaysInReview() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 1)));
        Held held = stores.hold(FORM, "VERDICT:PASS");
        held.state = HeldStates.CHECKING;
        broken.add(FORM);
        stores.failingDecision.add(held.path);

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertNull(held.decision);
        assertEquals(1, held.attempts);
        assertNull(held.nextAttempt);
        assertEquals(List.of(new AuditRecord(AuditRecord.RUN, null, "checking", "needsReview", NOW)), held.audit);
    }

    @Test
    void anExhaustedSubmissionThatAnotherServerMovedFirstGetsNoDecisionAndNoAttempt() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 1)));
        Held held = stores.hold(FORM, "VERDICT:PASS");
        held.state = HeldStates.CHECKING;
        broken.add(FORM);
        // a manager on another server rejects it before the move to review
        stores.beforeStateWrite = () -> held.state = HeldStates.REJECTED;

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        assertNull(held.decision);
        assertEquals(0, held.attempts);
        assertNull(held.nextAttempt);
    }

    @Test
    void aPassThatFailsInHeldWaitsForTheBackoffBeforeTheScheduledRunTriesAgain() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        breakNextStateWrite();

        RunReport first = runNow();

        assertNotNull(first.processed().get(0).error());
        assertEquals(HeldStates.HELD, held.state);
        assertEquals(1, held.attempts);
        assertEquals(NOW.plus(Duration.ofMinutes(1)), held.nextAttempt);
        assertTrue(runNow().processed().isEmpty(), "the scheduled run waits for the back-off");
    }

    @Test
    void aSubmissionWhosePassesKeepFailingInHeldGoesToReviewOnceTheAttemptsAreExhausted() throws Exception {
        run = newRun(new RunSettings(false, new Backoff(Duration.ofMinutes(1), Duration.ofHours(1), 1)));
        Held held = stores.hold(FORM, "VERDICT:PASS");
        breakNextStateWrite();

        RunReport report = runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(List.of(HeldStates.CHECKING, HeldStates.NEEDS_REVIEW), held.states);
        assertEquals(HeldStates.NEEDS_REVIEW, report.processed().get(0).state());
        assertEquals("ATTEMPTS_EXHAUSTED", held.decision.reason());
        assertNull(held.nextAttempt);
    }

    @Test
    void anUnexpectedFailureIsAnsweredByItsClassAloneAndNeverQuotesItsMessage() throws Exception {
        stores.hold(FORM, "VERDICT:PASS");
        actions = (submission, from, completed) -> {
            throw new IllegalStateException("the action read the value Ada");
        };

        RunReport report = runNow();

        assertEquals("IllegalStateException", report.processed().get(0).error());
    }

    @Test
    void aSubmissionWhoseFormIsGoneGoesToReviewAndCallsNoCheck() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        gone.add(FORM);

        RunReport report = runNow();

        assertNull(report.processed().get(0).error());
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(DecisionRecord.FORM_GONE, held.decision.reason());
        assertTrue(calls.calls().isEmpty());
        assertTrue(released.isEmpty());
    }

    @Test
    void aReleaseWhoseRunAuditCannotBeWrittenIsStillReportedCompleted() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        stores.failingAudit.add(held.path);

        RunReport report = runNow();

        assertNull(report.processed().get(0).error());
        assertEquals(HeldStates.COMPLETED, report.processed().get(0).state());
        assertEquals(HeldStates.COMPLETED, held.state);
    }

    @Test
    void aRunRestrictedToOneFormLeavesTheOthers() throws Exception {
        lists.put(OTHER_FORM, List.of(remote("remoteCheck")));
        Held mine = stores.hold(FORM, "VERDICT:PASS");
        Held other = stores.hold(OTHER_FORM, "VERDICT:PASS");

        run.run(InMemoryQuarantine.SITE, FORM, false);

        assertEquals(HeldStates.COMPLETED, mine.state);
        assertEquals(HeldStates.HELD, other.state);
    }

    @Test
    void finalAndReviewStatesAreNeverDue() {
        for (String state : List.of(HeldStates.RELEASING, HeldStates.COMPLETED, HeldStates.REJECTED,
                HeldStates.NEEDS_REVIEW)) {
            Held held = stores.hold(FORM, "VERDICT:PASS");
            held.state = state;
            held.nextAttempt = NOW.minusSeconds(1);
            assertFalse(QuarantineRun.isDue(recordOf(held), NOW, true), state);
            assertFalse(QuarantineRun.isDue(recordOf(held), NOW, false), state);
            held.nextAttempt = null;
            assertFalse(QuarantineRun.isDue(recordOf(held), NOW, false), state);
        }
    }

    @Test
    void theScheduleTakesHeldAtOnceAndCheckingOnceItsNextAttemptHasCome() {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        assertTrue(QuarantineRun.isDue(recordOf(held), NOW, false));
        held.state = HeldStates.CHECKING;
        held.nextAttempt = null;
        assertTrue(QuarantineRun.isDue(recordOf(held), NOW, false), "a retry of a manager leaves no next attempt");
        held.nextAttempt = NOW;
        assertTrue(QuarantineRun.isDue(recordOf(held), NOW, false));
        held.nextAttempt = NOW.plusSeconds(1);
        assertFalse(QuarantineRun.isDue(recordOf(held), NOW, false));
        assertTrue(QuarantineRun.isDue(recordOf(held), NOW, true), "run now ignores the schedule");
    }

    /** A submission of the form in that state, with that next attempt or none. */
    private Held inState(String formId, String state, Instant nextAttempt) {
        Held held = stores.hold(formId, "VERDICT:PASS");
        held.state = state;
        held.nextAttempt = nextAttempt;
        return held;
    }

    /** One submission of each state that is never due, with a next attempt that has come and with none. */
    private void neverDue(String formId) {
        for (String state : List.of(HeldStates.RELEASING, HeldStates.COMPLETED, HeldStates.REJECTED,
                HeldStates.NEEDS_REVIEW)) {
            inState(formId, state, NOW.minusSeconds(60));
            inState(formId, state, null);
        }
    }

    private static List<String> paths(RunReport report) {
        return report.processed().stream().map(RunReport.Processed::path).toList();
    }

    @Test
    void aScheduledPassTakesTheDueSubmissionsOfEachFormOldestFirstAndNoOther() throws Exception {
        lists.put(OTHER_FORM, List.of(remote("remoteCheck")));
        Held held = inState(FORM, HeldStates.HELD, null);
        neverDue(FORM);
        Held stuck = inState(FORM, HeldStates.CHECKING, null);
        inState(FORM, HeldStates.CHECKING, NOW.plusSeconds(1));
        inState(OTHER_FORM, HeldStates.HELD, NOW.plusSeconds(60));
        Held came = inState(OTHER_FORM, HeldStates.CHECKING, NOW);
        Held heldAgain = inState(OTHER_FORM, HeldStates.HELD, NOW.minusSeconds(60));
        neverDue(OTHER_FORM);

        RunReport report = runNow();

        assertEquals(List.of(held.path, stuck.path, heldAgain.path, came.path), paths(report),
                "a checking submission with no next attempt, as a retry of a manager leaves it, is due");
    }

    @Test
    void aPassThatIgnoresTheScheduleTakesEveryHeldOrCheckingSubmissionOfEachForm() throws Exception {
        lists.put(OTHER_FORM, List.of(remote("remoteCheck")));
        neverDue(FORM);
        Held ahead = inState(FORM, HeldStates.CHECKING, NOW.plusSeconds(60));
        Held held = inState(OTHER_FORM, HeldStates.HELD, null);
        Held heldAhead = inState(OTHER_FORM, HeldStates.HELD, NOW.plusSeconds(60));
        neverDue(OTHER_FORM);

        assertEquals(List.of(held.path, heldAhead.path, ahead.path), paths(runIgnoringSchedule()),
                "no next attempt first, then the next attempt that comes first, form by form");
    }

    @Test
    void aPassReadsItsDueSubmissionsByAQueryAndNeverWalksTheRecordsThatTheRetentionKeeps() throws Exception {
        for (int i = 0; i < 100; i++) {
            inState(FORM, i % 2 == 0 ? HeldStates.COMPLETED : HeldStates.REJECTED, null);
        }
        Held due = inState(FORM, HeldStates.HELD, null);

        RunReport report = runNow();

        assertEquals(List.of(due.path), paths(report));
        assertEquals(0, stores.listCalls, "the pass walked every record of the form");
    }

    @Test
    void aPassSelectsTheDueSubmissionsOfTheSiteOnceWhateverItsNumberOfForms() throws Exception {
        for (String form : List.of(FORM, OTHER_FORM, "6a1f0c3e-0000-4000-8000-000000000003")) {
            inState(form, HeldStates.HELD, null);
        }

        assertEquals(3, runNow().processed().size());
        assertEquals(1, stores.dueCalls, "one selection for the site, not one for each form");
    }

    @Test
    void aPassRunsTheSubmissionsFormByFormEachFormInTheOrderOfItsOldestSubmission() throws Exception {
        lists.put(OTHER_FORM, List.of(remote("remoteCheck")));
        Held first = inState(FORM, HeldStates.HELD, null);
        Held other = inState(OTHER_FORM, HeldStates.HELD, null);
        Held second = inState(FORM, HeldStates.HELD, null);

        assertEquals(List.of(first.path, second.path, other.path), paths(runNow()));
    }

    @Test
    void aPassTakesTheOldestDueSubmissionsUpToItsCapAndTheNextPassTakesTheRest() throws Exception {
        maxPerPass = 2;
        run = newRun(RunSettings.DEFAULT);
        List<Held> due = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            due.add(inState(FORM, HeldStates.HELD, null));
        }

        assertEquals(List.of(due.get(0).path, due.get(1).path), paths(runNow()));
        assertEquals(List.of(due.get(2).path, due.get(3).path), paths(runNow()));
        assertEquals(List.of(due.get(4).path), paths(runNow()));
        assertEquals(List.of(2, 2, 2), stores.dueLimits, "the cap bounds the query, not only the loop");
    }

    @Test
    void aRepeatedRunThatIgnoresTheScheduleReachesTheSubmissionsBeyondItsCap() throws Exception {
        maxPerPass = 2;
        run = newRun(RunSettings.DEFAULT);
        Held first = stores.hold(FORM, "DOWN");
        Held second = stores.hold(FORM, "DOWN");
        Held third = stores.hold(FORM, "DOWN");

        assertEquals(List.of(first.path, second.path), paths(runIgnoringSchedule()));
        assertEquals(HeldStates.CHECKING, first.state, "tried, and still checking");

        assertEquals(List.of(third.path, first.path), paths(runIgnoringSchedule()),
                "the submission never tried first, then the one whose next attempt comes first");
    }

    @Test
    void aNonPositiveCapFallsBackToTheDefault() throws Exception {
        maxPerPass = 0;
        run = newRun(RunSettings.DEFAULT);
        inState(FORM, HeldStates.HELD, null);

        runNow();

        assertEquals(List.of(QuarantineRun.DEFAULT_MAX_PER_PASS), stores.dueLimits);
    }

    /** A search index that has not seen the last change yet hands the pass a submission that is no longer due. */
    @Test
    void aPassSkipsASubmissionThatTheQueryReturnedButThatIsNoLongerDue() throws Exception {
        Held completed = inState(FORM, HeldStates.COMPLETED, null);
        Held ahead = inState(FORM, HeldStates.CHECKING, NOW.plusSeconds(60));
        stores.staleInIndex.addAll(List.of(completed.path, ahead.path));
        Held due = inState(FORM, HeldStates.HELD, null);

        assertEquals(List.of(due.path), paths(runNow()));
        assertEquals(HeldStates.COMPLETED, completed.state);
        assertEquals(HeldStates.CHECKING, ahead.state);
        assertTrue(ahead.outcomes.isEmpty(), "no check ran on a submission whose next attempt is ahead");
    }

    /** Jahia accepts a site key of any length; the queries of the quarantine refuse one over 64 characters. */
    /** Jahia accepts a site key of any length, and the characters that its configuration adds. */
    @Test
    void aSiteKeyThatJahiaAcceptsIsRunAndItsDueSubmissionsAreRead() throws Exception {
        for (String key : List.of("a".repeat(70), "site.a", "o'site")) {
            run.run(key, null, false);
        }

        assertEquals(3, stores.dueCalls, "one selection for each site");
        assertFalse(runLock.calls.isEmpty(), "the lock of each site taken");
    }

    @Test
    void aSiteKeyThatCannotNameASiteNodeFailsTheRunBeforeAnyLockOrRead() {
        assertThrows(QuarantineStoreException.class, () -> run.run("a/b", null, false));

        assertTrue(runLock.calls.isEmpty(), "no lock taken");
        assertEquals(0, stores.dueCalls, "nothing read");
    }

    @Test
    void theRunWritesOneAuditRecordWithNoUserWhenItReleasesRejectsOrSendsToReview() throws Exception {
        Held completed = stores.hold(FORM, "VERDICT:PASS\nOne");
        Held rejected = stores.hold(FORM, "VERDICT:FAIL\nTwo");
        Held inReview = stores.hold(FORM, "INCONCLUSIVE\nThree");

        runNow();

        assertEquals(List.of(new AuditRecord(AuditRecord.RUN, null, "held", "completed", NOW)), completed.audit);
        assertEquals(List.of(new AuditRecord(AuditRecord.RUN, null, "held", "rejected", NOW)), rejected.audit);
        assertEquals(List.of(new AuditRecord(AuditRecord.RUN, null, "held", "needsReview", NOW)), inReview.audit);
    }

    @Test
    void aSubmissionThatKeepsCheckingGetsNoAuditRecord() throws Exception {
        Held held = stores.hold(FORM, "DOWN");

        runNow();

        assertEquals(HeldStates.CHECKING, held.state);
        assertTrue(held.audit.isEmpty());
    }

    @Test
    void aReleaseThatStopsHalfWayGetsAnAuditRecordOfTheRun() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS");
        actions = (submission, from, completed) -> {
            throw new IllegalStateException("The action broke");
        };

        RunReport report = runNow();

        assertEquals("releasing", report.processed().get(0).state(), "a release that stopped half way");
        assertEquals(List.of(new AuditRecord(AuditRecord.RUN, null, "held", "releasing", NOW)), held.audit);
    }

    // --- the policy of the form: release the values on a fail, and the scan status ---

    private static final String SCAN_STATUS = "documentScanStatus";

    private static FormPolicy policy(OnFail onFail, boolean scanStatusTaken) {
        return new FormPolicy(onFail, SCAN_STATUS, "clean", "failed", false, scanStatusTaken);
    }

    /** A held submission whose visitor sent a value with the name of the scan status. */
    private Held heldWithForgedStatus(String forged, String... texts) {
        Held held = stores.hold(FORM, texts);
        held.values = Map.of("fullName", List.of("Ada"), SCAN_STATUS, List.of(forged));
        return held;
    }

    @Test
    void aFailUnderReleaseValuesDeletesTheBytesThenReleasesTheValuesAloneWithTheFailedStatus() throws Exception {
        policy = policy(OnFail.RELEASE_VALUES, false);
        Held held = heldWithForgedStatus("clean", "VERDICT:FAIL\nA bad file");
        List<Boolean> bytesWhenTheActionsRan = new ArrayList<>();
        DeferredActions recording = twoActions();
        actions = (submission, from, completed) -> {
            bytesWhenTheActionsRan.add(held.anyBytes());
            recording.run(submission, from, completed);
        };

        RunReport report = runNow();

        assertEquals(List.of(HeldStates.CHECKING, HeldStates.RELEASING, HeldStates.COMPLETED), held.states);
        assertEquals(List.of(false), bytesWhenTheActionsRan, "the bytes were still held when the actions ran");
        HeldSubmission submission = released.get(0);
        assertTrue(submission.files().isEmpty(), "the failed file reached the actions after release");
        assertEquals(List.of("failed"), submission.parameters().get(SCAN_STATUS));
        assertEquals(List.of("Ada"), submission.parameters().get("fullName"));
        assertEquals(List.of(InMemoryQuarantine.SECRET), submission.sensitiveParameters().get("password"));
        assertEquals("CHECK_FAILED", held.decision.reason(), "the decision keeps the failed verdict");
        assertEquals("item0", held.decision.itemName());
        assertTrue(held.valuesOnly);
        assertFalse(held.valuesPresent, "values deleted once completed");
        assertEquals(List.of(new AuditRecord(AuditRecord.RUN, null, "held", "completed", NOW)), held.audit);
        assertEquals(HeldStates.COMPLETED, report.processed().get(0).state());
    }

    @Test
    void aPassAddsTheCleanStatusWhateverTheVisitorSent() throws Exception {
        policy = policy(OnFail.REJECT, false);
        Held held = heldWithForgedStatus("failed", "VERDICT:PASS\nA good file");

        runNow();

        assertEquals(HeldStates.COMPLETED, held.state);
        assertEquals(1, released.get(0).files().size());
        assertEquals(List.of("clean"), released.get(0).parameters().get(SCAN_STATUS));
        assertFalse(held.valuesOnly);
    }

    @Test
    void theDefaultPolicyRejectsAFailAndAddsNoStatus() throws Exception {
        Held failed = heldWithForgedStatus("clean", "VERDICT:FAIL\nOne");
        Held passed = heldWithForgedStatus("forged", "VERDICT:PASS\nTwo");

        runNow();

        assertEquals(HeldStates.REJECTED, failed.state);
        assertFalse(failed.valuesOnly);
        assertEquals(HeldStates.COMPLETED, passed.state);
        assertEquals(1, released.size(), "the rejected submission ran no action");
        assertEquals(List.of("forged"), released.get(0).parameters().get(SCAN_STATUS));
    }

    @Test
    void aFailUnderReleaseValuesWhoseActionFailsStopsInReviewWithNoByteLeft() throws Exception {
        policy = policy(OnFail.RELEASE_VALUES, false);
        Held held = heldWithForgedStatus("clean", "VERDICT:FAIL");
        actions = (submission, from, completed) -> {
            throw new DeferredActionException("Action 0 failed", 0, 2, null);
        };

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(DecisionRecord.ACTION_FAILED, held.decision.reason());
        assertFalse(held.anyBytes(), "a later event could release the failed file");
        assertTrue(held.valuesOnly);
        assertTrue(held.valuesPresent, "values kept for a resume");
    }

    @Test
    void aValuesReleaseThatChecksAgainReleasesTheValuesAloneAgain() throws Exception {
        policy = policy(OnFail.RELEASE_VALUES, false);
        Held held = stores.hold(FORM, "VERDICT:PASS");
        held.state = HeldStates.CHECKING;
        held.valuesOnly = true;
        held.bytes.set(0, null);
        Release release = run.release();

        HeldState state = release.release(held.path, HeldState.CHECKING, policy);

        assertEquals(HeldState.COMPLETED, state);
        assertEquals(List.of(HeldStates.RELEASING, HeldStates.COMPLETED), held.states);
        assertTrue(released.get(0).files().isEmpty());
        assertEquals(List.of("failed"), released.get(0).parameters().get(SCAN_STATUS));
    }

    @Test
    void aFieldNamedLikeTheScanStatusSendsAPassToReview() throws Exception {
        policy = policy(OnFail.REJECT, true);
        Held held = stores.hold(FORM, "VERDICT:PASS");

        runNow();

        assertEquals(HeldStates.NEEDS_REVIEW, held.state);
        assertEquals(DecisionRecord.SCAN_STATUS_TAKEN, held.decision.reason());
        assertTrue(released.isEmpty(), "an action ran with the status written over a field");
        assertTrue(held.anyBytes());
    }

    @Test
    void aFieldNamedLikeTheScanStatusRejectsAFailUnderReleaseValues() throws Exception {
        policy = policy(OnFail.RELEASE_VALUES, true);
        Held held = stores.hold(FORM, "VERDICT:FAIL");

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        assertEquals("CHECK_FAILED", held.decision.reason());
        assertTrue(released.isEmpty());
        assertFalse(held.valuesOnly);
    }

    @Test
    void anInconclusiveThatRejectsUnderReleaseValuesStillRejects() throws Exception {
        policy = policy(OnFail.RELEASE_VALUES, false);
        lists.put(FORM, List.of(new CheckSettings(MarkerQualifier.REMOTE_TYPE, "remoteCheck",
                OnInconclusive.REJECT, OnUnavailable.RETRY)));
        Held held = stores.hold(FORM, "INCONCLUSIVE");

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        assertTrue(released.isEmpty(), "only a FAIL releases the values alone");
    }

    @Test
    void aValuesReleaseWhoseSaveFailsKeepsEverythingAndTheNextRunReleasesTheValues() throws Exception {
        policy = policy(OnFail.RELEASE_VALUES, false);
        Held held = stores.hold(FORM, "VERDICT:FAIL");
        stores.failingValuesRelease.add(held.path);

        RunReport failed = runNow();

        assertNotNull(failed.processed().get(0).error(), "the run reports the failed save");
        assertEquals(HeldStates.CHECKING, held.state);
        assertTrue(held.anyBytes(), "bytes deleted by a save that failed");
        assertFalse(held.valuesOnly);
        assertTrue(held.valuesPresent);
        assertEquals("CHECK_FAILED", held.decision.reason());
        assertTrue(released.isEmpty());

        stores.failingValuesRelease.clear();
        runIgnoringSchedule();

        assertEquals(HeldStates.COMPLETED, held.state);
        assertTrue(released.get(0).files().isEmpty());
        assertEquals(List.of("failed"), released.get(0).parameters().get(SCAN_STATUS));
        assertEquals("CHECK_FAILED", held.decision.reason());
    }

    @Test
    void aFailAfterAnActionRanRejectsUnderReleaseValues() throws Exception {
        policy = policy(OnFail.RELEASE_VALUES, false);
        Held held = stores.hold(FORM, "VERDICT:FAIL");
        held.completedActions = 1;

        runNow();

        assertEquals(HeldStates.REJECTED, held.state, "an action already received the files");
        assertTrue(released.isEmpty());
        assertFalse(held.valuesOnly);
    }

    @Test
    void aReleaseValuesAfterAnActionRanIsRefusedBeforeAnyChange() {
        policy = policy(OnFail.RELEASE_VALUES, false);
        Held held = stores.hold(FORM, "VERDICT:FAIL");
        held.state = HeldStates.CHECKING;
        held.completedActions = 1;
        Release release = run.release();
        FormPolicy releaseValues = policy;

        assertThrows(IllegalStateException.class,
                () -> release.releaseValues(held.path, HeldState.CHECKING, releaseValues));

        assertTrue(held.anyBytes());
        assertFalse(held.valuesOnly);
        assertEquals(HeldStates.CHECKING, held.state);
    }

    private HeldRecord recordOf(Held held) {
        try {
            return stores.heldRecord(held.path).orElseThrow();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private Map<String, List<CheckTrace.Status>> traceOf(Held held) throws Exception {
        Map<String, List<CheckTrace.Status>> statuses = new LinkedHashMap<>();
        run.trace(stores.heldRecord(held.path).orElseThrow(), stores.outcomes(held.path)).forEach((item, trace) ->
                statuses.put(item, trace.stream().map(CheckTrace.Traced::status).toList()));
        return statuses;
    }

    @Test
    void theTraceNamesTheCheckAfterARefusalFromTheRecordedOutcomes() throws Exception {
        lists.put(FORM, List.of(remote("remoteCheck"), remote("laterCheck")));
        Held held = stores.hold(FORM, "VERDICT:FAIL\nOne");

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        assertEquals(Map.of("item0", List.of(CheckTrace.Status.RECORDED, CheckTrace.Status.AFTER_STOP)), traceOf(held));
    }

    @Test
    void theTraceFindsTheOutcomeOfAMetadataCheckByTheNameAndTypeOfEachFile() throws Exception {
        run.addQualifier(new AllowListQualifier());
        Map<String, List<String>> allowed = Map.of("extensions", List.of("pdf"), "mimeTypes", List.of("application/pdf"));
        lists.put(FORM, List.of(new CheckSettings(AllowListQualifier.NODE_TYPE, "allowList", OnInconclusive.REVIEW,
                OnUnavailable.RETRY, allowed), remote("remoteCheck")));
        Held held = stores.hold(FORM);
        byte[] same = "%PDF-1.7 the same bytes".getBytes(StandardCharsets.UTF_8);
        stores.addItem(held, "doc.pdf", "application/pdf", same);
        stores.addItem(held, "doc.exe", "application/x-msdownload", same);

        runNow();

        assertEquals(HeldStates.REJECTED, held.state);
        Map<String, List<CheckTrace.Status>> trace = traceOf(held);
        assertEquals(CheckTrace.Status.RECORDED, trace.get("item0").get(0), "the PASS of the pdf");
        assertEquals(CheckTrace.Status.RECORDED, trace.get("item1").get(0), "the FAIL of the exe, of the same bytes");
    }

    @Test
    void aCheckWithNoOutcomeWaitsWhileTheSubmissionIsHeldOrCheckingAndIsNotRunOnceItLeavesThem() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS\nOne");
        Map<String, CheckTrace.Status> byState = new LinkedHashMap<>();
        for (String state : HeldStates.ALL) {
            held.state = state;
            byState.put(state, traceOf(held).get("item0").get(0));
        }

        assertEquals(Map.of(HeldStates.HELD, CheckTrace.Status.WAITING, HeldStates.CHECKING, CheckTrace.Status.WAITING,
                HeldStates.RELEASING, CheckTrace.Status.NOT_RUN, HeldStates.COMPLETED, CheckTrace.Status.NOT_RUN,
                HeldStates.REJECTED, CheckTrace.Status.NOT_RUN, HeldStates.NEEDS_REVIEW, CheckTrace.Status.NOT_RUN),
                byState);
    }

    @Test
    void aRetriedSubmissionWaitsForItsChecksAlthoughItKeepsItsDecision() throws Exception {
        Held held = stores.hold(FORM, "INCONCLUSIVE\nOne");
        runNow();
        assertEquals(HeldStates.NEEDS_REVIEW, held.state);

        stores.restartChecks(held.path, HeldStates.NEEDS_REVIEW, HeldStates.HELD);

        assertNotNull(held.decision, "the retry keeps the decision");
        assertEquals(Map.of("item0", List.of(CheckTrace.Status.WAITING)), traceOf(held));
    }

    @Test
    void theTraceOfASubmissionWhoseFormIsGoneIsEmpty() throws Exception {
        Held held = stores.hold(FORM, "VERDICT:PASS\nOne");
        gone.add(FORM);

        assertEquals(Map.of(), traceOf(held));
    }
}
