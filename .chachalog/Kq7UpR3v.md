---
# Allowed version bumps: patch, minor, major
formidable: minor
---

Enforced the file count limit of a submission, and gave each upload refusal its own error code with the field, the file name and the limit in the answer: a file too large (FMDB-019), too many files (FMDB-021), a request too large, streamed or declared (FMDB-003). An uploaded file now passes only when its content and its last extension both match the field's types, so a PDF named test.pdf.exe, or unknown content named test.exe.pdf, is refused
