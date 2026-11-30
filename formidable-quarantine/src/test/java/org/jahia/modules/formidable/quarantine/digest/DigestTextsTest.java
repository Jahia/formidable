package org.jahia.modules.formidable.quarantine.digest;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The texts of the digest come from the bundle of the module, in the language of the site, else in English. */
class DigestTextsTest {

    private static final List<String> KEYS = List.of(DigestMail.SUBJECT, DigestMail.INTRO, DigestMail.FORM,
            DigestMail.RECEIVED, DigestMail.REASON, DigestMail.MORE, DigestMail.LINK, DigestMail.FOOTER);
    private static final Locale SPANISH = Locale.forLanguageTag("es");
    private static final List<Locale> TRANSLATED = List.of(Locale.FRENCH, Locale.GERMAN, SPANISH);

    private final DigestTexts texts = DigestTexts.ofTheModule();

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
            String subject = texts.text(DigestMail.SUBJECT, language);
            assertTrue(subject.contains("{site}") && subject.contains("{count}"), subject);
        }
    }

    @Test
    void aLanguageWithNoBundleGetsEnglishAndNotTheLanguageOfTheJvm() {
        assertEquals(texts.text(DigestMail.LINK, Locale.ENGLISH), texts.text(DigestMail.LINK, Locale.ITALIAN));
    }

    @Test
    void anUnknownKeyAnswersTheKey() {
        assertEquals("formidableQuarantine.digest.none", texts.text("formidableQuarantine.digest.none", Locale.FRENCH));
    }
}
