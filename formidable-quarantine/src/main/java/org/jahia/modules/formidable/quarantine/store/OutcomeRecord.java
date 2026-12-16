package org.jahia.modules.formidable.quarantine.store;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * The last outcome of one check for one item, as {@link CheckStore} writes it under {@code checks/<item>/<check>}.
 * It holds no byte and no value.
 *
 * @param itemName  the name of the item, {@code item0} for the first file
 * @param checkName the name of the check node of the "Checks" list
 * @param sha256    the SHA-256 of the bytes the outcome was given for
 * @param outcome   one of {@link #OUTCOMES}
 * @param reason    the reason code of the check, or {@code null}
 * @param retryable for {@link #FAILED}: true when a later attempt may succeed
 * @param ticket    the ticket to poll, or {@code null}
 * @param attempts  the count of retryable failures since the last result
 * @param at        when the outcome was recorded
 * @param detail    the short text of the check's answer, as {@link #detailOf} keeps it, or {@code null}
 */
public record OutcomeRecord(String itemName, String checkName, String sha256, String outcome, String reason,
                            boolean retryable, String ticket, int attempts, Instant at, String detail) {

    public static final String PASS = "PASS";
    public static final String FAIL = "FAIL";
    public static final String INCONCLUSIVE = "INCONCLUSIVE";
    public static final String PENDING = "PENDING";
    public static final String FAILED = "FAILED";

    /** The values of {@code outcome}, as the CND constrains them. */
    public static final List<String> OUTCOMES = List.of(PASS, FAIL, INCONCLUSIVE, PENDING, FAILED);

    /** The most characters of a detail that the store keeps. */
    public static final int DETAIL_MAX_LENGTH = 500;

    public OutcomeRecord {
        Objects.requireNonNull(itemName, "itemName");
        Objects.requireNonNull(checkName, "checkName");
        Objects.requireNonNull(sha256, "sha256");
        if (!OUTCOMES.contains(outcome)) {
            throw new IllegalArgumentException("Not an outcome: " + outcome);
        }
        detail = detailOf(detail);
    }

    /** An outcome with no detail. */
    public OutcomeRecord(String itemName, String checkName, String sha256, String outcome, String reason,
                         boolean retryable, String ticket, int attempts, Instant at) {
        this(itemName, checkName, sha256, outcome, reason, retryable, ticket, attempts, at, null);
    }

    /**
     * The detail as the store keeps it: each run of white space, control or bidi characters becomes one space, the text
     * is trimmed and cut to {@link #DETAIL_MAX_LENGTH} characters, never inside a surrogate pair.
     *
     * @return the kept text, or {@code null} for a null or blank detail
     */
    public static String detailOf(String detail) {
        if (detail == null) {
            return null;
        }
        StringBuilder kept = new StringBuilder(Math.min(detail.length(), DETAIL_MAX_LENGTH + 1));
        boolean space = false;
        for (int index = 0; index < detail.length() && kept.length() <= DETAIL_MAX_LENGTH; index++) {
            char c = detail.charAt(index);
            if (Character.isWhitespace(c) || Character.isISOControl(c) || isBidiControl(c)) {
                space = !kept.isEmpty();
                continue;
            }
            if (space) {
                kept.append(' ');
                space = false;
            }
            kept.append(c);
        }
        if (kept.length() > DETAIL_MAX_LENGTH) {
            kept.setLength(Character.isHighSurrogate(kept.charAt(DETAIL_MAX_LENGTH - 1)) ? DETAIL_MAX_LENGTH - 1
                    : DETAIL_MAX_LENGTH);
        }
        String text = kept.toString().strip();
        return text.isEmpty() ? null : text;
    }

    private static boolean isBidiControl(char c) {
        return c == '؜' || c == '‎' || c == '‏' || (c >= '‪' && c <= '‮')
                || (c >= '⁦' && c <= '⁩');
    }
}
