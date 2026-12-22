package org.jahia.modules.formidable.engine.api;

/**
 * The service that holds a submission with its uploads until they are qualified. An extension module registers it
 * as an OSGi service; the engine ships none.
 *
 * <p>On a form that holds its uploads in quarantine ({@code fmdbmix:quarantine}), the pipeline hands the uploads to
 * no action of the request. It calls {@link #admit} before the first action of the request runs, and {@link #hold}
 * once they ran, with the values and the uploads. Without a registered hold, the pipeline refuses a submission that
 * carries an upload. A submission with no upload is not held: its actions after release run in the request.</p>
 *
 * <p>A hold takes on what the engine cannot enforce. Until a file is qualified, it keeps the bytes where no reader,
 * no parser and no action reaches them, and sends them nowhere but to the checks. It releases a submission through
 * {@link DeferredActions#run}, with the files it qualified.</p>
 *
 * <p>The engine binds one hold. When several are registered, the one with the highest service ranking holds.</p>
 */
public interface SubmissionHold {

    /**
     * Says whether this hold takes a submission of the form, before any action of the request runs: a refusal here
     * leaves nothing stored and nothing sent. The default takes every form. A hold that hands some forms to another
     * hold passes this call to that hold too, so a form that no hold takes is refused here and not in {@link #hold}.
     *
     * @throws SubmissionHoldException when no hold takes a submission of the form: the pipeline refuses it
     */
    default void admit(String formId) throws SubmissionHoldException {
        // every form: a hold that cannot refuse a form refuses it in hold() alone
    }

    /**
     * Stores the submission and returns: the request waits for this call, so no check runs here.
     *
     * @throws SubmissionHoldException when the submission could not be stored: the pipeline refuses it
     */
    void hold(HeldSubmission submission) throws SubmissionHoldException;
}
