package org.jahia.modules.formidable.engine.files;

import org.jahia.modules.formidable.engine.config.uploads.UploadsConfigService;
import org.jahia.services.content.JCRNodeWrapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What the field's view hands to the island: the field's effective limits against the current server limits. */
class UploadLimitsServiceTest {

    private static UploadLimitsService service(long serverBytes, int serverFiles) {
        UploadsConfigService config = mock(UploadsConfigService.class);
        when(config.getUploadMaxFileSizeBytes()).thenReturn(serverBytes);
        when(config.getUploadMaxFileCount()).thenReturn(serverFiles);
        UploadLimitsService service = new UploadLimitsService();
        service.setConfigService(config);
        return service;
    }

    @Test
    void theIslandGetsTheFieldLimitsWhenTheyAreLower() throws Exception {
        UploadLimitsService service = service(10 * FileFieldLimits.BYTES_PER_MB, 10);
        JCRNodeWrapper field = FileFieldLimitsTest.fieldNode(2.5, 3);

        assertEquals(2_621_440L, service.maxFileSizeBytes(field));
        assertEquals(3, service.maxFiles(field));
    }

    @Test
    void theIslandGetsTheServerLimitsWhenTheyAreLower() throws Exception {
        // Verifies a server limit lowered after the field was saved: the view hands the lower one to the browser.
        UploadLimitsService service = service(FileFieldLimits.BYTES_PER_MB, 2);
        JCRNodeWrapper field = FileFieldLimitsTest.fieldNode(2.5, 3);

        assertEquals(FileFieldLimits.BYTES_PER_MB, service.maxFileSizeBytes(field));
        assertEquals(2, service.maxFiles(field));
    }
}
