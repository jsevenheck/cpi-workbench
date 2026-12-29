# CPI Workbench

[![build](https://github.com/jsevenheck/cpi-workbench/actions/workflows/build.yml/badge.svg)](https://github.com/jsevenheck/cpi-workbench/actions/workflows/build.yml)
[![release](https://img.shields.io/github/v/release/jsevenheck/cpi-workbench?include_prereleases)](https://github.com/jsevenheck/cpi-workbench/releases/latest)
[![license](https://img.shields.io/github/license/jsevenheck/cpi-workbench)](LICENSE)

An offline desktop app for testing **SAP Integration Suite (Cloud Integration)** mappings, scripts
and individual flow steps locally. Enter a body, headers and exchange properties, run the step and
inspect its output, diagnostics and logs—without deploying to a tenant.

| Tool | What it runs |
|---|---|
| XSLT Mapping | Saxon-HE **9.9** (CPI's release line, but not its EE edition) or **12**, typed CPI parameter binding, `hci:setHeader` / `hci:setProperty`, project-local includes. |
| Groovy Script | **1.x: Groovy 2.4.21**, **2.x: Groovy 4.0.29**, both on **Camel 3.14.7 / Java 21**, with clean-room Script APIs, MPL, console and local platform mocks. |
| Message Mapping functions | Groovy custom functions with `MappingContext`, per-context arguments and `Output`; not graphical `.mmap` execution. |
| XSD / XPath | XML Schema 1.0 validation, a draft XSD derived from sample XML, XPath 3.1 or 1.0, highlighted matches and XPath at cursor. |
| Flow Steps | Content Modifier, Filter, Router, General / Iterating Splitter, Gather, JSON ↔ XML / XML ↔ CSV converters, Encoder / Decoder (Base64, GZIP, ZIP) and Message Digest. |

Around the steps:

- **iFlow import**: exported iFlows, Value Mappings and integration packages, into an open project or a new one.
  Each iFlow's steps open in their tabs with their settings and `{{parameters}}`.
- **Diagram and Where used**: an imported iFlow drawn from its export's layout, and an offline overview of the
  hosts, credentials, queues, files and parameters the iFlows use, where headers and properties are set and read,
  and which iFlows call which through ProcessDirect or JMS, with a search across all of them.
- **Checks while you work**: runtime comparison (Saxon 9.9 vs 12, Groovy 1.x vs 2.x), run history, Groovy
  migration hints and a fidelity indicator per step.
- **Automation**: command-line engine jars and a built-in [MCP server](docs/mcp.md) for coding agents,
  with or without a project.
- **CPI Helper**: traced messages arrive by pasted links, browser-mode links or an opt-in desktop receiver with
  confirmation.

Behaviour follows SAP's documentation, published interfaces and Saxon's/Camel's behaviour, with
selected probes checked on one tenant. [Fidelity](docs/fidelity.md) lists the evidence, assumptions
and known limits. This is not a whole-iFlow simulator.

Everything runs locally; the app never connects to a tenant. **Check for updates** contacts GitHub
only when clicked. The optional receiver accepts loopback traffic only. Groovy scripts and XSLT
Java calls are **not sandboxed**: run code you trust ([access rules](docs/user-guide.md#what-a-run-can-access)).

![XSLT view](docs/images/screenshot-xslt.png)

| Groovy Script | Flow Steps |
|---|---|
| ![Groovy view](docs/images/screenshot-groovy.png) | ![Flow Steps view](docs/images/screenshot-flow-steps.png) |
| **Diagram** of an imported iFlow | **Where used** overview |
| ![Diagram view](docs/images/screenshot-diagram.png) | ![Where used view](docs/images/screenshot-where-used.png) |

## Install and start

Download the installer for Windows x64, macOS Apple Silicon or Ubuntu / Debian x64 from the
**[latest release](https://github.com/jsevenheck/cpi-workbench/releases/latest)**. It includes the
engines and Java runtime. Installers are unsigned; [Installing](docs/install.md) explains first-start
warnings, managed-device restrictions, Linux and CLI alternatives.

1. Open a project folder and press **Init**, use **Import iFlow…** for an exported iFlow, or open [`examples/demo-project`](examples/demo-project/README.md).
2. Open a mapping or script, enter the input and press **Ctrl+Enter**.

The [user guide](docs/user-guide.md) covers the tabs, CPI Helper, CLI and browser mode.
[Status](docs/status.md) describes the current checkout; the [changelog](CHANGELOG.md) separates
released and Unreleased changes.

### Command line

Release jars need Java 17+ (21 matches the app's runtime). From source:

```sh
mvn -f engine/pom.xml package -DskipTests
java -jar engine/xml-he99/target/cpiwb-xml-he99.jar xslt --xsl examples/demo-project/mappings/order-to-salesorder.xsl --in examples/demo-project/inputs/order.xml
java -jar engine/groovy-v1/target/cpiwb-groovy-v1.jar run --script examples/demo-project/scripts/enrich-order.groovy --in examples/demo-project/inputs/order.xml
```

### Coding agents

For Claude Code on Windows, add `.mcp.json` to the project:

```json
{ "mcpServers": { "cpi-workbench": {
    "command": "${LOCALAPPDATA}\\CPI Workbench\\cpi-workbench.exe", "args": ["mcp"] } } }
```

The app window need not be open. In Claude Desktop the same `"args": ["mcp"]` works without a project, for sources
written in the chat (use the full path as `command`). ChatGPT desktop / Codex, Hermes Agent and Google Antigravity / Gemini CLI
have [entries of their own](docs/mcp.md#setup). To work with files, name a folder: `--project` for one project, or `--workspace` for a folder with one project per integration, which the agent opens and creates as needed.
Configurations, other platforms and server privileges: [MCP setup](docs/mcp.md#setup). A [skill](docs/mcp.md#skill-for-agents) tells
a coding agent (with a shell and file access) how to build iFlows with these tools; the one for the latest release is
[`cpi-iflow-skill.zip`](https://github.com/jsevenheck/cpi-workbench/releases/latest/download/cpi-iflow-skill.zip) on the
[release page](https://github.com/jsevenheck/cpi-workbench/releases/latest) (from 0.11.0 on).

## Documentation and contributing

See the [documentation index](docs/README.md) for guides, [project and platform formats](docs/project-files.md),
[build/release steps](docs/building.md), [architecture](docs/architecture.md) and the
[research ledger/roadmap](docs/plan.md). Issues and pull requests are welcome
([Contributing](CONTRIBUTING.md)); report vulnerabilities privately ([Security](SECURITY.md)).

## Licence

[Apache License 2.0](LICENSE). SAP, SAP Integration Suite and Cloud Integration are trademarks of
SAP SE; this project is not affiliated with or endorsed by SAP. **No SAP code or jars are included**;
`com.sap.*` classes are clean-room implementations of published signatures/documentation.

Bundled components include Saxon-HE (MPL-2.0), Groovy/Camel (Apache-2.0), Tauri/Monaco (MIT/Apache-2.0),
OpenJDK and GraalVM runtimes (GPLv2 with Classpath Exception), JavaBeans Activation (CDDL/GPLv2+CE)
and the MIT-licensed pizug test corpus. Full component versions, licence texts and source locations:
[`licenses/`](licenses/README.md). Installers and engine jars include the notices.
