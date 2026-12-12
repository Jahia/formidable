package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.Configs;
import org.jahia.modules.formidable.quarantine.state.Backoff;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The configuration of the run reaches its back-off and the time limit of a check; a value it cannot use falls back to
 * the defaults.
 */
class RunSettingsTest {

    @Test
    void theFactorOfTheConfigurationReachesTheBackoff() {
        RunSettings settings = RunSettings.of(Configs.of(RunConfig.class,
                Map.of("backoffInitialSeconds", 10L, "backoffFactor", 3.0, "backoffCapSeconds", 600L)));

        assertEquals(Duration.ofSeconds(10), settings.backoff().delay(1));
        assertEquals(Duration.ofSeconds(30), settings.backoff().delay(2));
        assertEquals(Duration.ofSeconds(90), settings.backoff().delay(3));
    }

    @Test
    void theDefaultsOfTheConfigurationAreTheDefaultBackoff() {
        RunSettings settings = RunSettings.of(Configs.of(RunConfig.class, Map.of()));

        assertEquals(Backoff.DEFAULT.factor(), settings.backoff().factor());
        assertEquals(Backoff.DEFAULT.delay(3), settings.backoff().delay(3));
        assertEquals(Backoff.DEFAULT.maxAttempts(), settings.backoff().maxAttempts());
    }

    @Test
    void aFactorBelowOneFallsBackToTheDefaultBackoff() {
        RunSettings settings = RunSettings.of(Configs.of(RunConfig.class, Map.of("backoffFactor", 0.5)));

        assertSame(Backoff.DEFAULT, settings.backoff());
    }

    @Test
    void theTimeLimitOfACheckComesFromTheConfiguration() {
        assertEquals(RunSettings.DEFAULT_CHECK_TIMEOUT,
                RunSettings.of(Configs.of(RunConfig.class, Map.of())).checkTimeout());
        assertEquals(Duration.ofSeconds(30),
                RunSettings.of(Configs.of(RunConfig.class, Map.of("checkTimeoutSeconds", 30L))).checkTimeout());
    }

    @Test
    void aTimeLimitThatIsNotPositiveFallsBackToTheDefault() {
        RunSettings settings = RunSettings.of(Configs.of(RunConfig.class, Map.of("checkTimeoutSeconds", 0L)));

        assertEquals(RunSettings.DEFAULT_CHECK_TIMEOUT, settings.checkTimeout());
    }

    @Test
    void aTimeLimitAboveHalfOfTheLeaseIsLoweredToIt() {
        // the run extends its lease before each call once half of it went by: a call never outlives the lease
        RunSettings settings = RunSettings.of(Configs.of(RunConfig.class,
                Map.of("checkTimeoutSeconds", 500L, "lockLeaseSeconds", 120L)));

        assertEquals(Duration.ofSeconds(60), settings.checkTimeout());
    }
}
