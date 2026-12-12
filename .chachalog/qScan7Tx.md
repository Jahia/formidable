---
# Allowed version bumps: patch, minor, major
formidable: patch
---

A quarantine policy that names a scan status now requires both of its texts in the editor. An empty text added no scan status at all, because an action after release drops an empty value. A form published before this change, with an empty text, now releases the scan status `clean` or `failed` and logs a warning that names the form.
