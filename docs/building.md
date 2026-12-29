# Building

## Requirements

* JDK 17+ and Maven (CI uses 21, the Java a tenant and the app run).
* GraalVM 21+ for the native engines.
* A JDK 21 with jmods for the Groovy runtime (`engine/groovy/build-jre.sh`).
* Node 22.18+ and Rust (stable).
* On Linux, the WebKitGTK 4.1 development packages (`libwebkit2gtk-4.1-dev`, `libgtk-3-dev`,
  `libayatana-appindicator3-dev`, `librsvg2-dev` on Ubuntu).

## Commands

```sh
mvn -f engine/pom.xml verify                         # engines + tests for both Saxon and both Groovy versions
GRAALVM_HOME=/path/to/graalvm engine/native/build-native.sh   # native engines → engine/native/out
python3 engine/native/workload.py engine/native/out/cpiwb-xml-he99 serve --stdio   # smoke test

JAVA_HOME=/path/to/jdk21 engine/groovy/build-jre.sh /tmp/jre    # trimmed Java 21 for Groovy

cd app
npm ci
npm run check                                        # Svelte/TypeScript checks
npm test                                             # UI unit tests (Node 22.18+)
CPIWB_JRE_DIR=/tmp/jre node scripts/prepare-sidecars.mjs   # stage engines + JRE for bundling
npx tauri build                                      # installer for the current OS
npx tauri dev                                        # development (UI hot reload)
```

## Shell tests

`cargo test` in `app/src-tauri` covers the engine supervisor, MCP and local receiver. Engine
integration tests start all profiles over stdio and run the regression cases. Build the UI first
(the shell embeds it), and stage the sidecars/resources or use the override below. The development
shell looks for the XML engines next to its executable (the staged sidecars), then in `engine/native/out`, then
as jars in the engine `target/` folders; the Groovy engines always run as jars. After pulling engine changes,
rebuild the jars (and move stale native engines aside): an older engine accepts a new RPC option without
error and ignores it, so the failure shows up elsewhere (for example "Not a folder" for a new project).
`JAVA_HOME` selects the Java runtime. Without `CPIWB_REQUIRE_ENGINES=1`, missing engines may cause
integration checks to be skipped; pure Rust tests still run.

```sh
npm --prefix app run build
CPIWB_REQUIRE_ENGINES=1 JAVA_HOME=/tmp/jre cargo test --manifest-path app/src-tauri/Cargo.toml
```

### Without GraalVM

Tauri's build script refuses to build while the sidecars in `src-tauri/binaries` are missing. Without
native engines, drop the bundle entries with a config override. The shell then runs the XML engine
jars with `JAVA_HOME`:

```sh
TAURI_CONFIG='{"bundle":{"externalBin":null,"resources":null}}' CPIWB_REQUIRE_ENGINES=1 cargo test --manifest-path app/src-tauri/Cargo.toml
cd app && npx tauri dev --config '{"bundle":{"externalBin":null,"resources":null}}'
```

Installers still need the staged sidecars.

## MCP server from source (ARM or other Linux)

Without GraalVM and an installer, for a server the `.deb` does not cover. The debug build runs the checkout's engine
jars with the `java` on the `PATH`, so keep the checkout:

```sh
mvn -f engine/pom.xml package -DskipTests
npm --prefix app ci && npm --prefix app run build
TAURI_CONFIG='{"bundle":{"externalBin":null,"resources":null}}' cargo build --manifest-path app/src-tauri/Cargo.toml
app/src-tauri/target/debug/cpi-workbench mcp     # the command for the agent, as an absolute path
```

## End-to-end tests (browser mode)

Install Playwright locally (CI uses the same temporary dependency). Run the following shell commands
from the repository root; keep the engine processes running while the browser tests execute.

```sh
npm --prefix app install --no-save playwright
(cd app && npx playwright install chromium)
npm --prefix app run build
java -jar engine/xml-he99/target/cpiwb-xml-he99.jar serve --http 7777 --ui app/dist &
java -jar engine/groovy-v1/target/cpiwb-groovy-v1.jar serve --http 7778 &
java -jar engine/groovy-v2/target/cpiwb-groovy-v2.jar serve --http 7779 &
java -jar engine/xml-he12/target/cpiwb-xml-he12.jar serve --http 7780 &
cp -r testdata/regression-project /tmp/demo-project   # the tests write into the project
node app/e2e/smoke.mjs /tmp/demo-project     # optional second argument: screenshot directory
rm -rf /tmp/demo-project && cp -r testdata/regression-project /tmp/demo-project
node app/e2e/groovy.mjs /tmp/demo-project
```

With `CPIWB_IFLOW_ZIP` set to a zip of `engine/core/src/test/resources/iflow`, `groovy.mjs` also imports
that iFlow and opens its Groovy, Content Modifier, Filter, Gather and Message Mapping steps. It also imports
another copy and checks panning with a selected diagram element, plus deselection on the non-first iFlow
through both *Close details* and a background click. CI does this; locally:
`jar --create --no-manifest --file /tmp/iflow.zip -C engine/core/src/test/resources/iflow .`

On Linux, start the engines and the tests in a UTF-8 locale (`export LC_ALL=C.UTF-8`): a jar started without one
cannot open a file with an umlaut in its name, and `smoke.mjs` fails on it (the app and `mcp` set this themselves).

The scripts modify their project: give each a fresh disposable copy. The receiver's XML-body
warning uses `DOMParser`, so Node unit tests cannot verify it. When changing `share.ts`, also check
it in Edge (Windows desktop engine) and Firefox: valid XML, a cut-off body, an ordinary
`<parsererror>` and an XHTML-namespaced `<h:parsererror>`, including a cut-off document containing
one. These browser-warning checks are not yet part of the committed e2e scripts.

## CI and installers

`.github/workflows/build.yml`:

* runs the engine tests and the regression cases in `testdata/regression-project` (format and `test` command:
  [Regression test cases](test-cases.md); *Init* creates no `tests/` folder, so a new case's folder is made by hand),
* runs the browser e2e tests,
* runs the shell tests against the native engines and the trimmed JRE, then builds the bundles,
* starts the release executable as an MCP server (`app/scripts/mcp-smoke.mjs`), as a client would; on Linux the one from the
  installed package, without a display.

Pushes to `main`, tags `v*`, pull requests to `main` and manual runs (*Run workflow*,
`workflow_dispatch`) run the engine tests on Linux, Windows and macOS, the browser e2e on Windows, and the
desktop builds on Windows (.msi/.exe), macOS (Apple Silicon, .dmg) and Linux (x64, .deb). The Linux job runs on `ubuntu-24.04`,
not `ubuntu-latest`: a binary needs at least the glibc it was built against, so a package from a newer release would not start on
24.04. If the Ubuntu mirrors are down, its `apt` steps stop after 20 minutes; re-run the job later (a release waits for it).
The macOS engine tests run the jars on `macos-26-intel`, because GitHub is short of Apple Silicon runners (as of December 2026)
and all other jobs wait for the engine tests. A job that ends as cancelled after 15 minutes without a step ("not acquired by
Runner") got no runner; re-run the failed jobs.
The macOS installer is built on `macos-26` (Apple Silicon); `MACOSX_DEPLOYMENT_TARGET=11.0` (for native-image as the linker option
`-mmacosx-version-min`) keeps the app and the native engines starting on
macOS 11 (the app's `minimumSystemVersion`), and a CI step checks that.

The workflow artifacts (engine jars, installers) expire after 3 days; a tag's installers stay 90 days,
and the release keeps its own copies.

CI validates the native engines' declared minimum macOS version; it does not boot macOS 11.
Compatibility with that OS and its WKWebView still needs the manual release checks.

Native images must be built on each target OS; there is no cross-compilation.
The installers are not code-signed yet. On macOS the app is signed ad hoc (`signingIdentity: "-"`,
without hardened runtime, so the bundled JRE loads its libraries); it is not notarized.

## Releasing

Before tagging, check an installer by hand: [Manual test](manual-test.md).

A tag `v<version>` builds, tests and publishes a GitHub release with the installers, the engine
jars, the agent skill (`cpi-iflow-skill.zip`, zipped from `skills/`) and `SHA256SUMS.txt` (job `release` in `build.yml`). It runs only when every other job passes.

1. In [`CHANGELOG.md`](../CHANGELOG.md), rename *Unreleased* to `## [<version>] - <date>`, add a new
   empty *Unreleased* section and update the links at the bottom. The release notes are this section.
2. Set the version: `node app/scripts/set-version.mjs <version>` (SemVer). It updates the app
   files, the Maven poms and the `VERSION` that the engines report.
3. Commit, then tag and push:

   ```sh
   git tag v<version>
   git push origin main v<version>
   ```

The job fails if the tag does not match the version in `tauri.conf.json` and in the engines, or if
the changelog has no section for it. A version with a suffix (`0.2.0-rc.1`) becomes a pre-release.

## Native image metadata

When a Saxon or JDK feature fails only in the native build, re-record the reachability metadata (the Message
Digest's XML canonicalization did: "No handler installed" until the JDK's canonicalizer classes and their
resource bundle were in it):

1. Run `workload.py` with `-agentlib:native-image-agent=config-merge-dir=engine/xml-heXX/src/main/resources/META-INF/native-image/io.cpiwb/cpiwb-xml-heXX`.
2. Regenerate `saxon-generated/reflect-config.json` with `engine/native/GenReflect.java`.

The agent also rewrites entries that were there (the locales of resource bundles) and adds Saxon classes that
`saxon-generated` covers. Keep what the failing feature needs and leave the rest as committed; then build the
native engines and run `workload.py` on them. A local build needs GraalVM and the target OS's native
compiler toolchain; build time varies by machine.
