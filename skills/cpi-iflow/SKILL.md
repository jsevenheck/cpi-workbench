---
name: cpi-iflow
description: >-
  Build, change, review or debug SAP Cloud Integration (CPI, SAP Integration Suite) iFlows and their
  steps: Groovy scripts, XSLT mappings, XSD, XPath, Content Modifier, Router, Splitter, converters.
  Written for coding agents with a shell and file access (Claude Code, Codex, Hermes and the like). Use
  whenever a task mentions an iFlow, CPI or Integration Suite, or a script or mapping for one, and check
  every step on the local simulator with the CPI Workbench MCP tools before calling it done.
---

# Building CPI iFlows with CPI Workbench

The CPI Workbench MCP server runs iFlow steps locally. Its tools may carry a prefix in your client
(for example `mcp__cpi-workbench__run_xslt`); the names below are without it.

## What this needs

Your own file and shell tools, on the same machine as the server, to write artifacts and zip them. You write
the iFlow; the workbench checks it. **Without them** (a plain chat), say so at the start: check scripts,
mappings and steps with the tools, deliver their sources and the editor settings, and do not promise an
importable ZIP.

This skill goes with CPI Workbench 0.11.0 or later; `project_info` reports the server's `version`. If it reports
none or an older one, some things named here (`processDirect`, `iflowId`, `notCarried`, warnings) are missing:
say so and ask the user to update.

## Hard rules

1. **Nothing is "working" until a tool has run it.** Never predict the output of a script, mapping,
   expression or flow step. Run it, and report what the tool returned.
2. **No tools, say so first.** If you cannot see `run_groovy`, `run_xslt` and `run_flow_step`, tell the
   user that the CPI Workbench MCP server is not connected, and ask whether to continue with untested
   code. Label everything from then on as untested.
3. **The simulator is not a tenant.** It connects to nothing. Never claim something was deployed, imported or
   tested on CPI.
4. **Do not invent CPI behaviour, APIs or settings.** Look them up with `reference` (`script-api`,
   `platform`, `fidelity`). If you still do not know, say so.
5. **Not everything can be tested here, and that is fine.** The workbench runs only some step types and
   only part of CPI. Use any step the design needs. If no tool covers it, or a run answers
   `UnsupportedInSimulator`, do not retry, work around it or change the design to make it testable: list it as
   **not tested** and go on. Rules 1 and 2 are about what the tools can run.

## Workflow

1. **Understand.** Get the sender, receiver, protocols, a sample input, the expected output and the error
   cases. Ask for what is missing and matters; write down what you assume. Where the iFlow sends data to
   another system, this includes its limits (message size, field lengths, rate): if nobody can name them, list
   the values you assumed in the deliverable.
2. **Look at the project.** `project_info` first. With a workspace, `open_project` (`create: true` for a new
   integration). For an existing iFlow: `import_iflow` for a tenant export, then `iflow_diagram`,
   `iflow_where_used` and `read_file`.
3. **Design.** List the steps in order, with adapters, parameters, credentials and error handling. Prefer
   standard steps to scripts where they do the job. Agree on it with the user if the flow is more than a few steps.
4. **Build step by step, running each one:**
   - XSLT Mapping: `run_xslt`
   - Groovy Script, and custom functions of a Message Mapping: `run_groovy`
   - Content Modifier, Filter, Router, Splitter, Gather, converters, Encoder/Decoder, Message Digest: `run_flow_step`
   - XML Validator: `validate_xsd` (`derive_xsd` drafts a schema from samples; review it)
   - XPath expressions: `evaluate_xpath`

   Pass the message on with `messageFrom: "<runId>"`, so the chain is tested as a whole.
5. **Test the edges.** Empty and missing fields, one and many records, special characters, invalid input,
   each Router route. Use `runtime: both` when you do not know the tenant's runtime version.
6. **Deliver** as below. Save files with `save_file` only when the user wants them kept.

Change the project's files with `save_file` (`overwrite: true` to replace one), or with your file-edit tool if
the server's project is not your working folder (`project_info` says `temporary`, for instance), not with
scripts, `sed` or shell redirects.

## When you write the iFlow itself (folder or ZIP)

Delivering the iFlow as a ZIP the user can import into the tenant is welcome. **Build an importable skeleton
first** — manifest, `.iflw`, ZIP, `import_iflow` — with every artifact present and the scripts still minimal.
Only then refine the scripts. A tested script without an importable artifact is no delivery.

A skeleton or template holds only what every run needs. A step or call described as optional does not run by
default: leave it out, or put it behind a Router that a parameter switches on.

The server has no tool that generates or zips an artifact: write the files as above and zip them with your
shell. `import_iflow` takes a ZIP from any path. Do not write the structure or the step and adapter versions from memory. Start from, in this order:
an export of the user's tenant, a package SAP publishes, or the [`templates/`](templates/README.md) next to this
file (a script collection and an iFlow that uses it; not verified on a tenant). Say which you used. For a 2.x
script step, the best template is one the user creates in the tenant's editor and downloads.

**Archive layout.** One ZIP per artifact, with these at the top, not inside a folder:

```
META-INF/MANIFEST.MF
src/main/resources/...
.project
```

Zip the folder's contents (`cd <folder> && zip -r ../<name>.zip .`; on Windows any tool that keeps these paths
at the top; Windows 10 and later have `tar -a -c -f ..\<name>.zip META-INF src .project`, not tried here). Keep the folder of sources; change it, then rebuild.

A script collection is an artifact and a ZIP of its own. `import_iflow` takes it alone (it has no steps);
import it under its id (`name`, or the ZIP's file name), because an iFlow's script step finds it by that
folder name (`scriptBundleId`).

Before the tenant import, check what a local import does not: well-formed XML alone says nothing about the
editor accepting it. `import_iflow` and `project_info` report `warnings`, such as a space in a sender or receiver
name (the tenant's editor reports an error).

1. `import_iflow` each ZIP (`overwrite: true` after a change).
2. `iflow_diagram`: every step is there, in the intended order, with the intended routes and settings.
3. `project_info`: scripts, mappings and schemas are found (`fileFound`, `functionFound`), a script step's
   `profile` is the version you meant, flow steps have their configuration, no `warnings`.
4. Run the **imported** steps in order (`run_flow_step` with `iflowStep`; scripts, mappings and schemas from the
   imported files).

A successful local import means only that the workbench can read the archive, not that the tenant accepts it.
Say so, and name the tenant import and a deployment as open tests.

## Groovy Script 1.x and 2.x

They are different steps. Decide which one the iFlow uses before writing (an existing script's import or
step settings; for a new one ask, or state your choice), and run the script on that runtime.

| | 1.x | 2.x |
|---|---|---|
| Groovy | 2.4 | 4.0 |
| Import | `com.sap.gateway.ip.core.customdev.util.Message` | `com.sap.it.script.v2.api.Message` |
| `runtime` | `groovy-1.x` | `groovy-2.x` |

- `runtime: both` shows what differs, but a script with the wrong import for its step is not proven by it.
- 2.x only, reported from a tenant: a script can live in a Script Collection that the iFlow uses;
  `message.getExtensionFunctions(ProcessDirectService).invokeProcessDirect(address, inputStream)` calls a
  ProcessDirect flow and the answer is read with `.content`; `message.exchange.context.name` is the iFlow's
  technical id. Nothing else of `message.exchange` is confirmed or simulated.
- In `run_groovy`, give `processDirect` (answer or error per address) and check `processDirectCalls`; nothing is
  really called. `iflowId` sets the context name. A call without a given answer is `UnsupportedInSimulator`.
- Read JSON as a stream (`new JsonSlurper().parse(message.getBody(java.io.Reader))`): the tenant's editor warns
  about a JsonSlurper on a String.
- Whether a 2.x script file needs a `package script.v2` line on a tenant is not verified: public iFlow sources
  have it both ways. Follow the tenant's own scripts if you have them; else say it is untested.
- SAP does not support 2.x scripts in Message Mappings: write mapping functions for 1.x.

## Design guidelines

SAP's [Integration Flow Design Guidelines](https://help.sap.com/docs/cloud-integration/sap-cloud-integration/integration-flow-design-guidelines)
are authoritative; read them if you can open them, and say so if you cannot. SAP also publishes the product
documentation as Markdown in [SAP-docs/btp-integration-suite](https://github.com/SAP-docs/btp-integration-suite),
which is easier to fetch. Working rules of this skill
in their spirit (not SAP's wording):

- Nothing that differs per tenant or per copy is typed into the artifact: externalize hosts, URLs, sender paths,
  ProcessDirect addresses, user roles and switches with `{{parameters}}`; secrets go into the tenant's Security
  Material and are named by alias.
- Headers you collect to send again (retry, replay, forwarding, logging) are named, not "all but": `Camel*`,
  `SAP_*`, `Host`, `Content-Length`, `Content-Type` and the like belong to this message, and credentials
  (`Authorization`, cookies, keys) must not travel. Set what the next request needs anew.
- Handle errors in an Exception Subprocess; make the failure visible to the sender or in the log. A script
  there must not throw itself: that hides the original error.
- A synchronous sender waits until the flow ends: ask how long the caller waits if the flow can take long.
- Keep large messages streaming where possible; avoid reading the whole body into a String in scripts.
- Do not log payloads or secrets by default; make payload logging switchable.
- Readable flows: speaking step names, local processes for long sequences, few scripts.

## Deliverable

1. The steps in order, each with its type, a speaking name and its settings **as entered in the iFlow editor**.
2. Complete sources of every script, mapping and schema.
3. Adapters, externalized parameters and the credentials or keys the tenant needs.
4. **Evidence:** a table with one row per step: tool used, test input, result, `runId`.
   A step without a run is listed as **not tested**, with the reason.
5. **Open points:** assumptions, what the simulator does not cover (adapters, the graphical mapping,
   steps `run_flow_step` does not offer), and what to test on the tenant.
6. **The tenant round:** the user imports, configures and deploys; ask them to send back the editor's and the
   deployment's messages. Passing here does not mean the editor is satisfied.
