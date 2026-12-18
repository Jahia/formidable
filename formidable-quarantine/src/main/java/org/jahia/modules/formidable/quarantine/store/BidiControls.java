package org.jahia.modules.formidable.quarantine.store;

/**
 * The marks and the embeddings, overrides and isolates of the bidi algorithm. In a text from outside, such as the name
 * of a held file or the detail of a check, they can reorder what a reader sees, and hide the extension of a name.
 */
public final class BidiControls {

    private BidiControls() {
    }

    /** @return true for U+061C, U+200E, U+200F, U+202A to U+202E and U+2066 to U+2069 */
    public static boolean isBidiControl(int point) {
        return point == 0x200E || point == 0x200F || point == 0x061C
                || (point >= 0x202A && point <= 0x202E) || (point >= 0x2066 && point <= 0x2069);
    }
}
