---
title: "An agent's client may never show the model the server instructions, so what it must know stands in the tool descriptions"
author: Root
date: 2026-12-22
branch: claude/admiring-bell-ux7bwr
id: l-6aa010c4
scope: repo
status: active
src: agent
touches:
  - CHANGELOG.md
  - README.md
  - app/src-tauri/src/mcp/tests.rs
  - app/src-tauri/src/mcp/tools.rs
  - docs/README.md
  - docs/manual-test.md
  - docs/mcp.md
  - docs/plan.md
  - docs/user-guide.md
  - app/src-tauri/src/engine.rs
---

## Decided
- The user, 2026-12-22: also cover the Hermes and Antigravity desktop apps and Hermes on a VPS. There the MCP server runs on the machine the agent runs on, so docs/mcp.md gives a source build for Linux. The recipe was built from a fresh clone and driven by Hermes' client without a display.
## Watch out
- That recipe uses a debug build on purpose: only a debug build finds the checkout's engine jars (repository_dirs in app/src-tauri/src/engine.rs). A release build needs CPIWB_ENGINE_DIR, which Hermes passes on only if the entry's env names it.
