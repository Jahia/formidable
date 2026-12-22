package org.jahia.modules.formidable.quarantine.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The identifier of a held submission names a node below the quarantine root of the site, and nothing else. */
class HeldIdsTest {

    private static final String ID = "6a1f0c3e-0000-4000-8000-000000000001/2026/11/19/"
            + "held-4b0c1d2e-3f40-4a51-8b62-7c83d94ea5f6";

    @Test
    void anIdentifierIsThePathBelowTheRootOfTheSite() {
        String path = "/sites/siteA/formidable-quarantine/" + ID;

        assertEquals(path, HeldIds.pathOf("siteA", ID));
        assertEquals(ID, HeldIds.idOf("siteA", path));
    }

    /** Keys that Jahia can accept for a site, as the run reads them: a dot, a quote, a space, more than 64 characters. */
    static Stream<String> keysThatJahiaAccepts() {
        return Stream.of("site.a", "o'site", "a".repeat(70), "a site", "café", "site\uD83D\uDE00");
    }

    /**
     * Strings that JCR does not read as one plain name: no name, a step of a path, a character that a name cannot
     * hold, a character that XML refuses, edge whitespace, braces.
     */
    static Stream<String> keysThatNameNoPlainNode() {
        return Stream.of("", ".", "..", "a/b", "a:b", "a[1]", "a]", "a|b", "a*",
                "a\nb", "a\r", "a\u0001", "\u0000", "a\uFFFE", "a\uD800", " a", "a ", "\ta", "{}siteB", "a{b", "a}b");
    }

    @ParameterizedTest
    @MethodSource("keysThatNameNoPlainNode")
    void aKeyThatJcrDoesNotReadAsOnePlainNameNamesNothing(String siteKey) {
        assertFalse(HeldIds.isNodeName(siteKey));
        assertNull(HeldIds.pathOf(siteKey, ID));
    }

    @ParameterizedTest
    @MethodSource("keysThatJahiaAccepts")
    void everyKeyThatNamesASiteNodeHasItsIdentifiers(String siteKey) {
        String path = "/sites/" + siteKey + "/formidable-quarantine/" + ID;

        assertEquals(path, HeldIds.pathOf(siteKey, ID));
        assertEquals(ID, HeldIds.idOf(siteKey, path));
    }

    @Test
    void anyOtherValueNamesNothing() {
        assertNull(HeldIds.pathOf("siteA", "../siteB/formidable-quarantine/" + ID));
        assertNull(HeldIds.pathOf("siteA", ID + "/item0"));
        assertNull(HeldIds.pathOf("siteA", ID.replace("/2026/", "/../")));
        assertNull(HeldIds.pathOf("siteA", "/" + ID));
        assertNull(HeldIds.pathOf("site/A", ID));
        assertNull(HeldIds.pathOf("..", ID));
        assertNull(HeldIds.pathOf("", ID));
        assertNull(HeldIds.pathOf(null, ID));
        assertNull(HeldIds.pathOf("siteA", null));
    }

    @Test
    void aPathOfAnotherSiteHasNoIdentifierInThisOne() {
        String path = "/sites/siteB/formidable-quarantine/" + ID;

        assertThrows(IllegalArgumentException.class, () -> HeldIds.idOf("siteA", path));
    }
}
