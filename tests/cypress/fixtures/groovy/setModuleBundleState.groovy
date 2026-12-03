import org.jahia.osgi.FrameworkService
import org.osgi.framework.Bundle

// Starts or stops a module bundle without having to know the installed version, and throws when it does not get there.
def moduleId = "__MODULE_ID__"
def active = "__STATE__" == "active"
def bundle = FrameworkService.getBundleContext().getBundles().find {
    it.getSymbolicName() == moduleId
}

if (bundle == null) {
    throw new IllegalStateException("${moduleId} bundle not found")
}

if (active) {
    bundle.start()
} else {
    bundle.stop()
}
if ((bundle.getState() == Bundle.ACTIVE) != active) {
    throw new IllegalStateException("${moduleId} is in state ${bundle.getState()}")
}
