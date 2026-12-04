package org.jahia.modules.formidable.quarantine.chain;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jahia.modules.formidable.quarantine.api.CheckSettings;
import org.jahia.modules.formidable.quarantine.api.OnInconclusive;
import org.jahia.modules.formidable.quarantine.api.OnUnavailable;
import org.jahia.modules.formidable.quarantine.api.Outcome;
import org.jahia.modules.formidable.quarantine.api.QuarantinedFile;
import org.jahia.modules.formidable.quarantine.api.Qualifier;
import org.jahia.modules.formidable.quarantine.api.Scope;
import org.jahia.modules.formidable.quarantine.api.Submitted;
import org.jahia.modules.formidable.quarantine.chain.CheckTrace.Status;
import org.junit.jupiter.api.Test;

import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.IMAGE;
import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.check;
import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.failed;
import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.key;
import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.passed;
import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.pending;
import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.remote;
import static org.jahia.modules.formidable.quarantine.chain.ChainFixtures.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CheckTraceTest {

    private final Map<OutcomeKey, RecordedOutcome> recorded = new HashMap<>();
    private final ChainFixtures.TestFile file = text("aaa");
    private final ChainCheck first = remote("first");
    private final ChainCheck second = remote("second");
    private final ChainCheck imagesOnly = check("imagesOnly", Scope.REMOTE, IMAGE, OnInconclusive.REVIEW,
            OnUnavailable.RETRY);

    @Test
    void aCheckThatDoesNotApplyIsNamedAndTheNextOneShowsItsOutcome() {
        recorded.put(key(file, second), failed());
        assertEquals(List.of(Status.NOT_APPLICABLE, Status.RECORDED), statuses(true, imagesOnly, second));
    }

    @Test
    void aCheckThatDoesNotApplyLetsTheNextOneWaitForItsTurn() {
        assertEquals(List.of(Status.NOT_APPLICABLE, Status.WAITING), statuses(false, imagesOnly, second));
    }

    @Test
    void aRecordedRefusalOfACheckThatNoLongerAppliesStillStopsTheChecksAfterIt() {
        recorded.put(key(file, imagesOnly), failed());
        assertEquals(List.of(Status.RECORDED, Status.AFTER_STOP), statuses(true, imagesOnly, second));
    }

    @Test
    void aCheckAfterOneThatDidNotPassTheFileIsAfterTheStop() {
        recorded.put(key(file, first), failed());
        assertEquals(List.of(Status.RECORDED, Status.AFTER_STOP), statuses(true, first, second));
    }

    @Test
    void aCheckAfterOneThatStillWaitsIsAfterTheStop() {
        recorded.put(key(file, first), pending("t-1"));
        assertEquals(List.of(Status.RECORDED, Status.AFTER_STOP), statuses(false, first, second));
    }

    @Test
    void aCheckAfterAPassIsWaitingWhileTheRunGoesOn() {
        recorded.put(key(file, first), passed());
        assertEquals(List.of(Status.RECORDED, Status.WAITING), statuses(false, first, second));
    }

    @Test
    void aCheckAfterAPassIsNotRunOnceTheSubmissionIsDecided() {
        recorded.put(key(file, first), passed());
        assertEquals(List.of(Status.RECORDED, Status.NOT_RUN), statuses(true, first, second));
    }

    @Test
    void aCheckThatDoesNotApplyIsNamedAfterTheStopToo() {
        recorded.put(key(file, first), failed());
        assertEquals(List.of(Status.RECORDED, Status.NOT_APPLICABLE), statuses(true, first, imagesOnly));
    }

    @Test
    void aCheckThatNoQualifierServesStopsTheChecksAfterIt() {
        ChainCheck orphan = new ChainCheck(CheckSettings.withDefaults("test:goneCheck", "gone"), null);
        assertEquals(List.of(Status.NO_QUALIFIER, Status.AFTER_STOP), statuses(true, orphan, first));
    }

    @Test
    void aQualifierThatThrowsGivesAnUnknownStatusAndTheTraceGoesOn() {
        ChainCheck throwing = new ChainCheck(CheckSettings.withDefaults(Throwing.TYPE, "throwing"), new Throwing());
        recorded.put(key(file, first), passed());
        assertEquals(List.of(Status.UNKNOWN, Status.RECORDED, Status.NOT_RUN),
                statuses(true, throwing, first, second));
    }

    @Test
    void theTraceKeepsTheOrderAndTheNamesOfTheList() {
        assertEquals(List.of(new CheckTrace.Traced("second", Status.WAITING),
                        new CheckTrace.Traced("first", Status.WAITING)),
                CheckTrace.of(List.of(second, first), file, recorded, false));
    }

    private List<Status> statuses(boolean decided, ChainCheck... checks) {
        return CheckTrace.of(List.of(checks), file, recorded, decided).stream().map(CheckTrace.Traced::status)
                .toList();
    }

    /** A qualifier of another module that fails to say whether it applies. */
    private static final class Throwing implements Qualifier {

        static final String TYPE = "test:throwingCheck";

        @Override
        public String getNodeType() {
            return TYPE;
        }

        @Override
        public Scope scope() {
            return Scope.REMOTE;
        }

        @Override
        public boolean appliesTo(QuarantinedFile file, CheckSettings settings) {
            throw new IllegalStateException("broken qualifier");
        }

        @Override
        public Submitted submit(QuarantinedFile file, CheckSettings settings) {
            throw new AssertionError("The trace never calls a check");
        }

        @Override
        public Outcome poll(String ticket) {
            throw new AssertionError("The trace never calls a check");
        }
    }
}
