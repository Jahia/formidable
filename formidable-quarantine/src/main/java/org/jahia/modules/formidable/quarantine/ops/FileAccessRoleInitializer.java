package org.jahia.modules.formidable.quarantine.ops;

import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.content.JCRTemplate;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import java.util.Locale;
import java.util.Map;

/**
 * Creates the site role {@value Managers#FILE_ROLE} at activation when it is missing: a role of the group
 * {@code site-role}, granted on a site node, that grants {@value Managers#FILE_PERMISSION} alone, with no privileged
 * access. The download of a held file needs it next to the role {@value Managers#ROLE}, which does not grant it: an
 * administrator gives both on purpose.
 *
 * <p>A role that exists is left as it is, whatever an administrator changed in it.</p>
 */
@Component(immediate = true)
public class FileAccessRoleInitializer {

    private static final Logger log = LoggerFactory.getLogger(FileAccessRoleInitializer.class);

    static final String ROLE_PATH = "/roles/" + Managers.FILE_ROLE;
    /** The title of the role in each language of the labels of the module. */
    static final Map<Locale, String> TITLES = Map.of(
            Locale.ENGLISH, "Quarantine file access",
            Locale.FRENCH, "Accès aux fichiers de la quarantaine",
            Locale.GERMAN, "Dateizugriff der Quarantäne",
            Locale.forLanguageTag("es"), "Acceso a los archivos de la cuarentena");

    @Activate
    public void activate() {
        try {
            JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, null, null, session -> {
                ensureRole(session);
                return null;
            });
        } catch (RepositoryException e) {
            log.error("Could not create the role {}: {}", Managers.FILE_ROLE, e.getMessage(), e);
        }
    }

    static void ensureRole(JCRSessionWrapper session) throws RepositoryException {
        if (session.nodeExists(ROLE_PATH)) {
            return;
        }
        JCRNodeWrapper roles = session.getNode("/roles");
        session.checkout(roles);
        JCRNodeWrapper role = roles.addNode(Managers.FILE_ROLE, "jnt:role");
        role.setProperty(ManagerRoleInitializer.ROLE_GROUP, ManagerRoleInitializer.SITE_ROLE);
        role.setProperty(ManagerRoleInitializer.NODE_TYPES, new String[]{ManagerRoleInitializer.SITE_TYPE});
        role.setProperty(ManagerRoleInitializer.PRIVILEGED_ACCESS, false);
        role.setProperty(ManagerRoleInitializer.PERMISSION_NAMES, new String[]{Managers.FILE_PERMISSION});
        role.addMixin("mix:title");
        // through the i18n accessor, as the role of a manager: raw j:translation_* nodes stay invisible to a locale session
        for (Map.Entry<Locale, String> title : TITLES.entrySet()) {
            role.getOrCreateI18N(title.getKey()).setProperty("jcr:title", title.getValue());
        }
        session.save();
        log.info("Created the site role {} with the permission {}", Managers.FILE_ROLE, Managers.FILE_PERMISSION);
    }
}
