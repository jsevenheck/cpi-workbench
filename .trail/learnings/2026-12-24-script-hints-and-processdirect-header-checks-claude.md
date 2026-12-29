---
title: "Script hints and ProcessDirect header checks say only what SAP's public documentation says, and leave the rest open"
author: Claude
date: 2026-12-24
branch: claude/pensive-hypatia-b1humy
cost: { minutes: 107, tokens: 2826213 }
id: l-facef385
scope: repo
status: active
src: agent
touches:
  - docs/plan.md
  - CHANGELOG.md
  - app/e2e/groovy.mjs
  - app/src-tauri/src/mcp/tests.rs
  - app/src-tauri/src/mcp/tools.rs
  - app/src/components/WhereUsedView.svelte
  - app/src/lib/whereused.ts
  - docs/manual-test.md
  - docs/mcp.md
  - docs/status.md
---

## Decided
- The user, 2026-12-24: the first two items for the release after 0.10.0 are SAP's upgrade readiness checks in the Groovy lint and whether headers and properties of a ProcessDirect caller arrive in the called iFlow.
- SAP's documentation answers the open question on ProcessDirect: a header crosses only if the called iFlow's Allowed Header(s) name it, a property never (but SAP_SAPPASSPORT). No probe was needed first.
- Three answers, not two: "may not arrive" where SAP leaves it open (upper/lower case, spaces in the setting, headers the runtime keeps anyway). A wrong "does not arrive" would send the user looking in the wrong place.
- Only direct callers and only names the called iFlow does not set. The way back from the called iFlow is not judged: SAP does not describe it.
- Unsupported class groups are warnings; Camel is a hint only, because SAP means selected classes and lists them only in SAP Note 3645155, which needs a login.
- Unused imports are one hint per script, not one per line: SAP's own script template imports java.util.HashMap, so nearly every script has one.
The user asked (2026-12-24) for a critical check whether a read-only Message Mapping view makes sense. It does not for now: the format can be read, but in SAP's 141 public mappings only about 3 % of the target fields hold a function, the rest is mostly same-name copies, and the tenant's editor already shows and simulates them. The check found a real gap instead, which the user then asked to close: Where used ignored mappings, so a header or property read only in a mapping looked unused (39 of 53 such names in SAP's exports).
In the code: `MappingVariables.java`, called by `IflowIndex.variables`; evidence F72 / S59 in `docs/plan.md`. A name that cannot be followed is listed as *Not read* rather than left out.
- The user, 2026-12-24/25: no new features before the app has been used for a while; the release after 0.10.0 gets a full check of the whole app, and what it finds is fixed in that release.
- Code and data files lose a leading byte order mark, message bodies keep it: a script on a tenant would see it in the body, and nobody has checked what CPI does with it.
- A schema with errors of its own rules is refused, although Java's factory carries on when an error handler only collects. That limit of 5,000 nodes in Java's parser is explained, not lifted: whether a tenant has it is unknown.
- What found the bugs was running all of SAP's public exports, scripts and schemas through the engines and comparing, more than reading the code: ZIP entries without compression, byte order marks, schemas with errors.
- A skill file for coding agents (the user's request, 2026-12-28), short, without repeating the tool descriptions. It asks for evidence per step (tool and runId), because a skill cannot enforce tool use and a table makes a skipped run visible.
- The user, 2026-12-28: agents such as Claude Code already generate iFlow folders and ZIPs on their own, without instructions on the format. So the skill does not forbid archives and does not describe the format; it has the agent check its own ZIP with import_iflow, iflow_diagram and runs of the imported steps.
- SAP's design guidelines page could not be read (it renders only with scripts), so the skill links it and marks its own rules as not SAP's wording.
- From another agent session the user quoted (2026-12-28), which built iFlows without the workbench by copying the layout and versions of exported SAP artefacts. After a tenant test its approach was rebuilt, among other things on the 2.x script step. So the skill treats 1.x and 2.x as different steps and forbids writing archive structure or versions from memory.
- The user forwarded another agent session's report (2026-12-29) about tenant tests of its iFlows. Taken into the skill: no spaces in sender or receiver names (the editor reports an error), a script in an exception subprocess must not throw, ask for the caller's timeout on long synchronous flows, template a 2.x step on one created in the editor. Its project's details stay out.
- The user, 2026-12-29: change the error for message.exchange; the skill must not push an agent into testing every step type or into a loop over one the workbench does not support; an iFlow delivered as an importable ZIP is wanted.
- The learning of 2026-11-28 ruled out saying whether headers or properties cross a ProcessDirect call because no source had been checked. That one point no longer holds: SAP's public documentation was checked (plan F70) and Where used reports arrives yes, no or unknown, at the user's request. Everything else in that learning still holds, which is why it is not replaced.
- A 2.x script's ProcessDirect call is answered only with what the run is given (body or error per address); without one it stays unsupported. message.exchange has context.name only, with a fixed fallback name when the script is in no iFlow.
- No tool that zips artifacts yet: the user asked to describe the archive layout in the agent skill first. Editing project files needs no new tool or lock either; the skill says to use save_file.
- The user decided (2026-12-29) against a zip tool in the MCP server: a coding agent zips artifacts itself.
- The skill targets coding agents with a shell and file access. In a plain chat it delivers sources and editor settings, not ZIPs. The MCP tools stay the same for every client.
- A test session hit "Unsupported type" from messageFrom. Maps, lists and sets of plain values and GStrings are now carried; another object is left out and reported as notCarried, so one odd property does not stop the chain.
- The agent instructions state that they go with 0.11.0 or later, because a test session ran new instructions against an older server and reported missing arguments as defects.

## Watch out
- help.sap.com pages are empty to a fetcher and SAP Community answers 403. The same SAP Help pages are readable as Markdown in the public GitHub repository SAP-docs/btp-integration-suite (docs/ci/index.md is the index).
- The lint reads text: slashy strings had to be recognised, else a quote or // in a regular expression blanks the rest of the line and an import looks unused.

In the code: ScriptRunner.upgradeReadiness, IflowIndex.fromCallers and headerCrosses, docs/plan.md F70, F71, Q-PD1, S58.
The same elements come with and without the namespace `urn:sap-com:xi`; a reader that ignores this silently misses most files (the first statistics were wrong for that reason). Four files keep the content as a ZIP in a ZIP, Base64 partly without padding.
`cargo test` without staged sidecars needs `TAURI_CONFIG='{"bundle":{"externalBin":[],"resources":[]}}'`.
- An engine started under Linux without a UTF-8 locale cannot name a file with an umlaut, and one such file fails the whole project list. The shell sets one; engines started by hand for the browser tests need LC_ALL=C.UTF-8.
- An error's file name from the XML engines is a URI: compare it decoded, or names with spaces and umlauts never match.
- The slow-upload test of the HTTP server can fail when Maven runs beside other heavy jobs; alone it passes.

In the code: IflowImport.stage, TextFiles.withoutBom, XsdStep, namesFile in app/src/lib/paths.ts, utf8_locale in app/src-tauri/src/engine.rs.
- A local import only shows the workbench can read the ZIP. No agent-written ZIP has been uploaded to a tenant.
- Tried with headless Claude Code only; not in Codex or Hermes.

In the code: skills/cpi-iflow/SKILL.md; a test in app/src-tauri/src/mcp/tests.rs requires every tool name in it; docs/mcp.md "Skill for agents".
- That report is the other session's own account; nothing of it was checked here. What the skill says about the simulator (v2 import, ProcessDirectService not simulated) was checked in the engine sources.

In the code: skills/cpi-iflow/SKILL.md.
- Second-hand: none of it was seen on a tenant in this repository.
- That session's 2.x scripts read message.exchange. A tenant has the v2 Exchange class (fingerprint of 2026-11-09), the simulator does not, and such a script fails with a MissingPropertyException instead of UnsupportedInSimulator.

In the code: skills/cpi-iflow/SKILL.md; engine/groovy/src/api-v2 Message.
- message.exchange is still not simulated: the members of the tenant's Exchange class are not published.

In the code: getExchange() in engine/groovy/src/api-v2 Message; hard rule 5 in skills/cpi-iflow/SKILL.md.
- It follows the documentation, not a tenant (Q-PD1).

In the code: app/src/lib/whereused.ts; IflowIndex in engine/core.
- The tenant facts behind context.name and invokeProcessDirect are the user's report, not tested by us.

In the code: Message.java (api-v2) getExchange/invoke, ScriptRunner processDirect and iflowId, skills/cpi-iflow/templates (not verified on a tenant), docs/plan.md F73.
- That a chat failed where a coding agent in an editor succeeded is one anecdote each; the cause was not established, and the coding agent's untested result needed a rebuild after the tenant round.
- Per Anthropic's docs the desktop app's Code tab also loads the chat's server config, so a fixed project folder there applies to coding sessions too. Not tried.

In the code: skills/cpi-iflow/SKILL.md "What this needs", docs/mcp.md Claude Code and chat sections.
- Whether a 2.x script needs a package line is unknown; public sources have both forms.

In the code: TypedValue writeList/readMap, mcp tools.rs carried(), docs/fidelity.md.

## Tried and ruled out
Claiming a market gap ("no tool reads .mmap offline"): a GitHub code search for `UsedFuncLib` shows several projects with a parser of their own.
Counting mapping files without looking at the steps: 16 mappings in the exports are used by no step, so 9 names first counted as missing are rightly not listed.
- Checking ZIP duplicates while unpacking through java.util.zip.ZipFile: it finds data by entry name, so the first of two equal names gets the other's bytes and fails as a checksum error. The names are checked before anything is read.
- Response headers on a given ProcessDirect answer: the published Payload interface has getContent() only, so a script could not read them. The run refuses the field instead of ignoring it.
- A build_zip MCP tool was started and removed for the reason above.
- Carrying Long or Double inside a collection: JSON gives another class back, so such a collection is not carried.
- More iFlow templates from public examples (HTTP receiver with OAuth2, ProcessDirect sender): unverified property sets would raise the import risk; wait for tenant exports.
