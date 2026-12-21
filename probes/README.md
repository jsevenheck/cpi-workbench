# Tenant probes

These artifacts close the open questions in [docs/plan.md](../docs/plan.md) (Appendix A) by observing a real
Cloud Integration tenant as a black box: no decompiling, just inputs and outputs. The results tell us
whether the simulator matches CPI and where to adjust the runtime profiles. The first run on a tenant
(2026-11-09) is in `results-tenant/2026-11-09/`, with the fingerprints' second run merged in; the
Groovy engines follow it since 0.3.0.

| File | Step | Answers | On a tenant |
|---|---|---|---|
| `fingerprint-v1.groovy` | Groovy Script **1.x** | Java / Groovy / Camel / Saxon versions, JAXP factories, charset, timezone, locale, the message's methods, the libraries scripts can load and their versions, the script's variables and their types (Q-G2, Q-G3, Q-G6, Q-X1) | Ran three times (with `libraryVersions`, `bindingTypes` and `logMethods` the last time) |
| `fingerprint-v2.groovy` | Groovy Script **2.x** | Same for 2.x, with the message's interfaces (Q-G4) | Ran twice |
| `fingerprint.xsl` | XSLT Mapping 1.2+ | Saxon edition/version, supported features, localisation of `format-date` (Q-X1) | Ran 2026-11-09 |
| `probe-platform-v1.groovy` | Groovy Script **1.x** | Partner Directory, Keystore, Secure Store and number range behaviour for entries that do not exist, plus the real method lists (Q-P1) | Ran 2026-11-09 |
| `prepare-xslt-probe.groovy` + `probe-xslt-behaviour.xsl` | Groovy 1.x, then XSLT Mapping | Header vs. property precedence, Java→XDM types, missing params, `setHeader` return value (Q-X2 … Q-X5) | Ran 2026-11-09 |
| `converters/` | **JSON to XML, XML to JSON, XML to CSV, CSV to XML** converters | Output formatting and XML declaration, JSON escaping, CSV line ends and quoting, an unmapped JSON prefix without namespace mapping (Q-C1) | All four ran; observed output matches, but CSV line-end bytes remain unverified |
| `gather/` | General Splitter, **Groovy Script 1.x**, **Gather** (Combine) | What Combine does with a body that is not XML: JSON or plain text among XML parts, or only such parts (Q-F1) | Not run yet |
| `encoders/` | **Encoder**, **Decoder**, **Message Digest**, then Groovy Script **1.x** | Base64 line wrapping and what the decoder accepts, GZIP header fields, the ZIP entry's name and an archive with two entries, what the digest's *None* hashes, a body that is not XML, a filter with several nodes, the step's default settings; the exported iFlow gives the keys not seen so far (Q-E1, F62) | Not run yet |
| `probe-message.groovy` | Groovy Script **1.x** and **2.x** | Whether `setProperty(name, null)` removes a property, whether `getProperties()` is the exchange's own map, and what `setProperties` does with a `null` value and with that map (fidelity row `setProperties`) | Not run yet |
| `probe-mapping-v1.groovy` | Custom function in a **Message Mapping** | Groovy and Java version of mapping scripts, the classes and methods behind `MappingContext` and `Output`, and how values reach a `String[]` function: one call per context, how the results are joined, single-value calls (Q-M1) | Ran 2026-11-09 with both targets and both requests |

## How to run

The tenant's script editor checks scripts against SAP's *Upgrade Readiness* design guidelines. The
probes avoid what it flags as an error (`System.getProperty`); warnings about internal classes such as
Camel's are expected, because finding their versions is what the probes are for. If the editor reports
another error, note its text and line.

1. Create a test package and an iFlow **Probe_Fingerprint**:
   `HTTPS sender (address /cpiwb/fingerprint)` → `Groovy Script 1.x: fingerprint-v1.groovy` → end.
   Call it with any HTTP client; the response body is JSON.
2. Copy the iFlow, change the script step to **2.x** and use `fingerprint-v2.groovy`.
   If the script does not compile, the error message is valuable too.
3. iFlow **Probe_XSLT**:
   `HTTPS sender` → `Groovy Script 1.x: prepare-xslt-probe.groovy` → `XSLT Mapping (1.2+): probe-xslt-behaviour.xsl` → end.
   The response body is an XML document. If the mapping step fails, keep the full error text from
   the message processing log.
4. iFlow **Probe_XSLT_Fingerprint**: `HTTPS sender` → `XSLT Mapping: fingerprint.xsl` → end.
5. iFlow **Probe_Platform**: `HTTPS sender` → `Groovy Script 1.x: probe-platform-v1.groovy` → end.
   It only looks up names that cannot exist; no Partner Directory content or keys are needed.

6. iFlow **Probe_Mapping**: `HTTPS sender (address /cpiwb/mapping)` → `Message Mapping` → end. The files
   are in `mapping/`:
   * Create the message mapping with `mapping/source.xsd` as source (`Root/Group/Value`, both
     repeating) and `mapping/target.xsd` as target (`Result/Call`, repeating, with `Info` and `Value`).
   * Add `probe-mapping-v1.groovy` to the mapping as a script (Groovy Script 1.x). Its functions
     `describeQueue` and `describeValue` then appear among the mapping's custom functions.
   * Map `Root` → `Result` and `Group` → `Call`; `Value` → `describeQueue` → `Info`, and `Value` →
     `describeValue` → `Value` (keep `Value`'s default context, `Group`).
   * Post `mapping/request.xml` (two groups: `a`, `b` and `c`) and `mapping/request-empty-context.xml`
     (an empty group in between). The response shows each call:
     * one `Info` per `Call` (for `a`, `b` and for `c`): one call per context, the results joined by
       context changes; both documents in the first `Call`: joined without them;
     * with the empty group: a `Call` whose `Info` lists no entries means the empty context is called
       too; an empty `Call` means it is not;
     * `Value`: one per source value means `describeValue` is called once per value;
     * `resultList`: the class, methods and constants (such as the SUPPRESS marker) of the list
       behind `Output`.

   The run with `request.xml` (2026-11-09, F60) showed one `Info` per `Call`, one `Value` per source
   value and the marker texts; `request-empty-context.xml` (F61) a `Call` with an empty `entries` list
   for the empty group. A first run (F59, `probe-mapping-v1-first-target.xml`) used a target `Result/Info` without `Call`: `Result` occurs once, so
   only the first call's document (`a`, `b`) reached the output. It answered the Groovy and Java
   version and the classes behind `MappingContext` and `Output`. If the mapping does not deploy or a
   function is not offered, the error message is valuable too. The simulator's baseline used the
   argument `[["a","b"],["c",{"suppress":true}]]` for `describeQueue` (two contexts, so two calls) and
   `"a"` for `describeValue`.

7. iFlow **Probe_Converters**: four small iFlows (or one with four HTTPS addresses), each
   `HTTPS sender` → converter → end. The request bodies are in `converters/`; the settings are those of
   the baseline in `baseline-simulator/converters/`:

   | Address | Converter and settings | Body |
   |---|---|---|
   | `/cpiwb/xml-to-json` | XML to JSON: *Use Namespace Mapping* with the XML namespace `http://com.sap/abc` → JSON prefix `abc` and `http://com.sap/xyz` → `xyz`, JSON prefix separator `:`, no streaming | `converters/xml-to-json.xml` |
   | `/cpiwb/json-to-xml` | JSON to XML: no namespace mapping, separator `:`, no root element | `converters/json-to-xml.json` |
   | `/cpiwb/xml-to-csv` | XML to CSV: path `/root/Products/Product`, separator `,` (Comma), CSV header *XML based*, *Include Parent Element* with `/root`, no attribute values (baseline `xml-to-csv.csv`); a second run with separator `;` and *Include Attribute Values* (baseline `xml-to-csv-semicolon.csv`) | `converters/xml-to-csv.xml` |
   | `/cpiwb/csv-to-xml` | CSV to XML: schema `converters/products.xsd` (upload it to the iFlow), path `Products/Product`, separator `;`, *Exclude First Line Header*, headers to match *XSD Elements*, no record marker | `converters/csv-to-xml.csv` |

   Save each response body as a file, so line ends and whitespace stay as they are (below).

8. iFlow **Probe_Gather** (Q-F1): `HTTPS sender (address /cpiwb/gather, allowed header ProbeMode)` →
   `General Splitter` (Expression Type XPath, `/Order/Item`, grouping 1, no streaming, no parallel
   processing) → `Groovy Script 1.x: gather/probe-gather-part.groovy` → `Gather` (Incoming Format *XML
   (Same Format)*, Aggregation Algorithm *Combine*) → end. Post `gather/request.xml` three times with the
   header `ProbeMode` set to `mixed` (the second part becomes JSON), `json` (every part JSON) and `text`
   (every part plain text without markup). Then set the Gather to *XML (Different Format)* and post the
   three again. For each run keep the response body, or, if the message fails, the error text from the
   message processing log; a failure is as useful an answer as a body. The simulator's results are in
   `baseline-simulator/gather/<mode>-<sameXml|differentXml>.xml`.

9. iFlow **Probe_Encoders** (Q-E1): `HTTPS sender (address /cpiwb/encoders, allowed headers
   ProbeStep|CamelFileName)` → `Router` → one branch per row below → `Groovy Script 1.x:
   encoders/probe-report.groovy` → end. The Router's routes are Non-XML conditions on the header, such as
   `${header.ProbeStep} = 'base64-encode'`; each branch holds only the step under test, and all branches
   join before the script. (One small iFlow per row works as well; then the header is not needed, but
   send it anyway, the report repeats it.) The script answers with JSON: the body's class, its bytes as
   Base64 and as text, the names of all headers and the values of those a step may set.

   | `ProbeStep` | Step under test and its settings | Request body (`encoders/`) | Answers |
   |---|---|---|---|
   | `base64-encode` | Encoder: *Base64 Encode* | `long.xml`, then `short.txt` | Is long output wrapped, with which line end, and does it end with one? (The report's `bodyBase64` shows the bytes.) |
   | `base64-decode` | Decoder: *Base64 Decode* | `base64-oneline.txt`, `base64-wrapped.txt` (lines of 76 characters with CR LF), `base64-invalid.txt` | Does the decoder take wrapped input, and what does invalid input give? |
   | `gzip` | Encoder: *GZIP Compress* | `long.xml` | The GZIP header's time, name and OS bytes: can results be compared byte by byte? |
   | `gunzip` | Decoder: *GZIP Decompress* | `long.xml.gz` | The body's class after decompression. |
   | `zip` | Encoder: *ZIP Compress* | `long.xml`, once as it is and once with the request header `CamelFileName: order.xml` | The entry's name without and with the header. |
   | `unzip` | Decoder: *ZIP Decompress* | `one-entry.zip`, then `two-entries.zip` | Which entry becomes the body (or the error) and which headers the step sets. |
   | `digest-default` | Message Digest as a new step has it: change nothing | `digest.xml` | The default canonicalization method and algorithm (note them, or see the export). |
   | `digest-c14n` | Message Digest: *Canonical XML Version 1.0*, *SHA256*, Target Header Name `ProbeDigest` | `digest.xml`, then `not-xml.txt` | The digest against the baseline's; a body that is not XML. |
   | `digest-none` | Message Digest: *None*, *MD5* | `digest.xml`, then `not-xml.txt` | Whether *None* hashes the body's bytes as they are (the baseline does), also for a body that is not XML. |
   | `digest-filter` | Message Digest: *Exclusive XML Canonicalization Version 1.0*, *SHA1*, Filter `/o:Order/o:Header` with the namespace mapping `o` = `urn:example:order` | `digest.xml` | A filtered element's digest against the baseline's. |
   | `digest-filter-many` | As `digest-filter`, with the Filter `/o:Order/o:Item` (two elements) | `digest.xml` | What a filter with several nodes gives. |

   For each request keep the response, or, if the message fails, the error text from the message
   processing log; a failure is as useful an answer as a body. Then **export the iFlow** (or the
   iFlows) as a zip: the model shows the keys of the GZIP schemes, the digest's filter and namespace
   mapping and the values of its other settings, which no public sample had (F62). The simulator's
   results for the steps it has are in `baseline-simulator/encoders/`.

10. iFlow **Probe_Message**: `HTTPS sender (address /cpiwb/message)` → `Groovy Script 1.x: probe-message.groovy`
    → end; copy it as **Probe_Message_2** (address `/cpiwb/message2`) with a **2.x** script step and the same
    file. Post any body; the response is JSON, one entry per case with the probe's properties afterwards, or the
    exception. The two `setProperties` cases replace all properties, the runtime's too; the script puts the
    original ones back at the end (also after an exception) and reports, by name only, which are missing, extra or
    changed afterwards: three empty lists mean they are back. The simulator's answer, the same on 1.x and 2.x, is
    `baseline-simulator/probe-message.groovy.json`.

**Sending the requests.** With the runtime URL of the tenant (`https://<runtime host>/http`) and the
client ID and secret of a service key for the Process Integration Runtime, `curl` sends a file
unchanged and saves the answer unchanged. In Windows PowerShell write `curl.exe`. The credentials are
typed into the command only; keep them out of files in this repository.

```sh
U=https://<runtime host>/http
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/mapping/request.xml -H "Content-Type: application/xml" "$U/cpiwb/mapping" --output mapping.xml
curl -s -u "<clientid>:<clientsecret>" --data "<a/>" -H "Content-Type: application/xml" "$U/cpiwb/message" --output probe-message-v1.json
curl -s -u "<clientid>:<clientsecret>" --data "<a/>" -H "Content-Type: application/xml" "$U/cpiwb/message2" --output probe-message-v2.json
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/converters/xml-to-json.xml -H "Content-Type: application/xml" "$U/cpiwb/xml-to-json" --output xml-to-json.json
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/converters/json-to-xml.json -H "Content-Type: application/json" "$U/cpiwb/json-to-xml" --output json-to-xml.xml
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/converters/xml-to-csv.xml -H "Content-Type: application/xml" "$U/cpiwb/xml-to-csv" --output xml-to-csv.csv
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/gather/request.xml -H "Content-Type: application/xml" -H "ProbeMode: mixed" "$U/cpiwb/gather" --output gather-mixed-sameXml.xml
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/converters/csv-to-xml.csv -H "Content-Type: text/plain" "$U/cpiwb/csv-to-xml" --output csv-to-xml.xml
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/encoders/long.xml -H "Content-Type: application/xml" -H "ProbeStep: base64-encode" "$U/cpiwb/encoders" --output base64-encode.long.json
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/encoders/long.xml -H "Content-Type: application/xml" -H "ProbeStep: zip" -H "CamelFileName: order.xml" "$U/cpiwb/encoders" --output zip.named.json
curl -s -u "<clientid>:<clientsecret>" --data-binary @probes/encoders/two-entries.zip -H "Content-Type: application/zip" -H "ProbeStep: unzip" "$U/cpiwb/encoders" --output unzip.two-entries.json
```

The other rows of step 9 follow the same pattern: the file of the row, its `ProbeStep`, and an output
name of `<ProbeStep>.<file>.json`.

Review response bodies and errors for tenant hostnames, paths, IDs or other confidential data before
sharing them or attaching them to an issue. Sanitized results go into `results-tenant/<date>/`;
record any edits so byte-level observations remain distinguishable from redacted text.

## Baseline from the simulator

`baseline-simulator/` holds what the simulator returns for the same probes, so differences are
easy to spot. `results-tenant/2026-11-09/` holds what one tenant returned (findings F48–F61 in the
plan). The differences that remain:

* `xsl:product-version` is `HE 9.9.1.8` locally and `EE 9.9.1.6` on the tenant.
* `xsl:supports-higher-order-functions` / `xsl:supports-dynamic-evaluation` / streaming are `no` in
  Saxon-HE 9.9 and `yes` on the tenant. *Modern HE (Saxon-HE 12)* supplies higher-order functions
  and dynamic evaluation, but **not streaming**, which remains EE-only.
* `FormatDateGerman`: Saxon-HE only has English names (`[Language: en]5. March 2026`); the tenant
  prints `5. März 2026`. A real fidelity gap for `format-date`/`format-dateTime` in other languages.
* Groovy: Java, Camel, timezone, locale, charset, bindings, message methods and libraries follow the
  tenant since 0.3.0. What still differs: the Java build (`javaVmVersion`, `javaVendor`), Camel's
  SAP build (`3.14.7-sap-59`), Saxon-EE and IAIK visible to 1.x scripts, Camel 2's
  `org.apache.camel.Attachment`, SAP's v2 `Exchange` and `SimpleBuilder`, the classes behind `log` /
  `logger` (SAP's `ScriptLogger`; the simulator has its methods but no `LogMessage` overloads), `messageLogFactory` and the message, `getExtensionFunctions` (1.x) and
  `setProxyHandler` (2.x), and the default body class (`String` in the baseline; body type `InputStream` gives
  Camel's `InputStreamCache`, as behind the tenant's HTTPS sender).
* Message Mapping: the classes behind `MappingContext` and `Output` (SAP's `MappingContextImpl` and
  `OutputImpl`; the simulator has their extra methods `invalidateCache()`, a no-op, and
  `getResultList()`, `UnsupportedInSimulator`), the Java build, `CamelHttpMethod`, which is the
  request's, and the SUPPRESS entry, which only the simulator's baseline passes in.
* Platform: the simulator's messages add where it looked (e.g. `platform/credentials.json`).

The Gather baselines come from the MCP server: `run_flow_step` with the Splitter of step 8, `run_groovy`
(groovy-1.x) on each part by its `runId` with the property `CamelSplitIndex` (0, 1, 2), and the Gather
with `messagesFrom` those runs. Each run there gives `ok: true` and a warning for each part that is not an
XML document; the bodies are well-formed XML all the same, since JSON and plain text are character data inside
the multimap wrapper.

The encoder baselines (`baseline-simulator/encoders/`) come from the MCP server: `run_flow_step` with the
step of the row, then `run_groovy` (groovy-1.x) with `encoders/probe-report.groovy` on that run. There is a
baseline for every row but `digest-default` (the defaults are what the probe asks for); `zip` only with the
header `CamelFileName: order.xml` (`zip.named`): without it the simulator names the entry after a message id
it makes up, which differs per run. `*.canonical.xml` is the text a digest is of, and `*.error.txt` the error
where the simulator refuses (`digest-filter-many`) or fails (`digest-c14n` on `not-xml.txt`, `unzip` on
`two-entries.zip`). A binary result reaches the script as `byte[]` (the simulator's choice; a tenant's
`bodyClass` answers it). The ZIP archive's bytes hold the time of the run, and GZIP's compressed bytes
depend on the JVM's zlib, so those two differ from a tenant's in places that say nothing about the step;
compare the header fields and the unpacked content. A tenant's report lists more header names.
Regenerate them with `node probes/encoders/baseline.mjs <cpi-workbench binary> .`; the request files are
read from `encoders/` as `bodyPath`, as they are in the repository (LF line ends), and the `.gz` and `.zip`
files as bytes.

The converter baselines come from the Flow Steps tab's Converter (or `convert.run`) with the settings
in step 7. In the baselines, IDs that change with each run are replaced by `x` (the random alias suffix
of the platform probe, the host part of the exchange ID), and the script API jar's path by its file
name. Regenerate the Groovy baselines with:

```sh
G=engine/groovy-v1/target/cpiwb-groovy-v1.jar   # groovy-v2 for fingerprint-v2.groovy
java -jar $G run --script probes/fingerprint-v1.groovy --in any.xml
java -jar $G run --script probes/probe-platform-v1.groovy --in any.xml
```

The mapping baseline comes from the Groovy tab (**Function** `describeQueue` and `describeValue` with the
arguments in step 6, header `CamelHttpMethod` = `POST`) or the `groovy.run` call with `function` and
`args`; it lists the documents of both functions.

Regenerate the XSLT baselines with:

```sh
E=engine/native/out/cpiwb-xml-he99   # or: java -jar engine/xml-he99/target/cpiwb-xml-he99.jar
$E xslt --xsl probes/fingerprint.xsl --in any.xml
$E xslt --xsl probes/probe-xslt-behaviour.xsl --in any.xml \
  -H ProbeShared=fromHeader -P ProbeShared=fromProperty -H ProbeHeaderOnly=h -P ProbePropertyOnly=p \
  -H ProbeInteger=41:Integer -H ProbeBoolean=true:Boolean -H ProbeDate=1970-01-01T00:00:00Z:Date -H 'ProbeBytes=QUI=:byte[]'
```
