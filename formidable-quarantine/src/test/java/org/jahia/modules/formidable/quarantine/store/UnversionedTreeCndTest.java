package org.jahia.modules.formidable.quarantine.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The store writes the quarantine tree straight into live, and nothing publishes it. A type that extends
 * {@code jnt:content} gets {@code mix:versionable} through {@code jmix:basemetadata}, and the repository then creates a
 * version history for each new node. So each type of the tree takes {@code jmix:unversionedBasemetadata} instead. It
 * never names {@code nt:base}: the definitions checker of Jahia counts that added supertype as a major change and
 * cancels the deploy over the registered definitions.
 */
class UnversionedTreeCndTest {

    private static final Path CND = Path.of("src/main/resources/META-INF/definitions.cnd");
    private static final List<String> VERSIONED = List.of("jnt:content", "jmix:basemetadata", "mix:versionable",
            "mix:simpleVersionable", "nt:base");

    @ParameterizedTest
    @ValueSource(strings = {QuarantineTree.ROOT_TYPE, JcrRunLock.LOCK_TYPE, QuarantineTree.FORM_TYPE,
            QuarantineTree.DATE_FOLDER_TYPE, QuarantineTree.HELD_TYPE, QuarantineTree.VALUES_TYPE,
            QuarantineTree.SENSITIVE_VALUES_TYPE, QuarantineTree.ITEM_TYPE, QuarantineTree.RECORDS_TYPE,
            JcrCheckStore.ITEM_OUTCOMES_TYPE, JcrCheckStore.OUTCOME_TYPE, JcrCheckStore.DECISION_TYPE,
            JcrCheckStore.AUDIT_TYPE})
    void aTypeOfTheTreeIsNotVersionable(String type) throws IOException {
        List<String> supertypes = supertypesOf(type);

        assertTrue(supertypes.contains("jmix:unversionedBasemetadata"),
                type + " does not take jmix:unversionedBasemetadata: " + supertypes);
        assertTrue(supertypes.contains("jmix:nodenameInfo"), type + " lost jmix:nodenameInfo: " + supertypes);
        for (String versioned : VERSIONED) {
            assertFalse(supertypes.contains(versioned), type + " names " + versioned + ": " + supertypes);
        }
    }

    @Test
    void theRecordsAcceptARecordThatIsNotContent() throws IOException {
        List<String> lines = Files.readAllLines(CND);
        int header = headerIndex(lines, QuarantineTree.RECORDS_TYPE);

        assertEquals(" + * (nt:base)", lines.get(header + 2));
    }

    private static List<String> supertypesOf(String type) throws IOException {
        List<String> lines = Files.readAllLines(CND);
        String header = lines.get(headerIndex(lines, type));
        int arrow = header.indexOf('>');
        assertTrue(arrow > 0, type + " declares no supertype: " + header);
        return Arrays.stream(header.substring(arrow + 1).split(",")).map(String::trim).toList();
    }

    private static int headerIndex(List<String> lines, String type) {
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).startsWith("[" + type + "]")) {
                return index;
            }
        }
        throw new AssertionError("no type " + type + " in " + CND);
    }
}
