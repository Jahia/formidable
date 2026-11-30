package org.jahia.modules.formidable.quarantine.files;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The effective file access: the platform is the ceiling, a site and a form only lower it, empty inherits. */
class FileAccessTest {

    /** platform, site, form, effective; "-" is an empty setting. */
    private static final String[][] TABLE = {
            {"NONE", "-", "-", "NONE"},
            {"NONE", "DOWNLOAD", "-", "NONE"},
            {"NONE", "-", "DOWNLOAD", "NONE"},
            {"NONE", "DOWNLOAD", "DOWNLOAD", "NONE"},
            {"DOWNLOAD", "-", "-", "DOWNLOAD"},
            {"DOWNLOAD", "DOWNLOAD", "-", "DOWNLOAD"},
            {"DOWNLOAD", "-", "DOWNLOAD", "DOWNLOAD"},
            {"DOWNLOAD", "NONE", "-", "NONE"},
            {"DOWNLOAD", "-", "NONE", "NONE"},
            {"DOWNLOAD", "NONE", "DOWNLOAD", "NONE"},
            {"DOWNLOAD", "DOWNLOAD", "NONE", "NONE"},
            {"-", "DOWNLOAD", "DOWNLOAD", "NONE"}
    };

    private static FileAccess of(String value) {
        return "-".equals(value) ? null : FileAccess.valueOf(value);
    }

    @Test
    void theEffectiveValueIsTheLowestAndNeverAboveThePlatform() {
        for (String[] row : TABLE) {
            assertEquals(FileAccess.valueOf(row[3]), FileAccess.effective(of(row[0]), of(row[1]), of(row[2])),
                    String.join(", ", row));
        }
    }

    @Test
    void anEmptySettingInheritsAndAStoredValueIsReadWhateverItsCase() {
        assertNull(FileAccess.parse(null));
        assertNull(FileAccess.parse(""));
        assertNull(FileAccess.parse("  "));
        assertEquals(FileAccess.DOWNLOAD, FileAccess.parse(" Download "));
        assertEquals(FileAccess.NONE, FileAccess.parse("none"));
    }

    @Test
    void aValueThatIsNeitherIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> FileAccess.parse("inline"));
    }
}
