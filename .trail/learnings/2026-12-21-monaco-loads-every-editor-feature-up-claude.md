---
title: "Monaco loads every editor feature up front; dependency updates take the newest release at least two weeks old, also in the Cargo lockfile"
author: Claude
date: 2026-12-21
branch: claude/admiring-bell-ux7bwr
cost: { minutes: 14, tokens: 149526 }
id: l-7100c1cf
scope: repo
status: active
replaces: l-000204aa
src: agent
touches:
  - app/src/components/WhereUsedView.svelte
  - CHANGELOG.md
  - docs/mcp.md
  - docs/plan.md
  - docs/status.md
  - docs/user-guide.md
  - engine/core/src/main/java/io/cpiwb/core/IflowIndex.java
  - engine/core/src/test/java/io/cpiwb/core/IflowVariablesTest.java
  - app/src-tauri/src/mcp/tests.rs
  - app/src-tauri/src/mcp/tools.rs
---

## Decided
- Carried over from 2026-11-23: the app imports `monaco-editor/editor`, the language registers, `features/register.all` and the extra contributions that Monaco's `internal/common/workers.js` loads with the first JSON model, so every editor has the same features. The owner's rule: the newest stable release at least two weeks old; a younger patch release only when it fixes an advisory that `npm audit` or `cargo audit` reports.
- 2026-12-21 (0.10.0): Monaco 0.58.0, Svelte 5.60.2, Tauri 2.13.0 (crate, CLI, API), tauri-build 2.8.0, the dialog plugin 2.9.0. Monaco 0.58's workers.js adds one contribution: `editor/contrib/structuralDiff/common/structuralDiff.contribution`, now imported in monaco.ts.
- TypeScript stays on 6: svelte-check accepts TypeScript 7 (`^7.1.0`) from 4.8.x, released 2026-12-15, younger than two weeks on 2026-12-21. Take TS 7 together with svelte-check 4.8 once both pass the rule.
- The DOMPurify alias in vite.config.ts still matches Monaco 0.58's import (`./dompurify/dompurify.js`, now DOMPurify 3.4.17 inside Monaco); the bundle carries 3.5.0.

## Tried and ruled out
- `cargo update -p tauri --precise 2.13.0` alone: tauri-plugin-dialog 2.8.4 pins tauri-utils ~2.10, so the tauri family has to move together.

## Watch out
- Tauri 2.13 moves the Linux build from gtk-rs 0.18 to 0.19 / 0.22; the GTK/WebKit dev packages that built 0.18 build it too.
- Updating the tauri family with `cargo update -p …` pulls the newest compatible crates, some younger than two weeks. Compare old and new lockfile, look up each changed crate's date on crates.io and pin with `--precise`; pin the tauri crates in dependency order (tauri, tauri-runtime-wry, tauri-runtime, tauri-build, then tauri-codegen and tauri-utils), else cargo refuses.
- When updating Monaco, compute what workers.js reaches transitively beyond the app's imports (a direct-import diff misses `features/*/register.js` wrappers).

In the code: app/src/lib/monaco.ts, app/vite.config.ts, app/package.json, app/src-tauri/Cargo.lock
