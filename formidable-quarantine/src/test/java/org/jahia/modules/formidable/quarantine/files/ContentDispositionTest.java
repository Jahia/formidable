package org.jahia.modules.formidable.quarantine.files;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The RFC 6266 name of a download: an attachment always, a quoted ASCII name and a UTF-8 name, with no control
 * character, no bidi control and no path separator from the name of the submitter.
 */
class ContentDispositionTest {

    @Test
    void anAsciiNameIsTheSameInBothForms() {
        assertEquals("attachment; filename=\"claim.pdf\"; filename*=UTF-8''claim.pdf",
                ContentDisposition.attachment("claim.pdf"));
    }

    @Test
    void aNameOutsideAsciiKeepsItsUtf8FormAndAnAsciiFallback() {
        assertEquals("attachment; filename=\"re_u.pdf\"; filename*=UTF-8''re%C3%A7u.pdf",
                ContentDisposition.attachment("re\u00E7u.pdf"));
    }

    @Test
    void theControlCharactersAndTheLineBreaksAreRemoved() {
        assertEquals("attachment; filename=\"aXb.pdf\"; filename*=UTF-8''aXb.pdf",
                ContentDisposition.attachment("a\r\nX\u0000b\u0085.pdf"));
    }

    @Test
    void thePathSeparatorsAreRemoved() {
        assertEquals("....etcpasswd", ContentDisposition.clean("../..\\etc/passwd"));
    }

    @Test
    void theBidiControlsThatHideAnExtensionAreRemoved() {
        // "invoice<RLO>fdp.exe" displays as invoiceexe.pdf
        assertEquals("invoicefdp.exe", ContentDisposition.clean("invoice\u202Efdp.exe"));
        assertEquals("ab", ContentDisposition.clean("a\u2066\u200Fb"));
    }

    @Test
    void aQuoteAndASemicolonCannotEndTheQuotedName() {
        assertEquals("attachment; filename=\"a_; x=_y\"; filename*=UTF-8''a%22%3B%20x%3D%22y",
                ContentDisposition.attachment("a\"; x=\"y"));
    }

    @Test
    void aPercentSignIsNoEscapeInTheQuotedName() {
        // RFC 6266 appendix D: some agents decode %XX in filename
        assertEquals("attachment; filename=\"report_2e_2e_2fx.exe\"; filename*=UTF-8''report%252e%252e%252fx.exe",
                ContentDisposition.attachment("report%2e%2e%2fx.exe"));
    }

    @Test
    void aMissingOrEmptyNameIsFile() {
        assertEquals(ContentDisposition.FALLBACK, ContentDisposition.clean(null));
        assertEquals(ContentDisposition.FALLBACK, ContentDisposition.clean(" \u0007/"));
        assertEquals(ContentDisposition.FALLBACK, ContentDisposition.clean(".."));
    }

    @Test
    void aLongNameIsCut() {
        assertEquals(ContentDisposition.MAX_LENGTH, ContentDisposition.clean("a".repeat(500)).length());
    }
}
