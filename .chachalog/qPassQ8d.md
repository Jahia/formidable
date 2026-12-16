---
# Allowed version bumps: patch, minor, major
formidable: patch
---

Improved the scheduled quarantine run so it no longer reads every completed or rejected submission at each pass.
Each pass now reads only the submissions waiting for a check, so its time no longer grows with the traffic of the site.
