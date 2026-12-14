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

    @Test
    void aCallIsRefusedWhileEveryThreadIsBusy() {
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

        // no call is made, so the run stops rather than charge the check an attempt
        RunStoppedException busy = assertTimeoutPreemptively(BOUND,
                () -> assertThrows(RunStoppedException.class, () -> calls.call(() -> "PASS", BOUND)));

        assertTrue(busy.getMessage().contains("busy"), busy.getMessage());
    }

    @Test
    void aCallRightAfterAnotherIsNeverRefusedWhileItsThreadGoesBackToWait() {
        // the run gets an answer before the thread of the call is back on the queue
        assertTimeoutPreemptively(BOUND, () -> {
            for (int i = 0; i < 5_000; i++) {
                int answer = i;
                assertEquals(answer, calls.call(() -> answer, BOUND));
            }
        });
    }

    @Test
    void noCallIsMadeOnceTheModuleStops() {
        calls.close();

        RunStoppedException stopped = assertThrows(RunStoppedException.class, () -> calls.call(() -> "PASS", LIMIT));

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
