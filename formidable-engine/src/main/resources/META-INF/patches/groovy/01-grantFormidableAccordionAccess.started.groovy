import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRNodeWrapper
import org.jahia.services.content.JCRTemplate

// Grants the two permissions of the Formidable accordion (src/main/import/permissions.xml).
//
// Forms goes to the roles that write content: editor, editor-in-chief and site-administrator, which get
// Results too. Results also goes next to every jContentAccess, on a role or on one of its external
// permissions such as currentSite-access: before the accordion, the Results page showed to every user of
// jContent, and nobody loses it at the upgrade.
//
// Jahia runs a patch of a module once per installation, on the processing node, and records it in
// /module-management. So a later upgrade grants nothing again, and a role that an administrator takes
// a permission from keeps it removed.

FORMS = "formidableFormsAccess"
RESULTS = "formidableResultsAccess"
JCONTENT = "jContentAccess"
FORMS_ROLES = ["editor", "editor-in-chief", "site-administrator"]
NAMES = "j:permissionNames"
// The roles of FORMS_ROLES that the platform has
formsRoles = []

def namesOf(JCRNodeWrapper holder) {
    return holder.hasProperty(NAMES) ? holder.getProperty(NAMES).getValues()*.getString() : []
}

def grant(JCRNodeWrapper holder, String permission) {
    List<String> names = namesOf(holder)
    if (!names.contains(permission)) {
        holder.setProperty(NAMES, (names + permission) as String[])
        log.info("formidable-engine: granted ${permission} to ${holder.getPath()}")
    }
}

// A role can be a child of another role, such as /roles/editor/editor-in-chief.
def visitRoles(JCRNodeWrapper parent) {
    for (JCRNodeWrapper child : parent.getNodes()) {
        if (child.isNodeType("jnt:role")) {
            if (FORMS_ROLES.contains(child.getName())) {
                grant(child, FORMS)
                // site-administrator holds jContentAccess through no name of its own
                grant(child, RESULTS)
                formsRoles << child.getPath()
            }
            if (namesOf(child).contains(JCONTENT)) {
                grant(child, RESULTS)
            }
            visitRoles(child)
        } else if (child.isNodeType("jnt:externalPermissions") && namesOf(child).contains(JCONTENT)) {
            grant(child, RESULTS)
        }
    }
}

JCRTemplate.getInstance().doExecuteWithSystemSession({ session ->
    if (session.nodeExists("/roles")) {
        visitRoles(session.getNode("/roles"))
    }
    if (formsRoles.isEmpty()) {
        log.warn("formidable-engine: granted ${FORMS} to no role, because the platform has none of the roles ${FORMS_ROLES}."
                + " Nobody sees the Forms of the Formidable accordion until an administrator adds the permission to a role")
    }
    session.save()
    return null
} as JCRCallback)
