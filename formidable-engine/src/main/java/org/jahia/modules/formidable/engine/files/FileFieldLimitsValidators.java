package org.jahia.modules.formidable.engine.files;

import org.jahia.modules.formidable.engine.api.FmdbMixin;
import org.jahia.services.content.decorator.validation.JCRNodeValidatorDefinition;
import org.osgi.service.component.annotations.Component;

import java.util.Map;

/**
 * Registers the save check of a file field's limits ({@link FileFieldLimitsNodeValidator}) on every
 * {@code fmdbmix:fileField} node, whatever module defines its type. Jahia adds the validators of this service when the
 * engine starts and removes them when it stops.
 */
@Component(service = JCRNodeValidatorDefinition.class)
public class FileFieldLimitsValidators extends JCRNodeValidatorDefinition {

    @Override
    @SuppressWarnings("rawtypes")
    public Map<String, Class> getValidators() {
        return Map.of(FmdbMixin.FILE_FIELD, FileFieldLimitsNodeValidator.class);
    }
}
