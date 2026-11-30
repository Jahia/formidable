package org.jahia.modules.formidable.quarantine.digest;

import org.jahia.modules.formidable.quarantine.api.RunReport;

/** The review digest: after a pass of the run of a site, one e-mail when submissions of the pass entered review. */
@FunctionalInterface
public interface ReviewDigest {

    /** A digest that sends nothing, for a run that has none. */
    ReviewDigest NONE = report -> {
    };

    /**
     * Sends the digest of the pass, when at least one of its submissions entered review. It never throws for a
     * failure to read or to send: it logs it.
     *
     * @param report what the pass did, a pass that stopped on a lost lease or failed included
     */
    void afterRun(RunReport report);
}
