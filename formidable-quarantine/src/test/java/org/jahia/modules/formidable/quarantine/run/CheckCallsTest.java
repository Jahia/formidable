package org.jahia.modules.formidable.quarantine.run;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A call of a check runs on a thread of its own, and the run stops waiting for it after the time limit. */
class CheckCallsTest {

    private static final Duration LIMIT = Duration.ofMillis(200);
    private static final Duration BOUND = Duration.ofSeconds(10);

    private final CountDownLatch gate = new CountDownLatch(1);
    private final CheckCalls calls = new CheckCalls(1);

    @AfterEach
    void tearDown() {
        gate.countDown();
        calls.close();
    }

    /** A call that waits for the gate, and returns true when the run interrupted it first. */
    private boolean blocked() {
        try {
            return !gate.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    @Test
    void aCallWithinTheLimitReturnsItsAnswer() throws TimeoutException {
        assertEquals("PASS", calls.call(() -> "PASS", LIMIT));
    }

    @Test
    void aCallPastTheLimitIsInterruptedAndLeftBehind() {
        CountDownLatch interrupted = new CountDownLatch(1);

        assertTimeoutPreemptively(BOUND, () -> assertThrows(TimeoutException.class, () -> calls.call(() -> {
            if (blocked()) {
                interrupted.countDown();
            }
            return "late";
        }, LIMIT)));

        assertTimeoutPreemptively(BOUND, () -> assertTrue(interrupted.await(5, TimeUnit.SECONDS)));
    }

    @Test
    void aCallIsRefusedAtOnceWhileEveryThreadIsBusy() {
        CountDownLatch started = new CountDownLatch(1);
        Thread stuck = new Thread(() -> {
            try {
                calls.call(() -> {
                    started.countDown();
                    // ignores the interrupt, as a blocked socket read does
                    while (gate.getCount() > 0) {
                        blocked();
                    }
                    return "late";
                }, BOUND);
            } catch (TimeoutException e) {
                // the test opens the gate long before
            }
        });
        stuck.start();
        assertTimeoutPreemptively(BOUND, () -> assertTrue(started.await(5, TimeUnit.SECONDS)));

        TimeoutException busy = assertTimeoutPreemptively(BOUND,
                () -> assertThrows(TimeoutException.class, () -> calls.call(() -> "PASS", BOUND)));

        assertTrue(busy.getMessage().contains("busy"), busy.getMessage());
    }

    @Test
    void whatACallThrowsReachesTheRun() {
        IllegalStateException thrown = new IllegalStateException("down");

        assertSame(thrown, assertThrows(IllegalStateException.class, () -> calls.call(() -> {
            throw thrown;
        }, LIMIT)));
    }
}
