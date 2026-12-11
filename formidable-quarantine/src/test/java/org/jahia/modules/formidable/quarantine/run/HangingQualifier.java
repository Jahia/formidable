package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.api.CheckSettings;
import org.jahia.modules.formidable.quarantine.api.Outcome;
import org.jahia.modules.formidable.quarantine.api.QuarantinedFile;
import org.jahia.modules.formidable.quarantine.api.Qualifier;
import org.jahia.modules.formidable.quarantine.api.Scope;
import org.jahia.modules.formidable.quarantine.api.Submitted;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A test double of a check whose service never answers: each submit, or each poll when it hands out a ticket, waits
 * until the test opens the gate or the run interrupts the call.
 */
final class HangingQualifier implements Qualifier {

    static final String TYPE = "test:hangingCheck";

    private final CountDownLatch gate = new CountDownLatch(1);
    private final AtomicInteger submits = new AtomicInteger();
    private final AtomicInteger polls = new AtomicInteger();
    private final boolean hangOnPoll;

    /** @param hangOnPoll false: the submit hangs; true: the submit answers a ticket at once, and the poll hangs */
    HangingQualifier(boolean hangOnPoll) {
        this.hangOnPoll = hangOnPoll;
    }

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
        return true;
    }

    @Override
    public Submitted submit(QuarantinedFile file, CheckSettings settings) {
        submits.incrementAndGet();
        if (hangOnPoll) {
            return Submitted.ticket("ticket-" + submits.get());
        }
        hang();
        return Submitted.answered(Outcome.pass("stub.late", "PASS"));
    }

    @Override
    public Outcome poll(String ticket) {
        polls.incrementAndGet();
        hang();
        return Outcome.pass("stub.late", "PASS");
    }

    int submits() {
        return submits.get();
    }

    int polls() {
        return polls.get();
    }

    /** Lets every call that hangs return: the end of the test. */
    void open() {
        gate.countDown();
    }

    private void hang() {
        try {
            if (!gate.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test never opened the gate");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
