package org.jahia.modules.formidable.engine.files;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.decorator.validation.DefaultSkipOnImportGroup;
import org.jahia.services.content.decorator.validation.JCRNodeValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;

/**
 * The save check of a file field's limits: Jahia runs it at every save of a {@code fmdbmix:fileField} node, and the
 * Content Editor shows a refusal on the property it names. Only a limit that the save sets or changes is checked: a
 * value saved before an administrator lowered the server limit is kept as it is when the editor saves another setting,
 * and the parser lowers it ({@link FileFieldLimits}). An import and a publication skip the check. A copy creates its
 * properties, so the paste of a field whose limit is above the server's is refused until that limit is lowered. Each
 * getter is named after its property, which is how Jahia ties the refusal to it.
 */
public class FileFieldLimitsNodeValidator implements JCRNodeValidator {

    private static final Logger log = LoggerFactory.getLogger(FileFieldLimitsNodeValidator.class);

    private final JCRNodeWrapper node;

    public FileFieldLimitsNodeValidator(JCRNodeWrapper node) {
        this.node = node;
    }

    /** The maximum file size when this save sets or changes it; null otherwise, which the check lets through. */
    @WithinServerLimit(value = WithinServerLimit.Limit.FILE_SIZE, groups = DefaultSkipOnImportGroup.class)
    public Double getMaxFileSizeMb() {
        try {
            JCRPropertyWrapper property = changed(FileFieldLimits.MAX_FILE_SIZE_MB);
            return property != null ? property.getDouble() : null;
        } catch (RepositoryException e) {
            if (log.isWarnEnabled()) {
                log.warn("The maximum file size of {} cannot be read: not checked on save", node.getPath(), e);
            }
            return null;
        }
    }

    /** The maximum number of files when this save sets or changes it; null otherwise, which the check lets through. */
    @WithinServerLimit(value = WithinServerLimit.Limit.FILE_COUNT, groups = DefaultSkipOnImportGroup.class)
    public Long getMaxFiles() {
        try {
            JCRPropertyWrapper property = changed(FileFieldLimits.MAX_FILES);
            return property != null ? property.getLong() : null;
        } catch (RepositoryException e) {
            if (log.isWarnEnabled()) {
                log.warn("The maximum number of files of {} cannot be read: not checked on save", node.getPath(), e);
            }
            return null;
        }
    }

    /** The property when the session that saves holds a new or changed value of it; null otherwise. */
    private JCRPropertyWrapper changed(String name) throws RepositoryException {
        if (!node.hasProperty(name)) {
            return null;
        }
        JCRPropertyWrapper property = node.getProperty(name);
        return property.isNew() || property.isModified() ? property : null;
    }
}
