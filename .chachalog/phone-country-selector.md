---
formidable: minor
---

Added a country selector to the Phone field (#159)

The visitor picks a country with its flag and dial code. The number is formatted, and its length is checked for that country. The suggested country comes from the browser language, then from the author's default country. The author can set top countries and allowed countries. The field submits the full international number, such as `+33612345678`. A new Phone field shows the selector. An existing one, and a copy of it, keeps its plain input.
