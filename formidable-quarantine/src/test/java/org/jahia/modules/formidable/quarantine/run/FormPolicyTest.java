package org.jahia.modules.formidable.quarantine.run;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** The scan status that a policy adds to the values of the actions after release. */
class FormPolicyTest {

    private static final Map<String, List<String>> VALUES = Map.of("fullName", List.of("Ada"),
            "scanStatus", List.of("forged"));

    @Test
    void aPolicyWithNoScanStatusLeavesTheValuesAsTheyAre() {
        FormPolicy policy = new FormPolicy(OnFail.RELEASE_VALUES, "  ", "clean", "failed", false, false);

        assertNull(policy.scanStatusName());
        assertSame(VALUES, policy.withScanStatus(VALUES, false));
    }

    @Test
    void theScanStatusIsWrittenOverTheValueOfItsName() {
        FormPolicy policy = new FormPolicy(OnFail.RELEASE_VALUES, "scanStatus", "scanned-ok", "scan-failed", false,
                false);

        assertEquals(List.of("scanned-ok"), policy.withScanStatus(VALUES, true).get("scanStatus"));
        assertEquals(List.of("scan-failed"), policy.withScanStatus(VALUES, false).get("scanStatus"));
        assertEquals(List.of("Ada"), policy.withScanStatus(VALUES, false).get("fullName"));
    }

    @Test
    void aMissingOrBlankStatusTextTakesItsDefault() {
        // An action after release drops a blank value: a policy saved without its texts still adds a status.
        FormPolicy missing = new FormPolicy(OnFail.REJECT, "scanStatus", null, null, false, false);
        FormPolicy blank = new FormPolicy(OnFail.REJECT, "scanStatus", "", " ", false, false);

        for (FormPolicy policy : List.of(missing, blank)) {
            assertEquals(List.of(FormPolicy.DEFAULT_CLEAN), policy.withScanStatus(Map.of(), true).get("scanStatus"));
            assertEquals(List.of(FormPolicy.DEFAULT_FAILED), policy.withScanStatus(Map.of(), false).get("scanStatus"));
        }
    }

    @Test
    void aNameThatAnActionCannotWriteCountsAsNone() {
        for (String name : List.of("jcr:primaryType", "a/b", "foo[1]", "1status", "x:y", "a".repeat(65))) {
            FormPolicy policy = new FormPolicy(OnFail.RELEASE_VALUES, name, "clean", "failed", false, false);

            assertNull(policy.scanStatusName(), name);
            assertSame(VALUES, policy.withScanStatus(VALUES, true), name);
        }
        assertEquals("scan_Status-2", new FormPolicy(OnFail.REJECT, " scan_Status-2 ", null, null, false, false)
                .scanStatusName());
    }

    @Test
    void anUnknownOnFailFailsClosed() {
        assertEquals(OnFail.REJECT, OnFail.fromValue(null));
        assertEquals(OnFail.REJECT, OnFail.fromValue("rejectAll"));
        assertEquals(OnFail.RELEASE_VALUES, OnFail.fromValue("releaseValues"));
    }
}
