package org.jahia.modules.formidable.quarantine.run;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Runs each call of a check, a submit or a poll, on a thread of its own, and waits for it up to a time limit: a call
 * that never returns can no longer hold the run of a site, and its locks, for ever. A call past the limit is
 * interrupted and left behind; a check that ignores the interrupt keeps its thread until it returns. The threads are
 * bounded: when every one of them is still busy with a call left behind, a new call is refused at once, as a time-out.
 */
final class CheckCalls implements AutoCloseable {

    /** The most calls at once: the run makes one call at a time, so the rest are calls left behind. */
    static final int MAX_THREADS = 8;

    private final ExecutorService executor;

    CheckCalls() {
        this(MAX_THREADS);
    }

    CheckCalls(int maxThreads) {
        AtomicInteger count = new AtomicInteger();
        ThreadFactory threads = work -> {
            Thread thread = new Thread(work, "formidable-quarantine-check-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ThreadPoolExecutor(0, maxThreads, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), threads);
    }

    /**
     * @param work  the call of the check
     * @param limit how long to wait for it
     * @return what the call returned
     * @throws TimeoutException      when the call took longer than the limit, or no thread was free to make it
     * @throws RuntimeException      what the call threw
     * @throws CancellationException when the thread of the run was interrupted while it waited: the interrupt is kept
     */
    <T> T call(Supplier<T> work, Duration limit) throws TimeoutException {
        Future<T> future;
        try {
            future = executor.submit(work::get);
        } catch (RejectedExecutionException busy) {
            throw new TimeoutException("every thread of the checks is busy with a call that did not return");
        }
        try {
            return future.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw e;
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new CancellationException("the run was interrupted while it waited for a check");
        } catch (ExecutionException e) {
            throw unchecked(e.getCause());
        }
    }

    /** A check throws no checked exception: a cause that is not a runtime exception or an error is wrapped. */
    private static RuntimeException unchecked(Throwable cause) {
        if (cause instanceof Error error) {
            throw error;
        }
        if (cause instanceof RuntimeException runtime) {
            return runtime;
        }
        return new IllegalStateException(cause);
    }

    /** Interrupts the calls still running: the run stops. */
    @Override
    public void close() {
        executor.shutdownNow();
    }
}
