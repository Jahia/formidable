package org.jahia.modules.formidable.quarantine.files;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.metatype.annotations.Designate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The file access of the quarantine, an OSGi service: the platform value of the PID {@value #PID} is the ceiling, the
 * property {@value #PROPERTY} of the site settings ({@code fmdbqmix:quarantineSite}) and of the quarantine policy of a
 * form ({@code fmdbqmix:quarantinePolicy}) can only lower it, and {@link FileAccess#effective} computes the value. An
 * empty setting inherits. A setting that cannot be read, or a stored value that is not one of the two, reads as
 * {@link FileAccess#NONE}: the access fails closed. A value that the platform configuration does not know reads as
 * {@link FileAccess#NONE} too.
 */
@Component(service = {FileAccessSettings.class, FileAccessSource.class}, configurationPid = FileAccessSettings.PID,
        immediate = true)
@Designate(ocd = FileAccessConfig.class)
public class FileAccessSettings implements FileAccessSource {

    private static final Logger log = LoggerFactory.getLogger(FileAccessSettings.class);

    /** The PID of the configuration of the file access. */
    public static final String PID = "org.jahia.modules.formidable.quarantine.files";
    /** The name of the setting, on the site and on the form. */
    public static final String PROPERTY = "fileAccess";

    /** Where the settings of a site and of a form are stored. */
    interface Levels {
        /** @return the stored setting of the site, or {@code null} when it sets none */
        String site(String siteKey) throws RepositoryException;

        /**
         * @return the stored setting of the form, {@code null} inside when it sets none; empty when the identifier
         * names no form of the site
         */
        Optional<String> form(String siteKey, String formId) throws RepositoryException;
    }

    private final Levels levels;
    private final AtomicReference<FileAccess> platform = new AtomicReference<>(FileAccess.NONE);

    public FileAccessSettings() {
        this(new JcrFileAccessLevels());
    }

    FileAccessSettings(Levels levels) {
        this.levels = levels;
    }

    @Activate
    @Modified
    public void configure(FileAccessConfig config) {
        FileAccess configured = readOrNone(config.fileAccess(), "the platform");
        // the platform inherits from nothing: an empty value is the default, none
        platform.set(configured == null ? FileAccess.NONE : configured);
        log.info("File access of the quarantine configured: fileAccess={}", platform.get().value());
    }

    /** @return the ceiling, the value of the platform */
    public FileAccess platform() {
        return platform.get();
    }

    @Override
    public FileAccess ofSite(String siteKey) {
        FileAccess ceiling = platform.get();
        if (ceiling == FileAccess.NONE) {
            return FileAccess.NONE;
        }
        try {
            return FileAccess.effective(ceiling, readOrNone(levels.site(siteKey), "site " + siteKey), null);
        } catch (RepositoryException | RuntimeException e) {
            log.warn("The file access of site {} cannot be read, no file is downloaded: {}", siteKey,
                    e.getClass().getName());
            return FileAccess.NONE;
        }
    }

    @Override
    public FileAccess ofForm(String siteKey, String formId) {
        FileAccess site = ofSite(siteKey);
        if (site == FileAccess.NONE) {
            return FileAccess.NONE;
        }
        try {
            Optional<String> form = levels.form(siteKey, formId);
            if (form.isEmpty()) {
                return FileAccess.NONE;
            }
            return FileAccess.effective(platform.get(), site, readOrNone(form.get(), "form " + formId));
        } catch (RepositoryException | RuntimeException e) {
            log.warn("The file access of form {} of site {} cannot be read, no file is downloaded: {}", formId,
                    siteKey, e.getClass().getName());
            return FileAccess.NONE;
        }
    }

    /** A stored value: {@code null} when empty, which inherits; {@link FileAccess#NONE} when it is no value. */
    private static FileAccess readOrNone(String stored, String whose) {
        try {
            return FileAccess.parse(stored);
        } catch (IllegalArgumentException e) {
            log.warn("The fileAccess of {} is not none or download: it reads as none", whose);
            return FileAccess.NONE;
        }
    }
}
