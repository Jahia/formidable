package org.jahia.modules.formidable.quarantine.ops;

import org.jahia.modules.formidable.quarantine.store.CheckStore;
import org.jahia.modules.formidable.quarantine.store.HeldQueries;
import org.jahia.modules.formidable.quarantine.store.HeldRecord;
import org.jahia.modules.formidable.quarantine.store.HeldStates;
import org.jahia.modules.formidable.quarantine.store.QuarantineSites;
import org.jahia.modules.formidable.quarantine.store.QuarantineStore;
import org.jahia.modules.formidable.quarantine.store.QuarantineStoreException;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;

/**
 * The retention of the quarantine tree of a site, an OSGi service: it purges each held submission in a final state,
 * {@code completed} or {@code rejected}, whose last change ({@link HeldRecord#changedAt()}) is older than the limit,
 * with its items, its values, its outcomes, its decision and its audit. A submission in any other state is never
 * purged, whatever its age: it still waits for the run or for a manager. It runs on its own schedule on the
 * processing server ({@code schedule.PurgeSchedule}), and a server administrator, or a spec, starts it through the
 * mutation {@code formidableQuarantine(siteKey) { purge }} of the GraphQL API.
 *
 * <p>The limit of a site is the platform setting {@code retentionDays}, or the setting of the site when it is lower: a
 * site can shorten the retention of its finished submissions, and never lengthen it.</p>
 */
@Component(service = QuarantineRetention.class, configurationPid = QuarantineRetention.PID, immediate = true)
@Designate(ocd = RetentionConfig.class)
public class QuarantineRetention {

    private static final Logger log = LoggerFactory.getLogger(QuarantineRetention.class);

    /** The PID of the configuration of the retention. */
    public static final String PID = "org.jahia.modules.formidable.quarantine.retention";
    static final int DEFAULT_RETENTION_DAYS = 30;
    /** The scheduled purge runs once a day. */
    static final long DEFAULT_PERIOD_SECONDS = 86_400;
    /** How far the clock of the server that took a submission in may run ahead of the server that finished it. */
    static final Duration CLOCK_MARGIN = Duration.ofDays(1);
    /** The most finished submissions that a purge reads at once. */
    static final int PAGE_SIZE = 500;

    /** Whose limit a pass applied. */
    public enum Limit {
        /** The setting of the platform: the site sets none, a higher one, or a negative one. */
        PLATFORM,
        /** The setting of the platform, because the settings of the site could not be read: the failure is logged. */
        PLATFORM_UNREAD,
        /** The lower setting of the site. */
        SITE,
        /** The limit given for the pass alone ({@code olderThanDays}). */
        CALL
    }

    /** A limit in days, and whose it is. */
    public record LimitOfSite(int days, Limit limit) {
    }

    /**
     * What a pass purged, and what it could not purge, under which limit; and the forms whose finished submissions
     * could not be read, which the pass skipped.
     */
    public record Report(int retentionDays, Limit limit, List<String> purged, List<String> failed,
                         List<String> unreadForms) {
        public Report {
            purged = List.copyOf(purged);
            failed = List.copyOf(failed);
            unreadForms = List.copyOf(unreadForms);
        }
    }

    private final Clock clock;
    private volatile int retentionDays = DEFAULT_RETENTION_DAYS;
    /** {@link #PAGE_SIZE}; a unit test lowers it. */
    int pageSize = PAGE_SIZE;
    private QuarantineStore store;
    private CheckStore checkStore;
    private HeldQueries queries;
    private QuarantineSites sites;

    public QuarantineRetention() {
        this(Clock.systemUTC());
    }

    QuarantineRetention(Clock clock) {
        this.clock = clock;
    }

    @Reference
    public void setStore(QuarantineStore store) {
        this.store = store;
    }

    @Reference
    public void setCheckStore(CheckStore checkStore) {
        this.checkStore = checkStore;
    }

    /** The query of the finished submissions, so that a purge reads no submission that it cannot purge. */
    @Reference
    public void setQueries(HeldQueries queries) {
        this.queries = queries;
    }

    @Reference
    public void setSites(QuarantineSites sites) {
        this.sites = sites;
    }

    @Activate
    @Modified
    public void configure(RetentionConfig config) {
        int days = config.retentionDays();
        if (days < 0) {
            log.warn("retentionDays={} is negative: the retention keeps {} days", days, DEFAULT_RETENTION_DAYS);
            days = DEFAULT_RETENTION_DAYS;
        }
        retentionDays = days;
        log.info("Retention of the quarantine configured: retentionDays={}", retentionDays);
    }

    /** @return the number of days the retention keeps a finished held submission, the setting of the platform */
    public int retentionDays() {
        return retentionDays;
    }

    /** @return the days of the limit of the site, as {@link #limitOf} decides it */
    public int retentionDaysOf(String siteKey) {
        return limitOf(siteKey).days();
    }

    /**
     * The limit of the site: the setting of the site when it is lower than the setting of the platform, else the
     * setting of the platform. A negative setting of the site is ignored, and so is a site that cannot be read, which
     * is logged: the retention then keeps the longer limit of the platform, and reports {@link Limit#PLATFORM_UNREAD}.
     */
    public LimitOfSite limitOf(String siteKey) {
        int platform = retentionDays;
        OptionalLong site;
        try {
            site = sites.retentionDays(siteKey);
        } catch (QuarantineStoreException e) {
            if (log.isWarnEnabled()) {
                log.warn("The retention of site {} cannot be read, the platform setting of {} days applies: {}",
                        siteKey, platform, e.getMessage());
            }
            return new LimitOfSite(platform, Limit.PLATFORM_UNREAD);
        }
        if (site.isPresent() && site.getAsLong() >= 0 && site.getAsLong() < platform) {
            return new LimitOfSite((int) site.getAsLong(), Limit.SITE);
        }
        return new LimitOfSite(platform, Limit.PLATFORM);
    }

    /**
     * Purges the completed and rejected held submissions of the site whose last change is older than the limit. A
     * submission that cannot be purged is reported, and the pass goes on; so is a form whose finished submissions
     * cannot be read.
     *
     * @param olderThanDays the limit for this pass, in place of {@code retentionDays}; {@code null} keeps the limit of
     *                      the site ({@link #retentionDaysOf})
     */
    public synchronized Report purge(String siteKey, Integer olderThanDays) throws QuarantineStoreException {
        long started = System.nanoTime();
        LimitOfSite applied = olderThanDays != null ? new LimitOfSite(olderThanDays, Limit.CALL) : limitOf(siteKey);
        int days = applied.days();
        Instant limit = clock.instant().minus(Duration.ofDays(days));
        List<String> purged = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<String> unreadForms = new ArrayList<>();
        for (String form : checkStore.forms(siteKey)) {
            try {
                purgeForm(siteKey, form, limit, purged, failed);
            } catch (QuarantineStoreException e) {
                log.warn("Could not read the finished held submissions of form {} of site {}: {}", form, siteKey,
                        e.getMessage());
                unreadForms.add(form);
            }
        }
        if (log.isInfoEnabled()) {
            log.info("Retention of the quarantine of site {}: {} finished held submissions purged, older than {} days,"
                    + " in {} ms", siteKey, purged.size(), days, Duration.ofNanos(System.nanoTime() - started).toMillis());
        }
        return new Report(days, applied.limit(), purged, failed, unreadForms);
    }

    /**
     * Purges the expired submissions of one form, page by page. A submission left in place, not expired or not
     * purged, moves the offset of the next page; a purged one leaves the result of the query.
     */
    private void purgeForm(String siteKey, String form, Instant limit, List<String> purged, List<String> failed)
            throws QuarantineStoreException {
        Set<String> seen = new HashSet<>();
        int kept = 0;
        List<HeldRecord> page;
        do {
            page = queries.finished(siteKey, form, limit.plus(CLOCK_MARGIN), kept, pageSize);
            for (HeldRecord held : page) {
                boolean gone = seen.add(held.path()) && isExpired(held, limit) && purgeOne(held.path(), purged, failed);
                if (!gone) {
                    kept++;
                }
            }
        } while (page.size() == pageSize);
    }

    /** A final state, {@code completed} or {@code rejected}, whose last change is older than the limit. */
    static boolean isExpired(HeldRecord held, Instant limit) {
        boolean finished = HeldStates.COMPLETED.equals(held.state()) || HeldStates.REJECTED.equals(held.state());
        return finished && held.changedAt() != null
                && held.changedAt().isBefore(limit);
    }

    /** @return whether the submission was purged */
    private boolean purgeOne(String path, List<String> purged, List<String> failed) {
        try {
            store.purge(path);
            purged.add(path);
            return true;
        } catch (QuarantineStoreException e) {
            log.warn("Could not purge the held submission at {}: {}", path, e.getMessage());
            failed.add(path);
            return false;
        }
    }
}
