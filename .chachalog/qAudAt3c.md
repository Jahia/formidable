---
# Allowed version bumps: patch, minor, major
formidable: patch
---

Fixed the audit of a held submission in the quarantine manager screen, which failed to load when one of its records had no time. That record now shows an unknown time, and the other records show as before. The GraphQL field `FmdbqAuditRecord.at` is now null for such a record: a client that reads it as never null must handle null
