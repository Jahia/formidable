---
# Allowed version bumps: patch, minor, major
formidable: minor
---

Added a maximum file size (in MB) and a maximum number of files to the file upload field. Each can only lower the server limit of org.jahia.modules.formidable.uploads: the editor refuses a higher value on save, and the server takes the lower of the two at each submission. The server refuses a file over the field's size with FMDB-019, and too many files in the field with FMDB-020, and the field's view hands the limits to the browser
