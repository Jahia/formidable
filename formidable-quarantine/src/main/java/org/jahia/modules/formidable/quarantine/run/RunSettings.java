package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.state.Backoff;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;

/**
 * The settings of the run, as read from {@link RunConfig}.
 *
 * @param allowInProcessFirst true to lift the refusal of an in-process check placed first
 * @param backoff             when the run tries a submission again, and after how many failures it gives up
 * @param checkTimeout        how long the run waits for one call of a check
 */
public record RunSettings(boolean allowInProcessFirst, Backoff backoff, Duration checkTimeout) {

    private static final Logger log = LoggerFactory.getLogger(RunSettings.class);

    /** How long the run waits for one call of a check by default. */
    public static final Duration DEFAULT_CHECK_TIMEOUT = Duration.ofMinutes(2);

    /** The defaults: the in-process refusal on, {@link Backoff#DEFAULT}, {@link #DEFAULT_CHECK_TIMEOUT}. */
    public static final RunSettings DEFAULT = new RunSettings(false, Backoff.DEFAULT);

    public RunSettings {
        Objects.requireNonNull(backoff, "backoff");
        if (checkTimeout == null || checkTimeout.isNegative() || checkTimeout.isZero()) {
            throw new IllegalArgumentException("The time limit of a check must be positive: " + checkTimeout);
        }
    }

    /** Settings with the default time limit of a check. */
    public RunSettings(boolean allowInProcessFirst, Backoff backoff) {
        this(allowInProcessFirst, backoff, DEFAULT_CHECK_TIMEOUT);
    }

    /**
     * @return the settings of the configuration; a back-off the configuration cannot build, such as a cap below the
     *         initial delay or a factor below 1, falls back to {@link Backoff#DEFAULT} with a warning
     */
    public static RunSettings of(RunConfig config) {
        Backoff backoff;
        try {
            backoff = new Backoff(Duration.ofSeconds(config.backoffInitialSeconds()), config.backoffFactor(),
                    Duration.ofSeconds(config.backoffCapSeconds()), config.maxAttempts());
        } catch (IllegalArgumentException e) {
            log.warn("The back-off of the run is not valid ({}): the defaults apply", e.getMessage());
            backoff = Backoff.DEFAULT;
        }
        return new RunSettings(config.allowInProcessFirst(), backoff, checkTimeoutOf(config));
    }

    /**
     * @return the time limit of a check: a value that is not positive falls back to {@link #DEFAULT_CHECK_TIMEOUT}, and
     *         one above half of the lease of the lock of the run is lowered to it, both with a warning, so that the run
     *         extends its lease before a call can outlive it
     */
    static Duration checkTimeoutOf(RunConfig config) {
        long seconds = config.checkTimeoutSeconds();
        Duration timeout = Duration.ofSeconds(seconds);
        if (seconds <= 0) {
            log.warn("checkTimeoutSeconds={} is not positive: the time limit of a check is {}", seconds,
                    DEFAULT_CHECK_TIMEOUT);
            timeout = DEFAULT_CHECK_TIMEOUT;
        }
        long leaseSeconds = config.lockLeaseSeconds();
        Duration lease = leaseSeconds > 0 ? Duration.ofSeconds(leaseSeconds) : QuarantineRun.DEFAULT_LEASE;
        Duration cap = lease.dividedBy(2);
        if (timeout.compareTo(cap) > 0) {
            log.warn("The time limit of a check, {}, is above half of the lease of the run: it is lowered to {}",
                    timeout, cap);
            timeout = cap;
        }
        return timeout;
    }
}
