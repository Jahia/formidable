package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.api.CheckSettings;
import org.jahia.modules.formidable.quarantine.api.Outcome;
import org.jahia.modules.formidable.quarantine.api.QuarantinedFile;
import org.jahia.modules.formidable.quarantine.api.Qualifier;
import org.jahia.modules.formidable.quarantine.api.Scope;
import org.jahia.modules.formidable.quarantine.api.Submitted;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * A test double of a check whose service never answers: each submit, or each poll when it hands out a ticket, waits
 * until the test opens the gate. It ignores the interrupt of the run, as a blocked socket read does, so its call is
 * left behind. A submit whose file holds one of the texts {@link #answersAtOnce} passes at once instead.
 */
final class HangingQualifier implements Qualifier {

    static final String TYPE = "test:hangingCheck";
    private static final Duration GATE_LIMIT = Duration.ofSeconds(30);

    private final CountDownLatch gate = new CountDownLatch(1);
    private final CountDownLatch leftBehind = new CountDownLatch(1);
    private final CountDownLatch lateOpenRefused = new CountDownLatch(1);
    private final AtomicInteger submits = new AtomicInteger();
    private final AtomicInteger polls = new AtomicInteger();
    private final Set<String> answersAtOnce = new HashSet<>();
    private final boolean hangOnPoll;

    /** @param hangOnPoll false: the submit hangs; true: the submit answers a ticket at once, and the poll hangs */
    HangingQualifier(boolean hangOnPoll) {
        this.hangOnPoll = hangOnPoll;
    }

    /** A submit of a file that holds this text passes at once. */
    HangingQualifier answersAtOnce(String text) {
        answersAtOnce.add(text);
        return this;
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
        if (answersAtOnce.contains(textOf(file))) {
            return Submitted.answered(Outcome.pass("stub.fast", "PASS"));
        }
        hang();
        try (InputStream late = file.open()) {
            late.transferTo(OutputStream.nullOutputStream());
        } catch (IOException e) {
            lateOpenRefused.countDown();
        }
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

    /** @return true when the run interrupted a call that went on waiting, within the time given */
    boolean leftBehind(Duration within) throws InterruptedException {
        return leftBehind.await(within.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** @return true when a submit left behind could not open the bytes of its file once the gate opened */
    boolean lateOpenRefused(Duration within) throws InterruptedException {
        return lateOpenRefused.await(within.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** Lets every call that hangs return: the end of the test. */
    void open() {
        gate.countDown();
    }

    private static String textOf(QuarantinedFile file) {
        try (InputStream in = file.open()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    /** Waits for the gate and goes on waiting through an interrupt, which it keeps for the end of the call. */
    private void hang() {
        long deadline = System.nanoTime() + GATE_LIMIT.toNanos();
        boolean interrupted = false;
        while (gate.getCount() > 0) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("the test never opened the gate");
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            if (Thread.interrupted()) {
                interrupted = true;
                leftBehind.countDown();
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
