---
formidable: minor
---

Added a country selector to the Phone field (#159)

The visitor picks a country with its flag and dial code, and the number is formatted and checked for that country. The suggested country comes from the browser language, then from the author's default country. The author can set top countries and allowed countries. The field submits the full international number, such as `+33612345678`. A new Phone field shows the selector; an existing one keeps its plain input.
