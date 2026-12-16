---
# Allowed version bumps: patch, minor, major
formidable: patch
---

Fixed the e-mail of the form content, which dropped an attached file when two files had the same attachment name, such as two fields that each send scan.pdf or two names that differ only by accented letters. The second file now gets a numbered name, scan (2).pdf. A file that cannot be attached is now named in the body of the e-mail and logged, instead of being dropped silently
