package org.jahia.modules.formidable.quarantine.run;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    void aCallWithinTheLimitReturnsItsAnswer() throws Exception {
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

    /** Keeps the only thread of the checks busy with a call that ignores the interrupt, until the gate opens. */
    private void holdTheOnlyThread() {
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
            } catch (TimeoutException | RunStoppedException e) {
                // the test opens the gate long before
            }
        });
        stuck.start();
        assertTimeoutPreemptively(BOUND, () -> assertTrue(started.await(5, TimeUnit.SECONDS)));
    }

    @Test
    void aCallIsRefusedWhileEveryThreadIsBusy() {
        holdTheOnlyThread();

        // no call is made, so the run stops rather than charge the check an attempt
        RunStoppedException busy = assertTimeoutPreemptively(BOUND,
                () -> assertThrows(RunStoppedException.class, () -> calls.call(() -> "PASS", BOUND)));

        assertTrue(busy.getMessage().contains("busy"), busy.getMessage());
    }

    @Test
    void aCallMadeBeforeTheThreadOfTheLastCallIsBackWaitsForIt() throws Exception {
        // the run gets its answer, then the thread of the call takes a moment to wait for the next call
        try (CheckCalls slowToComeBack = new CheckCalls(1, () -> holdFor(Duration.ofMillis(200)))) {
            assertEquals("first", slowToComeBack.call(() -> "first", BOUND));

            assertEquals("second", assertTimeoutPreemptively(BOUND, () -> slowToComeBack.call(() -> "second", BOUND)));
        }
    }

    @Test
    void anInterruptOfARunThatWaitsForAThreadStopsItAndIsKept() throws InterruptedException {
        holdTheOnlyThread();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicReference<Boolean> keptInterrupt = new AtomicReference<>();
        Thread runThread = new Thread(() -> {
            try {
                calls.call(() -> "PASS", BOUND);
            } catch (Exception e) {
                thrown.set(e);
            }
            keptInterrupt.set(Thread.currentThread().isInterrupted());
        });
        runThread.start();
        // the run parks in its wait for a thread
        assertTimeoutPreemptively(BOUND, () -> {
            while (runThread.getState() != Thread.State.TIMED_WAITING) {
                Thread.onSpinWait();
            }
        });

        runThread.interrupt();
        runThread.join(BOUND.toMillis());

        assertTrue(thrown.get() instanceof RunStoppedException, String.valueOf(thrown.get()));
        assertTrue(thrown.get().getMessage().contains("interrupted"), thrown.get().getMessage());
        assertEquals(Boolean.TRUE, keptInterrupt.get());
    }

    /** Holds the thread of a call for that long after its answer: a latch that nothing opens. */
    private static void holdFor(Duration duration) {
        try {
            assertFalse(new CountDownLatch(1).await(duration.toMillis(), TimeUnit.MILLISECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void noCallIsMadeOnceTheModuleStops() {
        calls.close();

        // at once, and not after the wait for a thread that comes back
        RunStoppedException stopped = assertTimeoutPreemptively(CheckCalls.HANDOVER.dividedBy(2),
                () -> assertThrows(RunStoppedException.class, () -> calls.call(() -> "PASS", LIMIT)));

        assertTrue(stopped.getMessage().contains("module"), stopped.getMessage());
    }

    @Test
    void anInterruptOfTheRunStopsItAndIsKept() throws InterruptedException {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicReference<Boolean> keptInterrupt = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1);
        Thread runThread = new Thread(() -> {
            try {
                calls.call(() -> {
                    started.countDown();
                    return blocked();
                }, BOUND);
            } catch (Exception e) {
                thrown.set(e);
            }
            keptInterrupt.set(Thread.currentThread().isInterrupted());
        });
        runThread.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));

        runThread.interrupt();
        runThread.join(BOUND.toMillis());

        assertTrue(thrown.get() instanceof RunStoppedException, String.valueOf(thrown.get()));
        assertEquals(Boolean.TRUE, keptInterrupt.get());
    }

    @Test
    void aCallHasTheContextClassLoaderOfTheRun() throws Exception {
        // the thread of the call starts first, with another loader, as a thread that an earlier run started
        calls.call(() -> "warm", BOUND);
        Thread thread = Thread.currentThread();
        ClassLoader own = thread.getContextClassLoader();
        try (URLClassLoader ofTheRun = new URLClassLoader(new URL[0], own)) {
            thread.setContextClassLoader(ofTheRun);

            assertSame(ofTheRun, calls.call(() -> Thread.currentThread().getContextClassLoader(), BOUND));
        } finally {
            thread.setContextClassLoader(own);
        }
    }

    @Test
    void aCallInheritsNoThreadLocalOfTheThreadThatStartedItsThread() throws Exception {
        InheritableThreadLocal<String> ofTheRequest = new InheritableThreadLocal<>();
        ofTheRequest.set("the user of a request");
        try {
            assertNull(calls.call(ofTheRequest::get, BOUND));
        } finally {
            ofTheRequest.remove();
        }
    }

    @Test
    void whatACallThrowsReachesTheRun() {
        IllegalStateException thrown = new IllegalStateException("down");

        assertSame(thrown, assertThrows(IllegalStateException.class, () -> calls.call(() -> {
            throw thrown;
        }, LIMIT)));
    }
}
