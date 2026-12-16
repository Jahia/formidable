package org.jahia.modules.formidable.quarantine.api;

import java.util.Objects;

/**
 * What a check answers for one file: still {@link Pending}, a {@link Result}, or {@link Failed}.
 */
public sealed interface Outcome permits Outcome.Pending, Outcome.Result, Outcome.Failed {

    /** The verdict of a check on a file. */
    enum Verdict {
        PASS,
        FAIL,
        INCONCLUSIVE
    }

    /** The engine has not answered yet: the ticket is polled later. */
    Pending PENDING = new Pending();

    /**
     * @param detail the check's own short result, or null; stored and shown to managers, so never submitted data (see
     *               {@link Result#detail()})
     * @return the result {@code PASS} with the reason code and the detail given
     */
    static Result pass(String reasonCode, String detail) {
        return new Result(Verdict.PASS, reasonCode, detail);
    }

    /**
     * @param detail the check's own short result, or null; stored and shown to managers, so never submitted data (see
     *               {@link Result#detail()})
     * @return the result {@code FAIL} with the reason code and the detail given
     */
    static Result fail(String reasonCode, String detail) {
        return new Result(Verdict.FAIL, reasonCode, detail);
    }

    /**
     * @param detail the check's own short result, or null; stored and shown to managers, so never submitted data (see
     *               {@link Result#detail()})
     * @return the result {@code INCONCLUSIVE} with the reason code and the detail given
     */
    static Result inconclusive(String reasonCode, String detail) {
        return new Result(Verdict.INCONCLUSIVE, reasonCode, detail);
    }

    /** The engine has not answered yet. */
    record Pending() implements Outcome {
    }

    /**
     * The answer of the engine.
     *
     * @param verdict    the verdict
     * @param reasonCode a short code that names the reason, such as {@code stub.marker}; never a value of the file
     * @param detail     the check's own short result, such as the name of a malware family, or null. Since 1.1.0 the
     *                   module stores it with the last outcome of the check and shows it, as plain text, to every
     *                   manager of the site. It keeps it after the release, until the retention purges the held
     *                   submission. It stores at most 500 characters, with each run of white space, control or bidi
     *                   characters made one space, and drops a blank text. So it must hold no submitted data: no
     *                   value of the form, no file name and no file content
     */
    record Result(Verdict verdict, String reasonCode, String detail) implements Outcome {
        public Result {
            Objects.requireNonNull(verdict, "verdict");
            Objects.requireNonNull(reasonCode, "reasonCode");
        }
    }

    /**
     * The check could not answer.
     *
     * @param retryable true when a later attempt may succeed, such as an engine that is down
     * @param reason    a short code that names the reason
     */
    record Failed(boolean retryable, String reason) implements Outcome {
        public Failed {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
