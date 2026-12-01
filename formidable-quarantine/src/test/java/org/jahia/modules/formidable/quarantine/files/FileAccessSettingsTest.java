package org.jahia.modules.formidable.quarantine.files;

import org.jahia.modules.formidable.quarantine.Configs;
import org.junit.jupiter.api.Test;

import javax.jcr.RepositoryException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The file access of a site and of a form: the platform value is the ceiling, a lower value of the site or of the form
 * applies, a higher one is ignored, a stored value that is no value reads as none, and a setting that cannot be read
 * is a failure.
 */
class FileAccessSettingsTest {

    private static final String SITE = "siteA";
    private static final String FORM = "6a1f0c3e-0000-4000-8000-000000000001";
    private static final String DOWNLOAD = "download";
    private static final String NONE = "none";
    private static final String FILE_ACCESS = "fileAccess";
    private static final String DOWN = "the repository is down";

    /** The stored settings of the site and of the form, and the reads they answered. */
    private static final class FakeLevels implements FileAccessSettings.Levels {
        String site;
        Optional<String> form = Optional.of("");
        boolean failing;
        final List<String> reads = new ArrayList<>();

        @Override
        public String site(String siteKey) throws RepositoryException {
            reads.add("site " + siteKey);
            if (failing) {
                throw new RepositoryException(DOWN);
            }
            return site;
        }

        @Override
        public Optional<String> form(String siteKey, String formId) throws RepositoryException {
            reads.add("form " + formId);
            if (failing) {
                throw new RepositoryException(DOWN);
            }
            return form;
        }
    }

    private final FakeLevels levels = new FakeLevels();

    private FileAccessSettings settings(String platform) {
        FileAccessSettings settings = new FileAccessSettings(levels);
        settings.configure(Configs.of(FileAccessConfig.class, Map.of(FILE_ACCESS,platform)));
        return settings;
    }

    @Test
    void theDefaultOfThePlatformIsNoneAndNoSiteOrFormRaisesIt() {
        FileAccessSettings settings = new FileAccessSettings(levels);
        settings.configure(Configs.of(FileAccessConfig.class, Map.of()));
        levels.site = DOWNLOAD;
        levels.form = Optional.of(DOWNLOAD);

        assertEquals(FileAccess.NONE, settings.ofSite(SITE));
        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM));
        assertEquals(List.of(), levels.reads, "a ceiling of none reads no setting");
    }

    @Test
    void thePlatformValueAppliesWhenTheSiteAndTheFormInherit() {
        FileAccessSettings settings = settings(DOWNLOAD);

        assertEquals(FileAccess.DOWNLOAD, settings.ofSite(SITE));
        assertEquals(FileAccess.DOWNLOAD, settings.ofForm(SITE, FORM));
    }

    @Test
    void aSiteLowersTheValueForEveryFormOfIt() {
        FileAccessSettings settings = settings(DOWNLOAD);
        levels.site = NONE;
        levels.form = Optional.of(DOWNLOAD);

        assertEquals(FileAccess.NONE, settings.ofSite(SITE));
        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM), "a form cannot raise the value of its site");
    }

    @Test
    void aFormLowersTheValueForItselfAlone() {
        FileAccessSettings settings = settings(DOWNLOAD);
        levels.form = Optional.of(NONE);

        assertEquals(FileAccess.DOWNLOAD, settings.ofSite(SITE));
        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM));
    }

    @Test
    void anEmptyPlatformValueIsNone() {
        assertEquals(FileAccess.NONE, settings("").ofSite(SITE), "the site inherits the empty platform value");
    }

    @Test
    void aStoredValueThatIsNoValueReadsAsNone() {
        assertEquals(FileAccess.NONE, settings("inline").ofSite(SITE), "the site inherits the unknown platform value");
        FileAccessSettings settings = settings(DOWNLOAD);
        levels.form = Optional.of("inline");

        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM));
    }

    @Test
    void anIdentifierThatNamesNoFormOfTheSiteIsNone() {
        FileAccessSettings settings = settings(DOWNLOAD);
        levels.form = Optional.empty();

        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM));
    }

    @Test
    void aSettingThatCannotBeReadIsAFailureAndNeverAValue() {
        FileAccessSettings settings = settings(DOWNLOAD);
        levels.failing = true;

        IllegalStateException ofSite = assertThrows(IllegalStateException.class, () -> settings.ofSite(SITE));
        IllegalStateException ofForm = assertThrows(IllegalStateException.class, () -> settings.ofForm(SITE, FORM));
        IllegalStateException formAlone = assertThrows(IllegalStateException.class,
                () -> settings.ofForm(SITE, FORM, FileAccess.DOWNLOAD));

        for (IllegalStateException failure : List.of(ofSite, ofForm, formAlone)) {
            assertFalse(failure.getMessage().contains(DOWN), "the message of the repository stays in the cause");
            assertEquals(RepositoryException.class, failure.getCause().getClass());
        }
    }

    @Test
    void theFormAloneReadsNoSiteSettingAndKeepsTheSiteValue() {
        FileAccessSettings settings = settings(DOWNLOAD);
        levels.form = Optional.of(DOWNLOAD);

        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM, FileAccess.NONE), "a form cannot raise its site");
        assertEquals(FileAccess.DOWNLOAD, settings.ofForm(SITE, FORM, FileAccess.DOWNLOAD));
        assertEquals(List.of("form " + FORM), levels.reads, "the site value read once is not read again");
    }

    @Test
    void theFormAloneUnderAPlatformOfNoneReadsNothing() {
        FileAccessSettings settings = settings(NONE);
        levels.form = Optional.of(DOWNLOAD);

        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM, FileAccess.DOWNLOAD), "the platform is the ceiling");
        assertEquals(List.of(), levels.reads);
    }

    @Test
    void aChangeOfThePlatformValueAppliesAtOnce() {
        FileAccessSettings settings = settings(DOWNLOAD);
        settings.configure(Configs.of(FileAccessConfig.class, Map.of(FILE_ACCESS,NONE)));

        assertEquals(FileAccess.NONE, settings.ofForm(SITE, FORM));
    }
}
