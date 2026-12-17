# Results viewing permissions

Formidable provides per-form access control for submission results. An admin can
grant specific users or groups the right to view a form's results without giving
them edit access to the form itself.

## How it works

All configuration happens through Jahia's native **Permissions** UI in jContent.
There is no custom permission screen in Formidable.

### Role: `fmdb-results-reader`

The module registers a single custom role called `fmdb-results-reader`. It is
created automatically when the module starts as a child of the built-in `reader`
role (`/roles/reader/fmdb-results-reader`), so it inherits `jcr:read` permissions.

### ACL inheritance is broken on results

By default, Jahia's `reader` role is assigned at the site level and grants
`jcr:read` to all content in live — including form results. To prevent this,
Formidable **breaks ACL inheritance** (`j:inherit = false`) on every
`fmdb:formResults` node. This ensures that only users with an explicit
`fmdb-results-reader` grant (or site administrators) can access submission data.

This protection is enforced at two levels:
- at `formResults` creation time by `SaveToJcrFormAction`
- on every ACL sync by `FormResultsAclSyncService` (repairs inheritance if
  it was accidentally restored)

### Granting access

1. In jContent, select a `fmdb:form` node and open **Permissions**.
2. In the **LIVE** section, assign the `fmdb-results-reader` role to a user or
   group.
3. **Publish** the form.

On publication, the module automatically propagates the role assignment to the
form's `fmdb:formResults` node in the live workspace. JCR inheritance ensures that
all submissions and files under that node are also accessible.

### How propagation works

Two components handle the synchronisation:

| Component | Trigger | Action |
|-----------|---------|--------|
| `FormPublicationAclSyncListener` | Form or ACE published to live | Reads `fmdb-results-reader` ACEs from the form, replicates them on `formResults` |
| `SaveToJcrFormAction` | First submission creates `formResults` | Immediately syncs ACEs from the form onto the newly created `formResults` |

Both delegate to `FormResultsAclSyncService`, which is idempotent: it compares
source and target ACEs, adds missing ones, and removes obsolete ones. Calling it
multiple times has no side effects.

### Key behaviours

- **Results are private by default.** ACL inheritance is broken on
  `fmdb:formResults`. Without an explicit `fmdb-results-reader` grant, no one
  except site administrators can read submission data — not via the dashboard,
  not via GraphQL, and not via JCR Browser.
- **Publication validates rights.** Modifying permissions in EDIT without
  publishing has no effect on results access.
- **Propagation is unidirectional.** ACEs flow from the form to the formResults
  node, never the other way. Do not edit formResults ACLs directly (the one exception: a deleted form, see below).
- **Opening and creating forms needs `formidableFormsAccess`.** The install
  grants it to the `editor`, `editor-in-chief` and `site-administrator` roles.
  A `contributor` or a custom role needs the permission to open Forms.
- **GraphQL respects ACLs.** The results dashboard only shows `formResults`
  nodes that the current user can read. No additional filtering is needed.

## Opening the Results page

The Results page is the **Results** entry of the Formidable accordion of jContent. The permission
`formidableResultsAccess`, held on the site, shows it. The first install of the module grants it to
every role that holds `jContentAccess`, and to the `editor`, `editor-in-chief` and `site-administrator`
roles, so every user who opened the Results page before still opens it. What the page lists stays filtered by the ACL of each results entry, as above.

The **Forms** entry, the forms of the site in jContent's own table, needs `formidableFormsAccess`. The first
install grants it to the `editor`, `editor-in-chief` and `site-administrator` roles. Creating, editing, publishing
and deleting a form there still need the JCR rights of jContent's own actions. An administrator gives either
permission to another role, or takes it back, in the Roles and permissions of the server
administration.

## Deletion permissions

The current permission model is intentionally read-only for delegated access:

- `fmdb-results-reader` grants read access only (inherited from `reader`)
- it does **not** grant deletion rights such as `jcr:removeNode` or
  `jcr:removeChildNodes`

This means a user with only `fmdb-results-reader` can view results but cannot
delete them through GraphQL mutations. This is the intended v1 behavior.

### Current product decision

For v1, deleting form results is treated as an administrative operation:

- delegated users can read results
- site administrators keep deletion rights
- no dedicated "results manager" role is introduced yet

This keeps the model simple and avoids over-designing delegation before a real
need appears.

### UI implication

Because deletion is not part of `fmdb-results-reader`, the dashboard should not
offer the `Delete` action to users who only have read access. The preferred
behavior is to hide the button when the user does not have sufficient rights.
If UI-level permission detection is not available yet, the mutation failure must
at least be handled gracefully.

### Alternatives kept in reserve

If finer delegation is needed later, two options remain open:

| Option | Approach | Trade-off |
|--------|----------|-----------|
| A | Keep the current model | Simplest. Only admins delete. |
| B | Add `fmdb-results-manager` | Clear separation between read and delete capabilities. Requires ACL propagation similar to `fmdb-results-reader`. |
| C | Enrich `fmdb-results-reader` with delete rights | Technically possible, but the role name becomes misleading. |

At this stage, option A is the chosen default. Option B is the most likely
evolution path if non-admin deletion becomes a real requirement.

## What happens when a form is deleted

If a form is deleted, its `formResults` node remains in live with all submission
data and ACLs intact. This is intentional: submission data is never destroyed
automatically — a contributor deleting or recreating a form in jContent has
neither the results rights nor a warning about them, and an unpublication is
indistinguishable from a deletion in the live workspace. The Results page keeps
listing the entry, flagged **Form deleted** (a red form icon in the list, the words in its tooltip and in the header once selected), with its field values under their
raw names (the labels came from the form).

The live reference alone cannot tell a deleted form from an unpublished one, so
the page looks the form up in the edit workspace before flagging: a form that
still stands there is flagged **Form unpublished** instead, keeps its title,
and its entry comes back to life with the next submission once the form is
published again. (A user who cannot read the form in the edit workspace sees
**Form deleted** for an unpublished form too; such a user has no deletion
rights, so nothing is at stake.)

### Who can read the results of a deleted form

Access stays as it was at the form's last publication. The ACEs reach the
`formResults` node only when the form is published, and once the form is gone
from live, nothing syncs them again: the users and groups that held
`fmdb-results-reader` keep reading the results, and the form's **Permissions**
screen, the only place where that access is managed, no longer exists. Group
membership still applies, so removing a user from a group that holds the role
removes that user's access.

To end the access of a user or group, a site administrator has two options:

1. **Remove the entry.** On the Results page, **Delete** → **Delete all
   results** removes the submissions and their ACL together (see below).
   Export the results first if the data must be kept.
2. **Edit the ACL of the results directly.** In the live workspace, remove the
   user's or group's `jnt:ace` under the `j:acl` of the `formResults` node
   (Jahia's JCR browser, or a GraphQL mutation). The rule against editing these
   ACLs directly protects the sync from the form; a deleted form has no sync
   left to protect. Do not do it for an **unpublished** form: its next
   publication syncs the ACEs from the form again and undoes the change.

## Removing a form's entry from the Results page

**Delete** → **Delete all results** removes the whole `formResults` node: its
submissions, its ACL, and the entry itself, which leaves the page. The next
submission of the form recreates the node, with its ACL synced again. The same
action clears an entry that is already empty (all its submissions deleted by
date range) or whose form was deleted. Deleting by date range only ever removes
submissions and keeps the entry.

Removing the entry needs `jcr:removeNode` on the `formResults` node on top of
the rights on its submissions; the **Delete** button is shown only when the
user holds all of them.

## Content model

```
fmdb:form (jmix:accessControllableContent via fmdbmix:component)
  └─ j:acl
       └─ jnt:ace  ← admin assigns fmdb-results-reader here (LIVE section)

formidable-results/ (fmdb:resultsFolder, jmix:accessControlled)
  └─ my-form (fmdb:formResults, jmix:accessControlled)
       ├─ j:acl (j:inherit = false)  ← inheritance broken, blocks site-level reader
       │    └─ jnt:ace  ← explicitly synced from the form
       └─ submissions/
            └─ ...
```

## Implementation files

| File | Role |
|------|------|
| `formidable-engine/.../permissions/FormResultsRoleInitializer.java` | Creates the `fmdb-results-reader` role under `/roles/reader/` at module activation |
| `formidable-engine/.../permissions/FormResultsAclSyncService.java` | Idempotent ACL sync (reads source ACEs, writes target ACEs, enforces `j:inherit = false`) |
| `formidable-engine/.../permissions/FormPublicationAclSyncListener.java` | Live workspace listener for form publication and ACE changes |
| `formidable-engine/.../actions/form/storage/SaveToJcrFormAction.java` | Calls ACL sync when creating a new `formResults` node, sets `j:inherit = false` |
| `formidable-engine/src/main/resources/META-INF/definitions.cnd` | `fmdb:formResults` declared with `jmix:accessControlled` |
