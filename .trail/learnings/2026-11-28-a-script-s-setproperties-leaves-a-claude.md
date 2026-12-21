---
title: "A script's setProperties leaves a null value out as setProperty does, an assumption until a tenant shows otherwise"
author: Claude
date: 2026-11-28
branch: ccr-28ad8cbd-y1wrjm
cost: { minutes: 109, tokens: 4097608 }
id: l-abb70199
scope: repo
status: active
src: agent
touches:
  - app/src/components/Editor.svelte
  - app/e2e/smoke.mjs
  - CHANGELOG.md
  - app/src-tauri/src/mcp/tools.rs
  - app/src/components/PlatformPanel.svelte
  - app/src/components/WhereUsedView.svelte
  - app/src/lib/platform.ts
  - app/src/lib/whereused.ts
  - app/tests/platform.test.mts
  - docs/fidelity.md
---

## Decided
- `message.setProperties(map)` with a null value threw a NullPointerException (Camel's property map is a ConcurrentHashMap, `putAll` rejects null). It sets each entry through Camel's `setProperty`, which removes a property set to null, as a single `setProperty(name, null)` already did. fidelity.md labels it as an assumption in its own row, so the flow steps' basis is not lowered.
- The null-property warning from a successful Camel Simple evaluation (Router, Filter, Splitter, Converter) goes into the step's diagnostics once, in flowcalls.ts and mcp/flow.rs alike.
- A user's XSLT output (665,339 lines) showed no syntax colours while the equally large input did. Monaco decides in the TextModel constructor, once and for good, whether a model is too large to tokenize (over 300,000 lines or 20 MB, largeFileOptimizations); such a model also loses folding, sticky scroll and word highlighting. An input pasted into an existing editor is never checked again, which is why the input kept its colours.
- The one place that creates models (the shared editor component) now creates each model empty and fills it with setValue, which also starts with an empty undo history. Every editor (output, diff, history, compare, files) behaves like the input editors already did.
- From the iFlowTailor review (plan W12) the owner chose three ideas. Two turned out to exist in part: Where used already flagged parameters *unused* and *no value* (only "differs in other iFlows" was new), and the XSD tab already validates the last XSLT output (*Use XSLT output*; MCP `validate_xsd` with `messageFrom`). The extra button in the XSLT tab was not built: a convenience, which the owner collects rather than builds.
- An ambiguous Value Mapping lookup now warns in the run instead of taking the first row silently; the file keeps no default mark, so the warning cannot tell an imported default from an accident.
- Where each header and property is set and read, and the ProcessDirect / JMS links between iFlows, are computed in the engine's where-used index, not in TypeScript with a Rust twin: the tab and the MCP server both read `iflow.index`. Only the search filter by name has a twin (matchingVariables / matching_variables, checked by testdata/whereused-parity).
- Scripts are read as text with patterns that need the whole name argument to be one literal, so `setHeader("Dyn_" + x, …)` is not listed as `Dyn_`; a test caught that first version.
- Links match an address or queue exactly after resolving `{{parameters}}` from each iFlow's parameters.prop; case is not folded (unknown whether CPI folds it).
- `message.getProperties()` returns the exchange's live property map. `setProperties(map)` cleared the exchange first and then copied `map`; with the map from `getProperties()` (get, put, set back, a common script pattern) it copied an empty map and every property was lost. The given map is now copied before clearing. Not verified on a tenant, like the rest of `setProperties` (fidelity row `setProperties`, Assumption).
- In the PR review, a ProcessDirect address or JMS queue that still holds `{{parameter}}` without a value is marked `unresolved`: two iFlows sharing the placeholder name are not shown as proof of a connection.
- Rules come from the Groovy 3.0 and 4.0 release notes (plan S57) and tenant results: the split-package names (groovy.util.XmlSlurper / XmlParser / XmlNodePrinter / slurpersupport.*, groovy.xml.QName), also when imported or written in full, and a switch whose default is not the last branch. On 2.x the compile error for an old name says the new one.
- Groovy 2.4 of 1.x has no groovy.xml.XmlSlurper, so the hint says to change imports when upgrading the step, not before; the old text said "before upgrading", which would break the 1.x step.
- The groovy.util.slurpersupport classes the lint names are the 13 that groovy-all 2.4.21 has, read from the jar; groovy-xml 4.0.29 has the same 13 under groovy.xml.slurpersupport. A pattern for any name had suggested a "new name" for a typo.
- Whether XmlSlurper and the other XML classes come from Groovy 2.4's default import of groovy.util is decided per class (an import of that class, or a wildcard of the package that holds it); before, any groovy.xml import, such as QName, hid the hint.
- Monaco 0.57 imports its own DOMPurify copy (esm/vs/base/browser/dompurify, 3.4.15) from one file, domSanitize.js. A Vite alias maps that import to the `dompurify` npm package, pinned to 3.5.0 as a dependency and an override (one version for npm audit and the licence list). This builds on the Monaco learning of 2026-11-23, which found that an override alone only silences the report; that stays true.
- Monaco 0.58.0 was no fix: it still pins DOMPurify 3.4.17, inside the range of two advisories.
- Engine and shell dependencies were updated only where the tenant does not fix the version: Jackson for groovy-yaml / groovy-toml on 2.x (relocated, scripts cannot see it) and serde_json / pin-project-lite in the shell. Camel 3.14.7, Groovy, Saxon and the libraries in the tenant's versions stay.
- The setProperties probe (Q-G7) first reset all properties with `setProperties([:])` before each case. On a tenant that also removes the runtime's own properties (message processing log and others) and can disturb the run, so each case now uses its own property names, the two cases that replace all properties run last, and the properties the step started with are put back at the end.
- The probe is untyped (`def processData(message)`), so one file runs in a 1.x and a 2.x step; its simulator baseline is the same on both.
An external review of PR #12 (2026-12-17) reproduced five defects in the new Where used analysis; fixed for 0.9.0:
- Only an expression row's value counts as a Simple read, after its {{parameters}} are resolved (FlowSteps already resolves them in the rows). A constant row's ${...} is text. The raw headerTable/propertyTable settings of a Content Modifier are no longer scanned as text.
- A Delete row stays listed under sets (its how says Delete, the name may be a pattern such as Temp*), but it does not count as setting the name: notSet = read and no set other than a Delete.
- Header names are grouped ignoring case (Camel's headers are case-insensitive; both Groovy engines read X-Id as x-id); properties keep their case.
- A ProcessDirect address or JMS queue whose parameter resolves to an empty value is its own unresolved link, shown as written; it never groups with another empty one.
- Steps that cannot be read (iflow.steps returns an error record keyed by the model's path) become the iFlow's error in the index; parameters are still read. A search names scripts it could not read (tab and MCP warnings), so "nothing found" is not read as complete.
- Switching projects resets whereUsed.links too.
Hermes's re-review of 6d1e4fb (R01–R06), all six held and were fixed:
- Any address or queue whose parameter is missing or empty is its own link per iFlow and element (also with the same name on both sides); the tab keys links by adapter, address and both ends, not adapter + address.
- whereUsed.searchError holds the search's warnings, whereUsed.error the index's: a late index answer cleared the search warning when they shared one field. A search with unread scripts, a search warning or an iFlow error says "files that could be read".
- A Content Modifier's body is Simple only with bodyType expression; a Delete row reads none of its cells.
- The "differs" list is built only when opened (many iFlows made tens of thousands of list items).
- The migration lint keeps a GString's ${...} code and checks imports on the same blanked text, so a commented import imports nothing.
Hermes's third review of a60fb63 (N01–N04), all four held and were fixed:
- endpoints() checks each {{parameter}} of the written address: one without a value or with an empty value makes the end unresolved and its own link, shown as written (/orders/{{x}} with x= was /orders/ and linked).
- The tab keeps searchFailed and indexLoading in the store: a failed search (also the first) shows its error, clears the previous hits and claims nothing; a search while the index loads says the parameters, headers and properties are still being read.
- A GString's ${...} code is kept for the lint with its own strings and comments blanked.
- The "differs" disclosure's open attribute follows the same set that decides whether its list is built.

## Watch out
- SAP's implementation might throw instead. A tenant probe with `setProperties([a: '1', b: null])` settles it; then adjust the behaviour and the fidelity row.
- The Saxon `QName.getNamespaceURI` deprecation warnings cannot be fixed in the shared XML sources: Saxon 9.9 has no `getNamespaceUri()`; a fix needs the per-version glue in `engine/xml/src/saxon12`.

In the code: MessageSupport.setProperties; runStep in flowcalls.ts and run_step in mcp/flow.rs; testdata/flow-parity/*-null-property.json.
- The desktop app (WebView2) was not tried. Switching the output tab or the Diff checkbox recreates the editor: if that brings the colours back, look at the update path of an existing editor rather than at the language.
- The Flow Steps tab shows result bodies as plain `<pre>` on purpose; it was never a Monaco editor.

In the code: XsltView.svelte outLanguage (only outputMethod `text` gives plaintext, `json` gives json); Editor.svelte create() and the setModelLanguage effect. Reproduction: engines with `serve --http 7777 --ui app/dist`, Playwright with colorScheme 'dark', input pasted through the clipboard (insertText of 1 MB is far too slow).
- A test that only reruns into an open output editor passes without the fix; the e2e check switches Headers -> Body to get a new editor.
- Typing XML into Monaco in e2e auto-closes tags; paste through a ClipboardEvent instead.

In the code: app/src/components/Editor.svelte newModel(); app/e2e/smoke.mjs step 1c; Monaco textModel.js LARGE_FILE_LINE_COUNT_THRESHOLD.
- Before proposing a feature from another tool, search the app (Where used, XSD tab, MCP tools) for it; the 0.6.0 review also found several suggestions already done (Jona's learning of 2026-11-17).

In the code: IflowIndex.otherValues; Platform.mappedValue and warnings(); platform.ts valueMappingIssues; XsdView.svelte useXsltOutput.
- The e2e looks for `.wu table.params`; a second table with that class makes the locator ambiguous. The new table is `table.vars`.
- XPath `$name` reads (Router, Content Modifier XPath rows) are not listed.

In the code: IflowIndex.variables, endpoints, linkList; IflowVariablesTest with resources/iflow-links; WhereUsedView.svelte varTable, ends.
- `setHeaders` does not have the problem: Camel's DefaultMessage keeps or copies the given map.

In the code: MessageSupport.setProperties; ScriptRunnerTest.setPropertiesWithTheExchangesOwnMapKeepsItsEntries; IflowIndex.endpoints.
- groovy-lang.org answered 503; the release notes were read from the apache/groovy-website repository.
- The switch check blanks strings and comments but not slashy strings.

In the code: ScriptRunner.lint, MOVED_NAME, movedTo, defaultBeforeCase, blankStringsAndComments, movedClassHint.
- A wildcard import covers no subpackage: `import groovy.xml.*` does not import groovy.xml.slurpersupport.GPathResult.

In the code: ScriptRunner.MOVED_NAME, imported, movedClassHint; test movedNameHintsLookAtEachClass.
- Check a DOMPurify fix in the built bundle (grep dist/assets for the version string), not in `npm ls`.
- When Monaco is updated, check that domSanitize.js still imports './dompurify/dompurify.js'; otherwise the alias silently stops applying.
- Camel 3.14.7 has CVE-2025-27636 and CVE-2025-29891 (the header filter of incoming Camel endpoints); the engines have no Camel endpoints, so they are not reachable.

In the code: app/vite.config.ts resolve.alias; app/package.json dompurify and overrides; engine/groovy-v2/pom.xml jackson-bom; licenses/README.md.
- The manual test list (docs/manual-test.md) had no rows for a release's new features until checked; add rows when a feature lands, not at release time.

In the code: probes/probe-message.groovy; probes/baseline-simulator/probe-message.groovy.json; probes/README.md step 10; plan Q-G7.
- cargo test does not rebuild the main binary; run cargo build before mcp-smoke or a manual MCP check, or the old binary answers.

In the code: IflowIndex.variables / endpoints / read, IflowVariablesTest (fixture iflow-links), WhereUsedView.svelte, tools.rs where_used.
- groovy.mjs 4b4 fakes iflow.index links and iflow.search warnings through page.route; it failed on the old UI (R01: 0 rows, R02: warning lost) and passes now.
- groovy.mjs 4b4 waits for the held index request to reach its hold point before releasing it, then for the visible text, not a fixed timeout.

## Tried and ruled out
- A user's screenshot (Windows, dark theme, ~48k-line input, Live on, six runs in History) showed the XSLT output body in plain grey. In browser mode on Chromium the output was coloured in every case tried: light and dark theme, a 48,000-line input with `indent="yes"`, five Live previews in a row, and switching the output method text -> xml -> json -> xml.
- Monaco's own switch-off for tokenization is far away: 20 MB or 300,000 lines (TextModel.LARGE_FILE_SIZE_THRESHOLD / LARGE_FILE_LINE_COUNT_THRESHOLD).
- Right after the first run the output is uncoloured for about 300 ms, while Monaco loads and runs the XML tokenizer; that is normal, not the bug.
- Theme, Live previews, switching the output method and a large output pushed into an existing editor: all stay coloured, so they reproduce nothing. The bug needs the editor to be created with the large text: the first result, a result after an error, or switching the output tab back to Body.
- monaco.editor.createModel has no creation options, so largeFileOptimizations cannot be turned off per model there.
- Saying whether headers or properties cross a ProcessDirect call: no source checked yet, so the app only shows the link.
- Java 8 -> 21 rules: 1.x and 2.x both run on Java 21 on a tenant (F48), so they are no difference between the steps.
- A rule for Date.format / Date.parse (moved to groovy-dateutil in Groovy 2.5): a 2.x tenant has groovy-dateutil (F50), so it works.
- Rules for other listed changes (intersect with a closure, -0.0, JavaBean naming, private fields in closures): not recognisable from the text without false alarms.
- F06 (otherValues grows n × (n−1)) was left for a later release: it changes the index contract for Java, the tab and MCP. Recorded in plan §10.
- Raising Camel 3.14.7 for its advisories: it is the tenant's version; SECURITY.md now says so and what the engines do not expose.
