---
# Allowed version bumps: patch, minor, major
formidable: patch
---

Fixed the lock of the quarantine run on a site that has no held submission yet: the lock was granted without being written, so a second server could run the same site at the same time. The first lock on such a site now creates the quarantine folder of the site and writes the lock, so one run at a time holds it across the cluster
