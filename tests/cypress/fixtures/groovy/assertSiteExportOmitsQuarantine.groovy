import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate
import org.jahia.services.importexport.ImportExportBaseService
import org.jahia.services.importexport.ImportExportService

import java.util.zip.ZipInputStream

// Exports the site __SITE__ with its live content, as the server administration does, into memory. Asserts that no
// entry of the export holds a node of the quarantine tree or the text __MARKER__, and that the live export holds
// __LIVE_SANITY__, so an export that left the live content out proves nothing. The marker is one word: the export
// escapes a space of a multiple value as _x0020_.
// cy.executeGroovy only surfaces installed/failed, so a violation throws and the caller sees ".failed".
def siteKey = "__SITE__"
def marker = "__MARKER__"
def liveSanity = "__LIVE_SANITY__"
def treeTypes = ["fmdbq:quarantineRoot", "fmdbq:runLock", "fmdbq:formQuarantine", "fmdbq:dateFolder",
                 "fmdbq:heldSubmission", "fmdbq:values", "fmdbq:sensitiveValues", "fmdbq:item", "fmdbq:records",
                 "fmdbq:itemOutcomes", "fmdbq:outcome", "fmdbq:decision", "fmdbq:auditRecord"]

def bytes = new ByteArrayOutputStream()
JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, "default", Locale.ENGLISH, new JCRCallback<Object>() {
    Object doInJCR(JCRSessionWrapper session) {
        def params = [(ImportExportService.VIEW_CONTENT)       : true,
                      (ImportExportService.VIEW_VERSION)       : false,
                      (ImportExportService.VIEW_ACL)           : true,
                      (ImportExportService.VIEW_METADATA)      : true,
                      (ImportExportService.VIEW_WORKFLOW)      : true,
                      (ImportExportService.INCLUDE_LIVE_EXPORT): true,
                      (ImportExportService.INCLUDE_USERS)      : false,
                      (ImportExportService.INCLUDE_ROLES)      : false]
        ImportExportBaseService.getInstance().exportSites(bytes, params, [session.getNode("/sites/${siteKey}")])
        return null
    }
})

def problems = []
def liveRepositorySeen = false

// The export of a site is a zip that holds <site>.zip, so the walk goes into each nested zip.
def walk
walk = { byte[] zipBytes, String prefix ->
    new ZipInputStream(new ByteArrayInputStream(zipBytes)).withCloseable { zip ->
        def entry
        while ((entry = zip.nextEntry) != null) {
            def name = prefix + entry.name
            byte[] content = zip.readAllBytes()
            if (entry.name.endsWith(".zip")) {
                walk(content, name + "/")
                continue
            }
            def text = new String(content, "UTF-8")
            treeTypes.findAll { text.contains(it) }.each { problems << "${name} holds a node of the type ${it}" }
            if (text.contains(marker)) {
                problems << "${name} holds the submitted marker"
            }
            if (name == "${siteKey}.zip/live-repository.xml") {
                liveRepositorySeen = true
                if (!text.contains(liveSanity)) {
                    problems << "${name} does not hold ${liveSanity}: the live export proves nothing"
                }
            }
        }
    }
}
walk(bytes.toByteArray(), "")

if (!liveRepositorySeen) {
    problems << "the export holds no ${siteKey}.zip/live-repository.xml"
}
if (!problems.isEmpty()) {
    throw new IllegalStateException("The site export is wrong: ${problems}")
}
return "The export of ${siteKey} (${bytes.size()} bytes) holds no node of the quarantine tree"
