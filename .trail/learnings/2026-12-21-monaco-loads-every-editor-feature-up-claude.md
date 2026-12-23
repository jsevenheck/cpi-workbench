---
title: "Monaco loads every editor feature up front; dependency updates take the newest release at least two weeks old, also in the Cargo lockfile"
author: Claude
date: 2026-12-21
branch: claude/admiring-bell-ux7bwr
cost: { minutes: 107, tokens: 3468231 }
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
- The owner, 2026-11-24: the start screen offers Import iFlow next to Open folder. Pick the zip, then a save dialog names the new project folder; the engine creates it (createDirectory, so an existing folder is refused, never initialized). A failed import leaves the new project open with the error and deletes nothing. The MCP import still needs an open project.
- The owner, 2026-11-24: an empty Where used search shows the overview of addresses, credentials, queues, keys and files, then the parameters; no Search/Parameters switch.
- `$name` counts as a read of the header, else the property, only in those three places: the evidence (F39 and the fidelity row "XPath variables") covers nothing else. Listed under the kind the iFlow sets; a Content Modifier's Delete is not a set.
- The user, 2026-12-22: an agent in Claude Desktop must be able to check the scripts and mappings it writes in the chat without a configured folder.
- Without --project, --workspace or CLAUDE_PROJECT_DIR the server creates a temporary project per session and deletes it at the end. The working directory counts only when it looks like a CPI Workbench project.
- The user, 2026-12-22: the documented agents are Claude (Desktop and Code), ChatGPT desktop / Codex, Hermes Agent and Google Antigravity / Gemini CLI, all in 0.10.0.
- Hermes Agent 1.0.8 reads only the capabilities from the MCP handshake; the instructions text never reaches the model. project_info's description therefore says that code written in the chat needs no project. A test holds it.
- The docs state which clients were really tried, with version, and what was not tried.
- A temporary MCP project left by a killed server is deleted by the next start without a folder: a lock file beside the folder is free once its server is gone (temporary_project, delete_abandoned in app/src-tauri/src/mcp/mod.rs). Codex CLI 0.179.0 kills its servers even on a clean exit, so every session left a folder, possibly with an imported iFlow.
- The owner, 2026-12-22: releases carry a Linux package again (dropped 2026-11-11 after an outage of the Ubuntu mirrors), mainly for agents on a VPS.
- Only a .deb for x64, built on ubuntu-24.04: a binary needs at least the glibc it was built against, so this one installs on Ubuntu 24.04, 26.04 and Debian 13. Checked on all three with mcp-smoke.mjs.
- Standard runners are free for public repositories, so the third desktop job costs nothing.
- The owner, 2026-12-23: the macOS engine tests run on Intel, because GitHub is short of Apple Silicon runners. From 2026-11-24 to 2026-12-23, 26 of 118 macOS jobs got no runner (15 engine tests, 11 installer builds). A failed engine test job also blocks the Windows and Linux installers and the UI tests.
- The installer build stays on Apple Silicon: native-image cannot cross-compile.

## Tried and ruled out
- `cargo update -p tauri --precise 2.13.0` alone: tauri-plugin-dialog 2.8.4 pins tauri-utils ~2.10, so the tauri family has to move together.
- A folder picker with "New folder" for the import: picking an existing folder such as Downloads by mistake would import there.
- Listing every setting of every iFlow by default: thousands of rows for a package.
- Listing it for Splitter, Gather and Message Digest too (first version on this branch): no source shows CPI resolves it there, the simulator does not either, and the import cannot read the digest's filter at all (F62).

In the code: IflowIndex.variables, xpathVariables
- Only inline sources, no project: includes, platform data and iFlow import would still fail.
- Keeping any working directory as the project: Claude Desktop starts servers in a folder that is none.
- A temporary project in a workspace without an open project: a save would land in the temp folder instead of the workspace unnoticed, so files still need open_project there.

In the code: mcp/mod.rs folder_from, temporary_project, Server::in_temporary; mcp-smoke.mjs checks it on the release build.
- Hermes from PyPI: it still has 0.19.0. Version 1.x is installed from the tag in its GitHub repository.
- Blog posts for Antigravity's config path: they name three different ones. Google's MCP page and `agy mcp add` agree on ~/.gemini/config/mcp_config.json.
- Deleting leftovers by age: a server under a messaging gateway can run for weeks.
- ubuntu-latest (26.04 since autumn 2026): the package would not be usable on 24.04.
- ubuntu-22.04 as before, which would add Debian 12: GitHub retires that runner in April 2027.
Ruled out from research, not tried here:
- An older macOS on Apple Silicon: users report the same failures there.
- The larger paid Mac runners: they need an organization on a Team or Enterprise plan.

## Watch out
- Tauri 2.13 moves the Linux build from gtk-rs 0.18 to 0.19 / 0.22; the GTK/WebKit dev packages that built 0.18 build it too.
- Updating the tauri family with `cargo update -p …` pulls the newest compatible crates, some younger than two weeks. Compare old and new lockfile, look up each changed crate's date on crates.io and pin with `--precise`; pin the tauri crates in dependency order (tauri, tauri-runtime-wry, tauri-runtime, tauri-build, then tauri-codegen and tauri-utils), else cargo refuses.
- When updating Monaco, compute what workers.js reaches transitively beyond the app's imports (a direct-import diff misses `features/*/register.js` wrappers).

In the code: app/src/lib/monaco.ts, app/vite.config.ts, app/package.json, app/src-tauri/Cargo.lock
- These stood in the learning on Monaco 0.57, which was replaced on 2026-12-21 for its dependency part only. Before replacing a learning, check it for decisions on other subjects.

In the code: ProjectFiles.open (`create`), pickNewFolder in engine.ts, importIntoNewProject in store.svelte.ts, WhereUsedView.svelte
- Hermes passes a filtered environment to MCP servers. LOCALAPPDATA, TEMP, TMP and SYSTEMROOT are let through; a new environment variable the server relies on would not be.
- Hermes runs MCP tools without asking unless the entry says `trust: untrusted`.
- A client can be checked without a model or account: `hermes mcp test`, `claude mcp list`, `gemini mcp list` (trusted folder), and for Codex the app-server requests mcpServerStatus/list and mcpServer/tool/call. `agy mcp list` does not connect.

In the code: app/src-tauri/src/mcp/tools.rs, mcp/tests.rs tool_definitions_follow_the_spec, docs/mcp.md
- If the Ubuntu mirrors are down, the job's apt steps fail after 20 minutes and a release waits: re-run the job.
In the code: .github/workflows/build.yml, docs/install.md, docs/mcp.md
- Intel runners fail this way too, reportedly less often. The installer build can still miss its runner, and a release waits for it; re-run the failed jobs.
- The jar tests no longer run on Apple Silicon.
- GitHub staff announced more Macs for January 2027 and roughly normal service over January and February (community discussion 211885). Reconsider then.

In the code: .github/workflows/build.yml, engine-tests matrix `macos-26-intel`, desktop matrix `macos-26`; docs/building.md, CI and installers.
