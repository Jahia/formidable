package org.jahia.modules.formidable.engine.files;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.decorator.validation.DefaultSkipOnImportGroup;
import org.jahia.services.content.decorator.validation.JCRNodeValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;

/**
 * The save check of a file field's limits: Jahia runs it at every save of a {@code fmdbmix:fileField} node, and the
 * Content Editor shows a refusal on the property it names. An import skips it, and so does a publication: a value
 * saved before an administrator lowered the server limit still publishes, and the parser lowers it
 * ({@link FileFieldLimits}). Each getter is named after its property, which is how Jahia ties the refusal to it.
 */
public class FileFieldLimitsNodeValidator implements JCRNodeValidator {

    private static final Logger log = LoggerFactory.getLogger(FileFieldLimitsNodeValidator.class);

    private final JCRNodeWrapper node;

    public FileFieldLimitsNodeValidator(JCRNodeWrapper node) {
        this.node = node;
    }

    @WithinServerLimit(value = WithinServerLimit.Limit.FILE_SIZE, groups = DefaultSkipOnImportGroup.class)
    public Double getMaxFileSizeMb() {
        try {
            return node.hasProperty(FileFieldLimits.MAX_FILE_SIZE_MB)
                    ? node.getProperty(FileFieldLimits.MAX_FILE_SIZE_MB).getDouble() : null;
        } catch (RepositoryException e) {
            if (log.isDebugEnabled()) {
                log.debug("The maximum file size of {} cannot be read: not checked", node.getPath(), e);
            }
            return null;
        }
    }

    @WithinServerLimit(value = WithinServerLimit.Limit.FILE_COUNT, groups = DefaultSkipOnImportGroup.class)
    public Long getMaxFiles() {
        try {
            return node.hasProperty(FileFieldLimits.MAX_FILES) ? node.getProperty(FileFieldLimits.MAX_FILES).getLong() : null;
        } catch (RepositoryException e) {
            if (log.isDebugEnabled()) {
                log.debug("The maximum number of files of {} cannot be read: not checked", node.getPath(), e);
            }
            return null;
        }
    }
}
