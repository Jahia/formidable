package org.jahia.modules.formidable.quarantine.api;

import org.osgi.annotation.versioning.ConsumerType;

/**
 * A check of the quarantine: the service behind one node type of the "Checks" list of a form. The wiring registers
 * each implementation as an OSGi service and matches it to the check nodes by {@link #getNodeType()}.
 * <p>
 * An implementation never sees a node of the repository: the wiring reads the check node into {@link CheckSettings}.
 * <p>
 * The rules of a call, which the run of a site depends on:
 * <ul>
 *   <li><b>Time limit.</b> The run calls {@link #submit} and {@link #poll} on a thread of its own, and waits for each
 *   call up to {@code checkTimeoutSeconds} of the run (two minutes by default). A call past the limit counts as a
 *   retryable failure, {@code check.timeout}: the run interrupts the thread and moves on, and tries the file again
 *   after the back-off, unless the setting {@code onUnavailable} of the check rejects it at once, as on any other
 *   failure. Set the connect and read time-outs of the client below that limit, so that a slow service answers
 *   {@link Outcome.Failed} rather than leaving a thread behind: the threads are few and shared by every site, and
 *   while all of them wait for calls left behind, the run of each site stops before its next call. The thread has
 *   the context class loader of the run, and no Jahia session or user of its own.</li>
 *   <li><b>Rate limit.</b> When the service refuses for a rate limit, such as HTTP 429, or is down, answer
 *   {@code new Outcome.Failed(true, reason)} at once. Do not wait or retry inside the call: the back-off of the run
 *   spaces the attempts.</li>
 *   <li><b>Ticket.</b> A service that takes time to judge a file answers {@link Submitted#ticket} once the upload is
 *   done, and {@link #poll} reads the verdict later; the run keeps the ticket between its passes. Never wait for the
 *   verdict inside {@link #submit}. A {@code submit} that times out leaves no ticket: the run submits the file
 *   again.</li>
 *   <li><b>No remote call in {@link #appliesTo}.</b> It runs on the thread of the run, with no time limit.</li>
 * </ul>
 */
@ConsumerType
public interface Qualifier {

    /** @return the node type of the checks this qualifier serves, such as {@code acme:sandboxCheck} */
    String getNodeType();

    /** @return what the check reads of a file: a {@link Scope#METADATA} check never receives a byte */
    Scope scope();

    /**
     * @return true when the check applies to the file, such as a PDF check to a PDF; the decision reads the metadata
     *         of the file, never its bytes
     */
    boolean appliesTo(QuarantinedFile file, CheckSettings settings);

    /**
     * Hands the file to the check.
     *
     * @return a ticket to poll, or an outcome at once
     */
    Submitted submit(QuarantinedFile file, CheckSettings settings);

    /**
     * @param ticket a ticket that {@link #submit} returned
     * @return {@link Outcome.Pending} while the engine works, then a result or a failure
     */
    Outcome poll(String ticket);
}
