# Templates: a script collection and an iFlow that uses it

Source folders, written for CPI Workbench (no SAP or third-party files). Copy both, rename them, change them,
zip each with any zip tool, with `META-INF/` and `src/` at the top of the archive (not inside the folder), and
check each zip with `import_iflow`.

* `Template_Scripts/`: a script collection with one Groovy Script 2.x script (`script/v2/SetHeader.groovy`).
* `Template_IFlow/`: HTTPS sender, a 2.x script step from the collection, Request Reply to a ProcessDirect
  receiver, and an Exception Subprocess that ends in an Error End Event. The sender's path and role and the
  receiver's address are parameters (`parameters.prop`). The call runs on every message: remove the step if the
  flow does not need it.

**Not verified on a tenant.** The element types, property names and versions follow public iFlow exports; a
tenant has not imported or deployed these folders. If the tenant's editor objects, create the same step there,
download the artifact, and take its version of that element.

To rename: the folder, `Bundle-Name` and `Bundle-SymbolicName` in the manifest, the name in `.project` and the
`.iflw` file name. For the collection's id also `Provide-Capability`, the iFlow's `Require-Capability` and the
step's `scriptBundleId`. Keep manifest lines at 72 bytes at most (continuation lines start with a space).
