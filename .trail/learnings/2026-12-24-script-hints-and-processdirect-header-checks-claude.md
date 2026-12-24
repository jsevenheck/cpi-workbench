---
title: "Script hints and ProcessDirect header checks say only what SAP's public documentation says, and leave the rest open"
author: Claude
date: 2026-12-24
branch: claude/pensive-hypatia-b1humy
cost: { minutes: 20, tokens: 329605 }
id: l-facef385
scope: repo
status: active
src: agent
touches:
  - docs/plan.md
---

## Decided
- The user, 2026-12-24: the first two items for the release after 0.10.0 are SAP's upgrade readiness checks in the Groovy lint and whether headers and properties of a ProcessDirect caller arrive in the called iFlow.
- SAP's documentation answers the open question on ProcessDirect: a header crosses only if the called iFlow's Allowed Header(s) name it, a property never (but SAP_SAPPASSPORT). No probe was needed first.
- Three answers, not two: "may not arrive" where SAP leaves it open (upper/lower case, spaces in the setting, headers the runtime keeps anyway). A wrong "does not arrive" would send the user looking in the wrong place.
- Only direct callers and only names the called iFlow does not set. The way back from the called iFlow is not judged: SAP does not describe it.
- Unsupported class groups are warnings; Camel is a hint only, because SAP means selected classes and lists them only in SAP Note 3645155, which needs a login.
- Unused imports are one hint per script, not one per line: SAP's own script template imports java.util.HashMap, so nearly every script has one.

## Watch out
- help.sap.com pages are empty to a fetcher and SAP Community answers 403. The same SAP Help pages are readable as Markdown in the public GitHub repository SAP-docs/btp-integration-suite (docs/ci/index.md is the index).
- The lint reads text: slashy strings had to be recognised, else a quote or // in a regular expression blanks the rest of the line and an import looks unused.

In the code: ScriptRunner.upgradeReadiness, IflowIndex.fromCallers and headerCrosses, docs/plan.md F70, F71, Q-PD1, S58.
