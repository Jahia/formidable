---
# Allowed version bumps: patch, minor, major
formidable: minor
---

The file upload field now checks the size of each file and the number of files in the browser, as the visitor selects them, next to the type. It drops a file that breaks a limit, keeps the others, and names each problem with the file and the limit. A field left with no file blocks the submission. When the server refuses an upload, the form shows a message for each case instead of the generic error: a file too large (FMDB-019), too many files in the field (FMDB-020) or in the form (FMDB-021), the files too large together (FMDB-003), too much data (FMDB-022), and a file type the field refuses (FMDB-010).
