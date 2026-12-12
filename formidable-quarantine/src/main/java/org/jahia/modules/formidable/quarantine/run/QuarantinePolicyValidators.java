package org.jahia.modules.formidable.quarantine.run;

import org.jahia.services.content.decorator.validation.JCRNodeValidatorDefinition;
import org.osgi.service.component.annotations.Component;

import java.util.Map;

/**
 * Registers the save check of a form's quarantine policy ({@link QuarantinePolicyNodeValidator}) on every node with the
 * mixin {@code fmdbqmix:quarantinePolicy}. Jahia adds the validators of this service when the module starts and
 * removes them when it stops.
 */
@Component(service = JCRNodeValidatorDefinition.class)
public class QuarantinePolicyValidators extends JCRNodeValidatorDefinition {

    @Override
    @SuppressWarnings("rawtypes")
    public Map<String, Class> getValidators() {
        return Map.of(JcrFormPolicies.POLICY_MIXIN, QuarantinePolicyNodeValidator.class);
    }
}
