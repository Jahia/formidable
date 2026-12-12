import org.jahia.osgi.FrameworkService
import org.osgi.framework.Bundle

// Starts or stops a module bundle without having to know the installed version, and throws when it does not get there.
def moduleId = "__MODULE_ID__"
def active = "__STATE__" == "active"
def bundles = FrameworkService.getBundleContext().getBundles().findAll {
    it.getSymbolicName() == moduleId
}

if (bundles.size() != 1) {
    throw new IllegalStateException("${moduleId}: ${bundles.size()} bundles installed, one expected")
}

def bundle = bundles[0]
if (active) {
    bundle.start()
} else {
    bundle.stop()
}
if ((bundle.getState() == Bundle.ACTIVE) != active) {
    throw new IllegalStateException("${moduleId} is in state ${bundle.getState()}")
}
