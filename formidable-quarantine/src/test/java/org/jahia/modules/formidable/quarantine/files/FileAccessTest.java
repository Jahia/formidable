package org.jahia.modules.formidable.quarantine.files;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The effective file access: the platform is the ceiling, a site and a form only lower it, empty inherits. */
class FileAccessTest {

    private static final FileAccess N = FileAccess.NONE;
    private static final FileAccess D = FileAccess.DOWNLOAD;
    /** An empty setting, which inherits. */
    private static final FileAccess X = null;

    /** platform, site, form, effective. */
    private static final FileAccess[][] TABLE = {
            {N, X, X, N},
            {N, D, X, N},
            {N, X, D, N},
            {N, D, D, N},
            {D, X, X, D},
            {D, D, X, D},
            {D, X, D, D},
            {D, N, X, N},
            {D, X, N, N},
            {D, N, D, N},
            {D, D, N, N},
            {X, D, D, N}
    };

    @Test
    void theEffectiveValueIsTheLowestAndNeverAboveThePlatform() {
        for (FileAccess[] row : TABLE) {
            assertEquals(row[3], FileAccess.effective(row[0], row[1], row[2]), Arrays.toString(row));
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
