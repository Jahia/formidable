package org.jahia.modules.formidable.quarantine.graphql;

import org.jahia.modules.formidable.quarantine.chain.CheckTrace;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GqlCheckStatusTest {

    @Test
    void eachStatusOfTheTraceHasItsNameInTheApi() {
        assertEquals(Arrays.stream(CheckTrace.Status.values()).map(Enum::name).toList(),
                Arrays.stream(CheckTrace.Status.values()).map(GqlCheckStatus::of).map(Enum::name).toList());
        assertEquals(CheckTrace.Status.values().length, GqlCheckStatus.values().length);
    }

    @Test
    void aCheckWithNoOutcomeIsNeverRecorded() {
        assertThrows(IllegalArgumentException.class,
                () -> new GqlCheckOutcome("virusScan", null, GqlCheckStatus.RECORDED));
    }
}
