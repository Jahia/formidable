import org.jahia.services.content.JCRSessionFactory

// Moves, in live, the next attempt of a held submission (__PATH__) one minute into the past, as if its back-off had
// ended: a run on schedule then takes it (Q67). No spec waits for time.
// cy.executeGroovy only surfaces installed/failed, so a missing held submission throws and the caller sees ".failed".
def path = "__PATH__"
def session = JCRSessionFactory.getInstance().getCurrentSystemSession("live", null, null)
def held = session.getNode(path)
if (!held.isNodeType("fmdbq:heldSubmission")) {
    throw new IllegalStateException("${path} is no held submission")
}
def nextAttempt = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
nextAttempt.add(Calendar.MINUTE, -1)
held.setProperty("nextAttempt", nextAttempt)
session.save()
return "The next attempt of ${path} has come"
