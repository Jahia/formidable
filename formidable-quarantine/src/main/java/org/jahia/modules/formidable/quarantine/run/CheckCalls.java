package org.jahia.modules.formidable.quarantine.run;

import java.time.Duration;
import java.util.concurrent.Callable;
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
 * bounded and shared by the runs of every site: a new call waits up to {@link #HANDOVER} for a thread that has handed
 * over the answer of its last call. When none comes back, every one of them is still busy with a call left behind: the
 * call is not made, and the pass of its site stops, as it does once the module stops or the run is interrupted. A call
 * runs with the context class loader of the run, and inherits no thread-local value of the thread that started its
 * thread.
 */
final class CheckCalls implements AutoCloseable {

    /** The most calls at once, for the runs of every site: each run makes one call at a time. */
    static final int MAX_THREADS = 8;

    /** How long a call waits for a thread that returned its answer but is not yet back on the queue. */
    static final Duration HANDOVER = Duration.ofSeconds(1);

    private final ExecutorService executor;

    CheckCalls() {
        this(MAX_THREADS);
    }

    CheckCalls(int maxThreads) {
        this(maxThreads, () -> {
        });
    }

    /** @param afterCall runs on the thread of a call once the run has its answer, before the thread waits again */
    CheckCalls(int maxThreads, Runnable afterCall) {
        AtomicInteger count = new AtomicInteger();
        ThreadFactory threads = work -> {
            Thread thread = new Thread(null, work, "formidable-quarantine-check-" + count.incrementAndGet(), 0, false);
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ThreadPoolExecutor(0, maxThreads, 60, TimeUnit.SECONDS, new SynchronousQueue<>(), threads,
                CheckCalls::waitForAThreadBackOnTheQueue) {
            @Override
            protected void afterExecute(Runnable call, Throwable thrown) {
                afterCall.run();
            }
        };
    }

    /**
     * A thread hands the answer of its call to the run before it is back on the queue, so a call made at once can find
     * no thread waiting although none is stuck: it waits a moment for one, and is refused when none comes back.
     */
    private static void waitForAThreadBackOnTheQueue(Runnable call, ThreadPoolExecutor executor) {
        try {
            if (!executor.isShutdown()
                    && executor.getQueue().offer(call, HANDOVER.toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new RejectedExecutionException("no thread of the checks is free");
    }

    /**
     * @param work  the call of the check
     * @param limit how long to wait for it
     * @return what the call returned
     * @throws TimeoutException    when the call took longer than the limit
     * @throws RunStoppedException when the call was not made, because no thread was free or the module stops, or when
     *                             the thread of the run was interrupted while it waited: the interrupt is kept
     * @throws RuntimeException    what the call threw
     */
    <T> T call(Supplier<T> work, Duration limit) throws TimeoutException, RunStoppedException {
        Future<T> future;
        try {
            future = executor.submit(withLoaderOfTheRun(work));
        } catch (RejectedExecutionException refused) {
            if (executor.isShutdown()) {
                throw new RunStoppedException("the checks stopped with the module");
            }
            throw new RunStoppedException(Thread.currentThread().isInterrupted()
                    ? "the run was interrupted while it waited for a thread of the checks"
                    : "every thread of the checks is busy with a call that did not return");
        }
        try {
            return future.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw e;
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new RunStoppedException("the run was interrupted while it waited for a check");
        } catch (ExecutionException e) {
            throw unchecked(e.getCause());
        }
    }

    /** The call, run with the context class loader of the thread of the run, as a call on that thread had. */
    private static <T> Callable<T> withLoaderOfTheRun(Supplier<T> work) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        return () -> {
            Thread thread = Thread.currentThread();
            ClassLoader own = thread.getContextClassLoader();
            thread.setContextClassLoader(loader);
            try {
                return work.get();
            } finally {
                thread.setContextClassLoader(own);
            }
        };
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
