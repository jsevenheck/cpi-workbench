---
title: "The derived XSD is a checked draft of our own: sequence unless samples disagree, one namespace, samples read as text only"
author: Claude
date: 2026-12-21
branch: claude/admiring-bell-ux7bwr
cost: { minutes: 12, tokens: 256948 }
id: l-5d99a4da
scope: repo
status: active
src: agent
touches:
  - CHANGELOG.md
  - app/e2e/smoke.mjs
  - app/scripts/mcp-smoke.mjs
  - app/src-tauri/src/mcp/mod.rs
  - app/src-tauri/src/mcp/tests.rs
  - app/src-tauri/src/mcp/tools.rs
  - app/src/components/XsdView.svelte
  - app/src/lib/store.svelte.ts
  - docs/architecture.md
  - docs/manual-test.md
---

## Decided
* XSD from sample XML (0.10.0 candidate, user asked to proceed 2026-12-21): own small inferrer, not Trang/XMLBeans (old or large, would have to build as native image). Local (nested) declarations per element path, so equal names in different places keep their own structure.
* Rules: required unless a sample lacks it; repeatable (unbounded) only if a sample repeats it; types integer/decimal/boolean/date/dateTime else string, leading zeros stay string; child order merged across samples as a sequence, contradicting order or A B A gives a repeating choice with a warning; one namespace per schema (root's namespace qualified, or namespaced root with unqualified children as SAP PI messages do); xsi:nil gives nillable, other namespaced attributes an anyAttribute with a warning.
* The draft is validated against every sample before it is returned; a failure is an error, never silent.
* Samples with a DOCTYPE are refused: the inferrer reads nothing but the text.
* The app opens the draft unsaved (no path), so Save never overwrites the open schema file; MCP derive_xsd is read-only and saves nothing.

## Watch out
* The 0.9.0 release run's macos-26 job waited 15 min without a runner and ended "cancelled", which skips desktop, e2e and release; rerun-failed-jobs restarts it.

In the code: engine/xml XsdInfer.java, XmlEngine xsd.infer (paths: files or folders' .xml, at most 500 samples); store.svelte.ts deriveSchema, ask(..., optional); mcp/tools.rs derive_xsd.
