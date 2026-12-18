---
# Allowed version bumps: patch, minor, major
formidable: patch
---

A site export and a whole-platform export no longer include the quarantine tree. Before this change, such an export with its live content held the values, the sensitive values and the files of each held submission, and an import of it creates that tree again: delete those export files, or protect them as the quarantine itself. The export of a single node by root, such as the site node with its live content, still includes the tree.
