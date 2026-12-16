---
# Allowed version bumps: patch, minor, major
formidable: patch
---

Fixed the javadoc of `QuarantinedFile.fileName` in the quarantine check API, which said the name was not sanitized.
The method returns the sanitized original name of the file.
