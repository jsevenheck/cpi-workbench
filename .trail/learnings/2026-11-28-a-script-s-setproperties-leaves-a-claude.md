---
title: "A script's setProperties leaves a null value out as setProperty does, an assumption until a tenant shows otherwise"
author: Claude
date: 2026-11-28
branch: ccr-28ad8cbd-y1wrjm
cost: { minutes: 2, tokens: 3313 }
id: l-abb70199
scope: repo
status: active
src: agent
---

## Decided
- `message.setProperties(map)` with a null value threw a NullPointerException (Camel's property map is a ConcurrentHashMap, `putAll` rejects null). It sets each entry through Camel's `setProperty`, which removes a property set to null, as a single `setProperty(name, null)` already did. fidelity.md labels it as an assumption in its own row, so the flow steps' basis is not lowered.
- The null-property warning from a successful Camel Simple evaluation (Router, Filter, Splitter, Converter) goes into the step's diagnostics once, in flowcalls.ts and mcp/flow.rs alike.

## Watch out
- SAP's implementation might throw instead. A tenant probe with `setProperties([a: '1', b: null])` settles it; then adjust the behaviour and the fidelity row.
- The Saxon `QName.getNamespaceURI` deprecation warnings cannot be fixed in the shared XML sources: Saxon 9.9 has no `getNamespaceUri()`; a fix needs the per-version glue in `engine/xml/src/saxon12`.

In the code: MessageSupport.setProperties; runStep in flowcalls.ts and run_step in mcp/flow.rs; testdata/flow-parity/*-null-property.json.
- The desktop app (WebView2) was not tried. Switching the output tab or the Diff checkbox recreates the editor: if that brings the colours back, look at the update path of an existing editor rather than at the language.
- The Flow Steps tab shows result bodies as plain `<pre>` on purpose; it was never a Monaco editor.

In the code: XsltView.svelte outLanguage (only outputMethod `text` gives plaintext, `json` gives json); Editor.svelte create() and the setModelLanguage effect. Reproduction: engines with `serve --http 7777 --ui app/dist`, Playwright with colorScheme 'dark', input pasted through the clipboard (insertText of 1 MB is far too slow).

## Tried and ruled out
- A user's screenshot (Windows, dark theme, ~48k-line input, Live on, six runs in History) showed the XSLT output body in plain grey. In browser mode on Chromium the output was coloured in every case tried: light and dark theme, a 48,000-line input with `indent="yes"`, five Live previews in a row, and switching the output method text -> xml -> json -> xml.
- Monaco's own switch-off for tokenization is far away: 20 MB or 300,000 lines (TextModel.LARGE_FILE_SIZE_THRESHOLD / LARGE_FILE_LINE_COUNT_THRESHOLD).
- Right after the first run the output is uncoloured for about 300 ms, while Monaco loads and runs the XML tokenizer; that is normal, not the bug.
