---
# Allowed version bumps: patch, minor, major
formidable: major
---

Added conditional display to rich text and other form content, so it shows only when the visitor's answers match its rules; redeploy any module that declares its own form content types after upgrading, as the 0.6.x → 1.0.0 upgrade note explains (#460)
