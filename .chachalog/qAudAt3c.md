---
# Allowed version bumps: patch, minor, major
formidable: patch
---

Fixed the quarantine manager screen, which could not show the audit of a submission when one record had no time.
That record now shows an unknown time. The GraphQL field `FmdbqAuditRecord.at` can now be null, so a client must handle null.
