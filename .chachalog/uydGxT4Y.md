---
# Allowed version bumps: patch, minor, major
formidable: minor
---

Added a Formidable accordion to jContent, with Forms and Results (#502)

Forms lists the forms of the site, stored in `/sites/<site>/formidable/forms`. New form creates one there, and a double-click on a form of the list opens it in the Page Builder, where the editor adds its steps and fields. Results is the Results page, which leaves the Additional accordion. The permissions `formidableFormsAccess` and `formidableResultsAccess` gate the two entries: the install grants Forms to the editor roles, and Results to every role that opens jContent.

A form is no longer created in a page area or a content folder: the editor places a form on a page with a form reference, whose picker opens on Forms. Enable `formidable-engine` on every site that creates forms, because the site gets Forms from it: up to 0.6.0, a site needed it for the Results page only. Forms created before stay where they are and keep working. To list such a form in Forms, cut it and paste it into Forms: a form reference keeps pointing to the form after the move. A form that sits in a page area leaves that page when it moves: add a form reference in the area, so that the page shows the form again. The Forms import now creates its forms in Forms too.

Opening a form in the Page Builder needs jContent 3.9.1 or later.
