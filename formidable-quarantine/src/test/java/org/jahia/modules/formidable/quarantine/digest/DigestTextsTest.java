package org.jahia.modules.formidable.quarantine.digest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The texts of the digest come from the bundle of the module, in the language of the site, else in English. */
class DigestTextsTest {

    private static final List<String> KEYS = List.of(DigestMail.SUBJECT_MANY, DigestMail.SUBJECT_ONE, DigestMail.INTRO,
            DigestMail.INTRO_ONE, DigestMail.FORM, DigestMail.RECEIVED, DigestMail.REASON, DigestMail.MORE,
            DigestMail.MORE_ONE, DigestMail.LINK, DigestMail.FOOTER);
    private static final Locale SPANISH = Locale.forLanguageTag("es");
    private static final List<Locale> TRANSLATED = List.of(Locale.FRENCH, Locale.GERMAN, SPANISH);

    private final DigestTexts texts = DigestTexts.ofTheModule();
    private Locale jvmLocale;

    /** A JVM in French: a lookup that falls back to the locale of the JVM answers French, not English. */
    @BeforeEach
    void setUp() {
        jvmLocale = Locale.getDefault();
        Locale.setDefault(Locale.FRENCH);
    }

    @AfterEach
    void tearDown() {
        Locale.setDefault(jvmLocale);
    }

    @Test
    void everyTextIsWrittenInEnglishAndTranslatedInFrenchGermanAndSpanish() {
        for (String key : KEYS) {
            String english = texts.text(key, Locale.ENGLISH);
            assertNotEquals(key, english, key);
            for (Locale language : TRANSLATED) {
                String translated = texts.text(key, language);
                assertNotEquals(key, translated, key + " " + language);
                assertNotEquals(english, translated, key + " is not translated in " + language);
            }
        }
    }

    @Test
    void theSubjectKeepsItsPlaceholdersInEachLanguage() {
        for (Locale language : List.of(Locale.ENGLISH, Locale.FRENCH, Locale.GERMAN, SPANISH)) {
            String subject = texts.text(DigestMail.SUBJECT_MANY, language);
            assertTrue(subject.contains("{site}") && subject.contains("{count}"), subject);
            String one = texts.text(DigestMail.SUBJECT_ONE, language);
            assertTrue(one.contains("{site}") && !one.contains("{count}"), one);
        }
    }

    @Test
    void aLanguageWithNoBundleGetsEnglishAndNotTheLanguageOfTheJvm() {
        assertEquals("Open the quarantine of the site", texts.text(DigestMail.LINK, Locale.ITALIAN));
    }

    @Test
    void anUnknownKeyAnswersTheKey() {
        assertEquals("formidableQuarantine.digest.none", texts.text("formidableQuarantine.digest.none", Locale.FRENCH));
    }
}
