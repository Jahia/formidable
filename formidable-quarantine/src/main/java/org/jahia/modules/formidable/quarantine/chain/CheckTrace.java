package org.jahia.modules.formidable.quarantine.chain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jahia.modules.formidable.quarantine.api.Outcome;
import org.jahia.modules.formidable.quarantine.api.QuarantinedFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Why each check of the list has an outcome for one file, or has none, by the rules of {@link CheckChain}: what a
 * manager reads next to the outcomes. It decides nothing and calls no check but {@code appliesTo}.
 */
public final class CheckTrace {

    private static final Logger log = LoggerFactory.getLogger(CheckTrace.class);

    /** Where one check of the list stands for one file. */
    public enum Status {
        /** The check recorded an outcome for the file. */
        RECORDED,
        /** The check does not apply to the file: the chain never hands it the file. */
        NOT_APPLICABLE,
        /**
         * An earlier check has not passed the file: it refused it, still waits for an answer, or has no qualifier. The
         * chain hands this check nothing.
         */
        AFTER_STOP,
        /** Every earlier check passed the file, and the run calls no check of the submission any more. */
        NOT_RUN,
        /** Every earlier check passed the file, and the run has not called this check yet. */
        WAITING,
        /** No qualifier serves the node type of the check: the run stops the list at review. */
        NO_QUALIFIER,
        /** The qualifier failed to say whether the check applies to the file. */
        UNKNOWN
    }

    /**
     * @param checkName the name of the check node
     * @param status    where the check stands for the file
     */
    public record Traced(String checkName, Status status) {

        public Traced {
            Objects.requireNonNull(checkName, "checkName");
            Objects.requireNonNull(status, "status");
        }
    }

    private CheckTrace() {
    }

    /**
     * @param checks   the checks in the order of the list
     * @param file     the file, whose bytes no qualifier reads
     * @param recorded the outcomes recorded so far, keyed as {@link OutcomeKey#of} keys them
     * @param decided  true when the run calls no check of the submission any more: it is no longer held or checking
     * @return the status of each check, in the order of the list
     */
    public static List<Traced> of(List<ChainCheck> checks, QuarantinedFile file,
                                  Map<OutcomeKey, RecordedOutcome> recorded, boolean decided) {
        List<Traced> traced = new ArrayList<>(checks.size());
        boolean stopped = false;
        for (ChainCheck check : checks) {
            Status status = statusOf(check, file, recorded, stopped, decided);
            stopped |= stops(check, status, file, recorded);
            traced.add(new Traced(check.name(), status));
        }
        return traced;
    }

    private static Status statusOf(ChainCheck check, QuarantinedFile file, Map<OutcomeKey, RecordedOutcome> recorded,
                                   boolean stopped, boolean decided) {
        // an outcome counts whatever the settings or the qualifier say now: the detail shows it
        if (recorded.containsKey(OutcomeKey.of(file, check))) {
            return Status.RECORDED;
        }
        if (!check.isResolved()) {
            return Status.NO_QUALIFIER;
        }
        Boolean applies = applies(check, file);
        if (applies == null) {
            return Status.UNKNOWN;
        }
        if (!applies) {
            return Status.NOT_APPLICABLE;
        }
        if (stopped) {
            return Status.AFTER_STOP;
        }
        return decided ? Status.NOT_RUN : Status.WAITING;
    }

    /** True when the chain hands no later check the file: no qualifier, or an outcome other than a {@code PASS}. */
    private static boolean stops(ChainCheck check, Status status, QuarantinedFile file,
                                 Map<OutcomeKey, RecordedOutcome> recorded) {
        if (status == Status.NO_QUALIFIER) {
            return true;
        }
        if (status != Status.RECORDED) {
            return false;
        }
        return !(recorded.get(OutcomeKey.of(file, check)).outcome() instanceof Outcome.Result result
                && result.verdict() == Outcome.Verdict.PASS);
    }

    /** @return null when the qualifier, a service of another module, throws */
    @SuppressWarnings("java:S2447") // null is the third answer: the qualifier could not say
    private static Boolean applies(ChainCheck check, QuarantinedFile file) {
        try {
            return check.qualifier().appliesTo(file, check.settings());
        } catch (RuntimeException e) {
            // the class alone: the message of a qualifier of another module may quote the file
            if (log.isWarnEnabled()) {
                log.warn("The qualifier of check {} ({}) failed to say whether it applies: {}", check.name(),
                        check.qualifier().getNodeType(), e.getClass().getName());
            }
            return null;
        }
    }
}
