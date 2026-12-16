package org.jahia.modules.formidable.quarantine.run;

import org.jahia.modules.formidable.quarantine.api.Outcome;
import org.jahia.modules.formidable.quarantine.chain.RecordedOutcome;
import org.jahia.modules.formidable.quarantine.store.OutcomeRecord;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The detail of a check's answer is written with its outcome and read back, an outcome of an earlier build has none,
 * and the store keeps at most {@link OutcomeRecord#DETAIL_MAX_LENGTH} characters of it.
 */
class OutcomeCodecTest {

    private static final String SHA256 = "f7c11b5f5115eb9d0f4f8619af8870daf212b37948739f8534e4088a078e7ffd";
    private static final Instant AT = Instant.parse("2026-12-16T10:00:00Z");
    private static final String BELL = Character.toString(0x07);
    private static final String RIGHT_TO_LEFT_OVERRIDE = Character.toString(0x202E);
    private static final String LEFT_TO_RIGHT_ISOLATE = Character.toString(0x2066);
    private static final String GRINNING_FACE = Character.toString(0x1F600);

    private static OutcomeRecord encode(Outcome outcome) {
        return OutcomeCodec.encode("item0", "remoteCheck", SHA256, new RecordedOutcome(outcome, null, 0), AT);
    }

    @Test
    void theDetailOfAnAnswerIsWrittenAndReadBack() {
        for (Outcome.Result result : new Outcome.Result[]{Outcome.pass("scan.clean", "no threat found"),
                Outcome.fail("scan.malware", "malware family X"),
                Outcome.inconclusive("scan.timeout", "the sandbox gave up")}) {
            OutcomeRecord stored = encode(result);

            assertEquals(result.detail(), stored.detail(), result.verdict().name());
            assertEquals(result, OutcomeCodec.decode(stored).outcome(), result.verdict().name());
        }
    }

    @Test
    void anOutcomeOfAnEarlierBuildIsReadWithNoDetail() {
        OutcomeRecord earlier = new OutcomeRecord("item0", "remoteCheck", SHA256, OutcomeRecord.FAIL, "scan.malware",
                false, null, 0, AT);

        assertEquals(Outcome.fail("scan.malware", null), OutcomeCodec.decode(earlier).outcome());
    }

    @Test
    void aBlankDetailIsNotWritten() {
        assertNull(encode(Outcome.pass("scan.clean", " \t ")).detail());
        assertNull(encode(Outcome.pass("scan.clean", null)).detail());
    }

    @Test
    void aLongDetailIsCutAtTheCapNeverInsideASurrogatePair() {
        String longer = "a".repeat(OutcomeRecord.DETAIL_MAX_LENGTH + 100);
        assertEquals("a".repeat(OutcomeRecord.DETAIL_MAX_LENGTH),
                encode(Outcome.fail("scan.malware", longer)).detail());

        // a character outside the BMP across the cap is dropped whole, so the text stays valid
        String across = "a".repeat(OutcomeRecord.DETAIL_MAX_LENGTH - 1) + GRINNING_FACE;
        assertEquals("a".repeat(OutcomeRecord.DETAIL_MAX_LENGTH - 1),
                encode(Outcome.fail("scan.malware", across)).detail());
    }

    @Test
    void controlAndBidiCharactersBecomeOneSpace() {
        String detail = "malware\r\n family" + RIGHT_TO_LEFT_OVERRIDE + " X" + BELL + LEFT_TO_RIGHT_ISOLATE + "found\n";
        assertEquals("malware family X found", encode(Outcome.fail("scan.malware", detail)).detail());
    }
}
