package org.jahia.modules.formidable.quarantine.store;

import org.jahia.modules.formidable.quarantine.chain.ChainReason;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every reason that the run can write in a decision has a phrase on the manager screen: the screen shows a code it
 * does not know as the bare code. The reasons are read from the Java side by reflection (every {@link ChainReason}
 * and every string constant of {@link DecisionRecord}), so a new reason fails this test until the screen knows it.
 */
class ReviewReasonsPhrasedTest {

    private static final Path UTILS = Path.of("src/javascript/quarantine/quarantine.utils.ts");
    private static final Path LOCALES = Path.of("src/main/resources/javascript/locales");
    private static final List<String> LANGUAGES = List.of("de", "en", "es", "fr");
    private static final Pattern KNOWN_REASONS = Pattern.compile(
            "export const KNOWN_REASONS\\b[^=]*=\\s*new Set\\(\\[([^\\]]*)]\\)");
    private static final Pattern QUOTED = Pattern.compile("'([A-Z_]+)'");

    @Test
    void theScreenKnowsEveryReasonThatTheRunCanWrite() throws IOException, IllegalAccessException {
        Set<String> missing = new TreeSet<>(javaReasons());
        missing.removeAll(knownReasons());

        assertEquals(Set.of(), missing, "reasons with no phrase on the screen: add them to KNOWN_REASONS in " + UTILS);
    }

    @Test
    void eachLocaleHasAPhraseForEachReasonThatTheScreenKnows() throws IOException {
        for (String language : LANGUAGES) {
            JSONObject phrases = new JSONObject(Files.readString(LOCALES.resolve(language + ".json"),
                    StandardCharsets.UTF_8)).getJSONObject("quarantine").getJSONObject("reason");
            List<String> missing = new ArrayList<>();
            for (String reason : knownReasons()) {
                if (phrases.optString(reason, "").isBlank()) {
                    missing.add(reason);
                }
            }
            assertEquals(List.of(), missing, "reasons with no phrase in " + language + ".json");
        }
    }

    private static Set<String> javaReasons() throws IllegalAccessException {
        Set<String> reasons = new LinkedHashSet<>();
        Arrays.stream(ChainReason.values()).map(Enum::name).forEach(reasons::add);
        for (Field field : DecisionRecord.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                reasons.add((String) field.get(null));
            }
        }
        // a sanity floor: the chain and the store both bring reasons
        assertTrue(reasons.contains(ChainReason.CHECK_FAILED.name()) && reasons.contains(DecisionRecord.FORM_GONE),
                "reasons read from Java: " + reasons);
        return reasons;
    }

    private static Set<String> knownReasons() throws IOException {
        Matcher set = KNOWN_REASONS.matcher(Files.readString(UTILS, StandardCharsets.UTF_8));
        assertTrue(set.find(), "no KNOWN_REASONS set found in " + UTILS);
        Set<String> known = new LinkedHashSet<>();
        Matcher quoted = QUOTED.matcher(set.group(1));
        while (quoted.find()) {
            known.add(quoted.group(1));
        }
        assertFalse(known.isEmpty(), "KNOWN_REASONS of " + UTILS + " read as empty");
        return known;
    }
}
