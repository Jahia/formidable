package org.jahia.modules.formidable.engine.files;

import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.services.content.JCRNodeWrapper;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import javax.jcr.RepositoryException;

/**
 * The effective upload limits of a file field ({@link FileFieldLimits}) against the current server limits of
 * {@code org.jahia.modules.formidable.uploads}. Reached by the file field's view in formidable-elements through OSGi,
 * by this class name, and by the save check of a field's limits.
 */
@Component(service = UploadLimitsService.class)
public class UploadLimitsService {

    private UploadsConfigService config;

    @Reference
    public void setConfigService(UploadsConfigService config) {
        this.config = config;
    }

    /** The server's size limit of one file, in bytes: {@code uploadMaxFileSizeBytes}. */
    public long serverMaxFileSizeBytes() {
        return config.getUploadMaxFileSizeBytes();
    }

    /** The server's limit of files in a request: {@code uploadMaxFileCount}. */
    public int serverMaxFiles() {
        return config.getUploadMaxFileCount();
    }

    /** The field's effective size limit of one file, in bytes. The field's view hands its node over. */
    public long maxFileSizeBytes(JCRNodeWrapper field) throws RepositoryException {
        return FileFieldLimits.of(field).maxFileSizeBytes(serverMaxFileSizeBytes());
    }

    /** The field's effective number of files. The field's view hands its node over. */
    public int maxFiles(JCRNodeWrapper field) throws RepositoryException {
        return FileFieldLimits.of(field).maxFiles(serverMaxFiles());
    }
}
