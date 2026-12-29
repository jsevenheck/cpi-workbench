<script lang="ts">
  import Gutter from './Gutter.svelte';
  import { paneSizes, paneColumns } from '../lib/split.svelte';
  import Editor from './Editor.svelte';
  import KeyValueTable from './KeyValueTable.svelte';
  import CmTable from './CmTable.svelte';
  import Fidelity from './Fidelity.svelte';
  import { app, flow, groovy, xpath, runFlowStep, useAsFlowInput, gatherSplitResult, saveInput, closeInput, ask, writeNewFile,
    refreshFiles, closeFlowStep, missingFlowRuntime, type FlowStep } from '../lib/store.svelte';

  const panes = paneSizes('flow', [1, 1.2, 1]);
  const STEPS: [FlowStep, string][] = [['contentModifier', 'Content Modifier'], ['filter', 'Filter'], ['router', 'Router'],
    ['splitter', 'Splitter'], ['gather', 'Gather'], ['converter', 'Converter'], ['encoder', 'Encoder'], ['decoder', 'Decoder'],
    ['messageDigest', 'Message Digest']];
  // SAP's encoding and decoding schemes; MIME Multipart is not simulated.
  const ENCODINGS: [string, string][] = [['base64Encode', 'Base64 Encode'], ['gzipCompress', 'GZIP Compress'], ['zipCompress', 'ZIP Compress'],
    ['mimeMultipartEncode', 'MIME Multipart Encode']];
  const DECODINGS: [string, string][] = [['base64Decode', 'Base64 Decode'], ['gzipDecompress', 'GZIP Decompress'], ['zipDecompress', 'ZIP Decompress'],
    ['mimeMultipartDecode', 'MIME Multipart Decode']];
  // SAP's canonicalization methods, in its order.
  const CANONICAL: [string, string][] = [['c14n10', 'Canonical XML Version 1.0'], ['c14n10Comments', 'Canonical XML with Comments Version 1.0'],
    ['exclusive', 'Exclusive XML Canonicalization Version 1.0'], ['exclusiveComments', 'Exclusive XML Canonicalization with Comments Version 1.0'],
    ['c14n11', 'XML Canonicalization Version 1.1'], ['c14n11Comments', 'XML Canonicalization with Comments Version 1.1'], ['none', 'None']];
  const DIGESTS = ['MD5', 'SHA1', 'SHA256', 'SHA384', 'SHA512'];
  // SAP's JSON prefix separators.
  const SEPARATORS: [string, string][] = [[':', 'Colon (:)'], [',', 'Comma (,)'], ['.', 'Dot (.)'], ['|', 'Pipe (|)'], [';', 'Semicolon (;)'], [' ', 'Space']];
  // SAP: which Aggregation Algorithm each Incoming Format allows.
  const ALGORITHMS: Record<string, [string, string][]> = {
    sameXml: [['combine', 'Combine'], ['combineAtXPath', 'Combine at XPath']],
    differentXml: [['combine', 'Combine']],
    plainText: [['concatenate', 'Concatenate']],
  };

  let inputTab = $state<'body' | 'headers' | 'properties' | 'namespaces'>('body');
  // Gather takes several messages: their bodies are numbered tabs on the left, with one set of headers and properties.
  let gathering = $derived(flow.step === 'gather');
  let msg = $state(0);
  let msgIndex = $derived(Math.min(msg, Math.max(0, flow.gather.messages.length - 1)));
  let shownTab = $derived(gathering && (inputTab === 'headers' || inputTab === 'properties') ? 'body' : inputTab);

  function addMessage() {
    flow.gather.messages = [...flow.gather.messages, flow.body];
    msg = flow.gather.messages.length - 1;
    inputTab = 'body';
  }
  function removeMessage(i: number) {
    flow.gather.messages = flow.gather.messages.filter((_, j) => j !== i);
  }
  function fromSplitter() {
    gatherSplitResult();
    msg = 0;
    inputTab = 'body';
  }
  let cmTab = $state<'headers' | 'properties' | 'body'>('headers');
  let language = $derived(/^\s*[[{]/.test(flow.body) ? 'json' : 'xml');
  let cm = $derived(flow.cmResult);
  let split = $derived(flow.splitResult);
  let filtered = $derived(flow.filterResult);
  let gathered = $derived(flow.gatherResult);
  let converted = $derived(flow.converterResult);
  let encoded = $derived(flow.encoderResult);
  let decoded = $derived(flow.decoderResult);
  let coding = $derived(flow.step === 'decoder' ? flow.decoder : flow.encoder);
  let schemes = $derived(flow.step === 'decoder' ? DECODINGS : ENCODINGS);

  /** A binary result saved as a file of the project. */
  async function saveBytes(base64: string, scheme?: string) {
    const project = app.project;
    if (!project) return;
    const r = await ask('Save the result as (path inside the project)', 'inputs/result.' + (scheme === 'gzipCompress' ? 'gz' : scheme === 'zipCompress' ? 'zip' : 'bin'));
    if (!r) return;
    try {
      if (!(await writeNewFile(project, r.value, { contentBase64: base64 })) || app.project !== project) return;
      app.status = 'Saved ' + r.value;
      await refreshFiles();
    } catch (e) {
      app.error = String((e as Error)?.message ?? e);
    }
  }
  let digested = $derived(flow.digestResult);
  let conv = $derived(flow.converter.conversion);

  function useGroovyInput() {
    useAsFlowInput(groovy.body, groovy.headers, groovy.properties);
    app.inputPaths.flow = app.inputPaths.groovy;
  }

  function addRoute() {
    flow.router.routes = [...flow.router.routes, { name: 'Route ' + (flow.router.routes.length + 1), expressionType: 'nonxml', condition: '', default: false }];
  }
  function removeRoute(i: number) {
    flow.router.routes = flow.router.routes.filter((_, j) => j !== i);
    // The result lists the routes by position: the others would show their neighbour's.
    flow.routerResult = null;
  }
  function setDefault(i: number) {
    flow.router.routes = flow.router.routes.map((r, j) => ({ ...r, default: i === j }));
  }
  function setFormat(format: string) {
    flow.gather.messageType = format;
    if (!ALGORITHMS[format]?.some(([a]) => a === flow.gather.algorithm)) flow.gather.algorithm = ALGORITHMS[format]?.[0][0] ?? 'combine';
  }
</script>

<div class="flow" style:grid-template-columns={paneColumns(panes.sizes)}>
  <section class="pane" aria-label="Input message">
    <header>
      {#if gathering}
        <h2>Input messages</h2>
      {:else}
        <h2 title={app.inputPaths.flow ?? ''}>Input message{#if app.inputPaths.flow} <span class="from">· {app.inputPaths.flow.split('/').pop()}</span><button class="close-file" onclick={() => closeInput('flow')} title="Close the input file (it stays on disk)" aria-label="Close input file">×</button>{/if}</h2>
      {/if}
      <div class="tabs" role="tablist">
        {#if gathering}
          {#each flow.gather.messages as _, i}
            <button role="tab" class:active={shownTab === 'body' && msgIndex === i} onclick={() => { msg = i; inputTab = 'body'; }}
              title={'Body of message ' + (i + 1)}>Body {i + 1}</button>
          {/each}
          <button class="icon" onclick={addMessage} disabled={!!flow.binary} title={flow.binary ? 'The input body is binary; Gather takes text' : 'Add the current input body as another message'} aria-label="Add message">+</button>
        {:else}
          <button role="tab" class:active={inputTab === 'body'} onclick={() => (inputTab = 'body')}>Body</button>
          <button role="tab" class:active={inputTab === 'headers'} onclick={() => (inputTab = 'headers')}>Headers <span class="count">{flow.headers.length}</span></button>
          <button role="tab" class:active={inputTab === 'properties'} onclick={() => (inputTab = 'properties')}>Properties <span class="count">{flow.properties.length}</span></button>
        {/if}
        <button role="tab" class:active={inputTab === 'namespaces'} onclick={() => (inputTab = 'namespaces')}
          title="The iFlow's Namespace Mapping (Runtime Configuration); shared with the XPath tab">Namespaces <span class="count">{xpath.namespaces.length}</span></button>
      </div>
      <div class="spacer"></div>
      {#if gathering}
        <button class="small" onclick={fromSplitter} disabled={!split?.messages?.length}>From Splitter result</button>
        {#if flow.gather.messages.length && shownTab === 'body'}
          <button class="small" onclick={() => removeMessage(msgIndex)} title="Remove this message">Remove</button>
        {/if}
      {:else}
      <button class="small" onclick={useGroovyInput}>Use Groovy input</button>
      <button class="small" onclick={saveInput} disabled={!app.project} title={app.project ? 'Save the input body under inputs/' : 'Open a project to save'}>Save…</button>
      {/if}
    </header>
    <div class="body">
      {#if shownTab === 'body' && gathering}
        {#if flow.gather.messages.length}
          {#key msgIndex}<Editor bind:value={flow.gather.messages[msgIndex]} language="xml" onrun={runFlowStep} label={'Body of message ' + (msgIndex + 1)} />{/key}
        {:else}<p class="hint pad">No messages yet: run a splitter and press <i>Gather</i> there, take <i>From Splitter result</i>, or add the input body with +.</p>{/if}
      {:else if shownTab === 'body' && flow.binary}
        <div class="pad binary" aria-label="Binary input body">
          <p><b>Binary body</b> · {flow.binary.size} bytes{#if app.inputPaths.flow} · {app.inputPaths.flow}{/if}</p>
          <p class="hint">Use a Decoder for compressed input, or leave the Content Modifier's Message Body empty to pass the bytes on. <i>Save…</i> writes them to a file.</p>
          <button class="small" onclick={() => useAsFlowInput('')}>Clear</button>
        </div>
      {:else if shownTab === 'body'}<Editor bind:value={flow.body} {language} onrun={runFlowStep} label="Input body" />
      {:else if shownTab === 'headers'}<KeyValueTable bind:rows={flow.headers} emptyText="No headers." />
      {:else if shownTab === 'properties'}<KeyValueTable bind:rows={flow.properties} emptyText="No exchange properties." />
      {:else}<KeyValueTable bind:rows={xpath.namespaces} emptyText="Prefix → namespace URI, like the iFlow's Namespace Mapping." />{/if}
    </div>
  </section>

  <Gutter {panes} i={0} />

  <section class="pane" aria-label="Step configuration">
    <header>
      <div class="tabs" role="tablist" aria-label="Flow step">
        {#each STEPS as [id, label]}
          <button role="tab" class:active={flow.step === id} onclick={() => (flow.step = id)}>{label}</button>
        {/each}
      </div>
      <div class="spacer"></div>
      <Fidelity step={flow.step} label={STEPS.find(([id]) => id === flow.step)?.[1] ?? flow.step} />
      <button class="primary small" onclick={runFlowStep} disabled={flow.running}>Run step</button>
    </header>
    {#if missingFlowRuntime()}<p class="hint src" role="status">{missingFlowRuntime()}</p>{/if}
    {#if flow.sources[flow.step]}<p class="hint src">From {flow.sources[flow.step]}<button class="close-file" onclick={() => closeFlowStep(flow.step)}
      title="Close the iFlow step: this step starts over with empty settings (the iFlow stays as it is)" aria-label="Close iFlow step">×</button></p>
      {#if flow.defaulted[flow.step]}<p class="hint src assumed">Not in the iFlow, so the default is used (an assumption: whether CPI does the same is not known): {flow.defaulted[flow.step]}</p>{/if}{/if}
    <div class="cfg">
      {#if flow.step === 'contentModifier'}
        <div class="tabs" role="tablist">
          <button role="tab" class:active={cmTab === 'headers'} onclick={() => (cmTab = 'headers')}>Message Header <span class="count">{flow.cm.headers.length}</span></button>
          <button role="tab" class:active={cmTab === 'properties'} onclick={() => (cmTab = 'properties')}>Exchange Property <span class="count">{flow.cm.properties.length}</span></button>
          <button role="tab" class:active={cmTab === 'body'} onclick={() => (cmTab = 'body')}>Message Body</button>
        </div>
        {#if cmTab === 'headers'}<CmTable bind:rows={flow.cm.headers} what="header rows" />
        {:else if cmTab === 'properties'}<CmTable bind:rows={flow.cm.properties} what="property rows" />
        {:else}
          <label class="field">Type
            <select bind:value={flow.cm.bodyType}><option value="constant">Constant</option><option value="expression">Expression</option></select>
          </label>
          <textarea class="mono" bind:value={flow.cm.body} rows="10" spellcheck="false" aria-label="Message body"
            placeholder="Empty: the body stays as it is. With Expression, ${'{'}in.body{'}'} and ${'{'}property.x{'}'} are replaced."></textarea>
        {/if}
        <p class="hint">Rows run top to bottom, headers before properties, then the body. XPath rows read the incoming body.</p>
      {:else if flow.step === 'filter'}
        <label class="field">XPath Expression
          <input class="mono" bind:value={flow.filter.expression} aria-label="Filter XPath" placeholder="/Order/Item[@qty > 1]" />
        </label>
        <label class="field">Value Type
          <select bind:value={flow.filter.valueType} aria-label="Value Type">
            <option value="string">String</option><option value="integer">Integer</option><option value="boolean">Boolean</option>
            <option value="node">Node</option><option value="nodelist">Nodelist</option>
          </select>
        </label>
        <p class="hint">XPath 3.1 on the body; the result becomes the new body. <code>function:simple('${'{'}property.x{'}'}')</code> takes the value from Camel Simple.</p>
      {:else if flow.step === 'encoder' || flow.step === 'decoder'}
        {@const label = flow.step === 'decoder' ? 'Decoding Scheme' : 'Encoding Scheme'}
        <label class="field">{label}
          <select bind:value={coding.scheme} aria-label={label}>
            {#each schemes as [id, name]}<option value={id}>{name}{id.startsWith('mime') ? ' (not simulated)' : ''}</option>{/each}
            {#if !schemes.some(([id]) => id === coding.scheme)}<option value={coding.scheme}>{coding.scheme || '(none given)'} (from the iFlow)</option>{/if}
          </select>
        </label>
        <p class="hint">As Camel 3.14.7's data formats with their defaults (<i>Fidelity</i> above lists what is not verified):
          Base64 Encode writes lines of 76 characters ending in CR LF, Base64 Decode skips what is not Base64; ZIP Compress names its one entry after
          the header <code>CamelFileName</code>, ZIP Decompress takes an archive with one entry. A result that is no text is shown as bytes;
          <i>Use as input</i> passes it to the next step. MIME Multipart is not simulated.</p>
      {:else if flow.step === 'messageDigest'}
        <label class="field">Filter (XPath)
          <input class="mono" bind:value={flow.digest.filter} aria-label="Digest filter XPath" placeholder="Empty: the whole message. /Order/Header" />
        </label>
        <label class="field">Canonicalization Method
          <select bind:value={flow.digest.canonicalization} aria-label="Canonicalization Method">
            {#each CANONICAL as [id, label]}<option value={id}>{label}</option>{/each}
            {#if !CANONICAL.some(([id]) => id === flow.digest.canonicalization)}<option value={flow.digest.canonicalization}>{flow.digest.canonicalization || '(none given)'} (from the iFlow)</option>{/if}
          </select>
        </label>
        <label class="field">Digest Algorithm
          <select bind:value={flow.digest.algorithm} aria-label="Digest Algorithm">
            {#each DIGESTS as a}<option value={a}>{a}</option>{/each}
            {#if !DIGESTS.includes(flow.digest.algorithm)}<option value={flow.digest.algorithm}>{flow.digest.algorithm} (from the iFlow)</option>{/if}
          </select>
        </label>
        <label class="field">Target Header Name
          <input class="mono" bind:value={flow.digest.targetHeader} aria-label="Target Header Name" placeholder="SAPMessageDigest" />
        </label>
        <p class="hint">The message, or the one element the filter selects (XPath 1.0, prefixes from Namespaces), is written as canonical XML;
          its digest goes to the header, Base64-encoded. The body stays. None hashes the body's bytes as they are, which is an assumption.</p>
      {:else if flow.step === 'gather'}
        <label class="field">Incoming Format
          <select value={flow.gather.messageType} onchange={(e) => setFormat(e.currentTarget.value)} aria-label="Incoming Format">
            <option value="sameXml">XML (Same Format)</option><option value="differentXml">XML (Different Format)</option><option value="plainText">Plain Text</option>
            {#if !ALGORITHMS[flow.gather.messageType]}<option value={flow.gather.messageType}>{flow.gather.messageType} (not simulated)</option>{/if}
          </select>
        </label>
        <label class="field">Aggregation Algorithm
          <select bind:value={flow.gather.algorithm} aria-label="Aggregation Algorithm">
            {#each ALGORITHMS[flow.gather.messageType] ?? [] as [v, l]}<option value={v}>{l}</option>{/each}
            {#if !(ALGORITHMS[flow.gather.messageType] ?? []).some(([v]) => v === flow.gather.algorithm)}<option value={flow.gather.algorithm}>{flow.gather.algorithm} (not simulated)</option>{/if}
          </select>
        </label>
        {#if flow.gather.algorithm === 'combineAtXPath'}
          <label class="field">Combine from source (XPath)
            <input class="mono" bind:value={flow.gather.sourceXPath} aria-label="Combine from source" placeholder="/Order/Item" />
          </label>
          <label class="field">Combine at target (XPath)
            <input class="mono" bind:value={flow.gather.targetXPath} aria-label="Combine at target" placeholder="empty: the source's parent" />
          </label>
        {/if}
        <p class="hint">The messages are on the left. Gather combines their bodies; headers and properties are not aggregated (SAP).</p>
      {:else if flow.step === 'converter'}
        <label class="field">Converter
          <select bind:value={flow.converter.conversion} aria-label="Converter">
            <option value="jsonToXml">JSON to XML</option><option value="xmlToJson">XML to JSON</option>
            <option value="xmlToCsv">XML to CSV</option><option value="csvToXml">CSV to XML</option>
          </select>
        </label>
        {#if conv === 'jsonToXml' || conv === 'xmlToJson'}
          <label class="check"><input type="checkbox" bind:checked={flow.converter.useNamespaces} /> Use Namespace Mapping</label>
          {#if flow.converter.useNamespaces}
            <label class="field">Namespace Mapping (JSON prefix = XML namespace, one per line)
              <textarea class="mono" rows="3" bind:value={flow.converter.namespaceMapping} spellcheck="false" aria-label="Namespace mapping"
                placeholder="abc = http://com.sap/abc"></textarea>
            </label>
            <label class="field">JSON Prefix Separator
              <select bind:value={flow.converter.separator} aria-label="JSON Prefix Separator">
                {#each SEPARATORS as [v, l]}<option value={v}>{l}</option>{/each}
              </select>
            </label>
          {/if}
        {/if}
        {#if conv === 'jsonToXml'}
          <label class="check"><input type="checkbox" bind:checked={flow.converter.addRootElement} /> Add XML Root Element</label>
          {#if flow.converter.addRootElement}
            <label class="field">Name <input class="mono" bind:value={flow.converter.rootElementName} aria-label="Root element name" /></label>
            <label class="field">Namespace (a prefix from the Namespaces tab; optional)
              <input class="mono" bind:value={flow.converter.rootNamespace} aria-label="Root element namespace" placeholder="ns0" /></label>
          {/if}
          <p class="hint">The JSON must be one object with one member, or select Add XML Root Element. <code>@name</code> members
            become attributes (first), <code>$</code> the text; numbers keep their text.</p>
        {:else if conv === 'xmlToJson'}
          <label class="check"><input type="checkbox" bind:checked={flow.converter.suppressRoot} /> Suppress JSON Root Element</label>
          <label class="check"><input type="checkbox" bind:checked={flow.converter.streaming} /> Streaming</label>
          {#if flow.converter.streaming}
            <label class="field">Convert to JSON arrays
              <select bind:value={flow.converter.streamingElements} aria-label="Streaming elements">
                <option value="all">All</option><option value="specific">Specific Ones</option>
              </select>
            </label>
            {#if flow.converter.streamingElements === 'specific'}
              <label class="field">Elements as arrays (absolute paths, one per line)
                <textarea class="mono" rows="3" bind:value={flow.converter.arrayPaths} spellcheck="false" aria-label="Array elements"
                  placeholder="/Order/Item"></textarea>
              </label>
            {/if}
          {/if}
          <label class="field">JSON Output Encoding
            <input class="mono" bind:value={flow.converter.outputEncoding} aria-label="JSON Output Encoding" placeholder="from header or property (CamelCharsetName), else UTF-8" /></label>
          <p class="hint">All values become strings. Without streaming, repeated elements become one array (their order among other
            siblings is lost); with streaming, list every repeated element, or the JSON gets duplicate members (SAP).</p>
        {:else if conv === 'xmlToCsv'}
          <label class="field">Path to Source Element in XML
            <input class="mono" bind:value={flow.converter.sourcePath} aria-label="Path to Source Element" placeholder="/Products/Product" /></label>
          <label class="field">Field Separator in CSV
            <input class="mono" bind:value={flow.converter.fieldSeparator} aria-label="Field Separator" placeholder=", ; | or 	" /></label>
          <label class="field">CSV Header
            <select bind:value={flow.converter.csvHeader} aria-label="CSV Header">
              <option value="none">None</option><option value="xml">XML based</option><option value="xsd">XSD annotation based (not simulated)</option>
            </select>
          </label>
          <label class="check"><input type="checkbox" bind:checked={flow.converter.includeParent} /> Include Parent Element</label>
          {#if flow.converter.includeParent}
            <label class="field">Path to Parent Element
              <input class="mono" bind:value={flow.converter.parentPath} aria-label="Path to Parent Element" placeholder="/root" /></label>
          {/if}
          <label class="check"><input type="checkbox" bind:checked={flow.converter.includeAttributes} /> Include Attribute Values</label>
          <p class="hint">One row per source element: its simple child elements in document order. The parent's values come first, on lines of their own.</p>
        {:else}
          <label class="field">XML Schema (a project file)
            <input class="mono" bind:value={flow.converter.schema} aria-label="XML Schema" placeholder="schemas/products.xsd" /></label>
          <label class="field">Path to Target Element in XSD
            <input class="mono" bind:value={flow.converter.targetPath} aria-label="Path to Target Element" placeholder="Products/Product" /></label>
          <label class="field">Record Marker in CSV
            <input class="mono" bind:value={flow.converter.recordMarker} aria-label="Record Marker" placeholder="empty: all rows" /></label>
          <label class="field">Field Separator in CSV
            <input class="mono" bind:value={flow.converter.fieldSeparator} aria-label="CSV Field Separator" placeholder=", ; | or 	" /></label>
          <label class="check"><input type="checkbox" bind:checked={flow.converter.firstLineHeader} /> Exclude First Line Header</label>
          <label class="field">Configure CSV Headers to Match
            <select bind:value={flow.converter.headerMapping} aria-label="Configure CSV Headers to Match">
              <option value="xsd">XSD Elements</option><option value="csv">CSV Fields Sequence</option>
            </select>
          </label>
          <p class="hint">Rows become record elements in the XSD's order. The marker must be a row's first value. Schema, path and
            marker may be <code>${'{'}header.x{'}'}</code> or <code>${'{'}property.x{'}'}</code>.</p>
        {/if}
      {:else if flow.step === 'router'}
        <table class="routes">
          <colgroup><col style="width: 24%" /><col style="width: 92px" /><col /><col style="width: 52px" /><col style="width: 28px" /></colgroup>
          <thead><tr><th>Route</th><th>Expression Type</th><th>Condition</th><th title="Default route">Default</th><th></th></tr></thead>
          <tbody>
            {#each flow.router.routes as r, i}
              <tr class:taken={flow.routerResult?.routes[i]?.status === 'true'}>
                <td><input bind:value={r.name} aria-label="Route name" /></td>
                <td><select bind:value={r.expressionType} aria-label="Expression type" disabled={r.default}>
                  <option value="nonxml">Non-XML</option><option value="xml">XML</option></select></td>
                <td><input class="mono" bind:value={r.condition} aria-label="Condition" disabled={r.default}
                  placeholder={r.default ? '' : r.expressionType === 'xml' ? "/Order/@id = '4711'" : "${header.SenderId} = '1'"} /></td>
                <td><input type="radio" name="default-route" checked={r.default} onchange={() => setDefault(i)} aria-label="Default route" /></td>
                <td><button class="icon" onclick={() => removeRoute(i)} aria-label="Remove route">✕</button></td>
              </tr>
            {/each}
          </tbody>
        </table>
        <button class="small" onclick={addRoute}>+ Route</button>
        <label class="check"><input type="checkbox" bind:checked={flow.router.throwException} /> Throw Exception when no route matches</label>
        <p class="hint">Conditions run in this order; the first true one wins. Non-XML is Camel Simple (CPI's <code>=</code>, <code>and</code>, <code>or</code> work); XML is XPath on the body.</p>
      {:else}
        <label class="field">Splitter
          <select bind:value={flow.splitter.splitter}><option value="general">General Splitter</option><option value="iterating">Iterating Splitter</option></select>
        </label>
        <label class="field">Expression Type
          <select bind:value={flow.splitter.expressionType}>
            <option value="xpath">XPath</option><option value="lineBreak">Line Break</option>
            {#if flow.splitter.splitter === 'iterating'}<option value="token">Token</option>{/if}
          </select>
        </label>
        {#if flow.splitter.expressionType !== 'lineBreak'}
          <label class="field">{flow.splitter.expressionType === 'token' ? 'Token' : 'XPath Expression'}
            <input class="mono" bind:value={flow.splitter.expression} aria-label="Split expression"
              placeholder={flow.splitter.expressionType === 'token' ? 'customers' : '/Order/Item or ${property.path}'} />
          </label>
        {/if}
        <label class="field">Grouping <input class="mono" bind:value={flow.splitter.grouping} placeholder="1" aria-label="Grouping" /></label>
        <label class="check"><input type="checkbox" bind:checked={flow.splitter.streaming} /> Streaming (CamelSplitSize only on the last message)</label>
        <p class="hint">General keeps the enveloping elements, Iterating does not. Only paths such as <code>/A/B</code> or <code>//B</code>, as in CPI.</p>
      {/if}
    </div>
  </section>

  <Gutter {panes} i={1} />

  <section class="pane" aria-label="Step result">
    <header><h2>Result</h2></header>
    <div class="res">
      {#if flow.step === 'contentModifier' && cm}
        {#each cm.diagnostics as d}<div class="d {d.severity}">{d.message}</div>{/each}
        {#if cm.ok}
          {@const output = cm.output}
          <h3>Rows <span class="muted">· {cm.engine}</span></h3>
          {#each cm.trace as t}
            <div class="row"><span class="k">{t.table}</span> <b>{t.name}</b> {#if t.deleted}<span class="muted">deleted</span>{:else}= <code>{t.value ?? 'null'}</code> <span class="muted">{t.type ?? ''}</span>{/if}</div>
          {/each}
          <h3>Output{#if output.binary}<span class="muted">· {output.bodySize} bytes, binary</span>{/if}
            <button class="small" onclick={() => useAsFlowInput(output.binary ? output : output.body, output.headers, output.properties)}>Use as input</button>
            {#if output.binary}<button class="small" onclick={() => saveBytes(output.bodyBase64)} disabled={!app.project}
              title={app.project ? 'Save the bytes as a file of the project' : 'Open a project to save'}>Save…</button>{/if}</h3>
          {#if !output.binary}<pre>{output.body}</pre>{/if}
          <h3>Headers</h3>
          <KeyValueTable rows={cm.output.headers} readOnly added={cm.changes.headers.added} changed={cm.changes.headers.changed} removed={cm.changes.headers.removed} emptyText="No headers" />
          <h3>Properties</h3>
          <KeyValueTable rows={cm.output.properties} readOnly added={cm.changes.properties.added} changed={cm.changes.properties.changed} removed={cm.changes.properties.removed} emptyText="No properties" />
        {/if}
      {:else if flow.step === 'router' && flow.routerResult}
        {#each flow.routerResult.diagnostics as d}<div class="d {d.severity}">{d.message}</div>{/each}
        <p class="taken-line">→ <b>{flow.routerResult.taken}</b></p>
        {#each flow.router.routes as r, i}
          {@const s = flow.routerResult.routes[i]}
          {#if s}<div class="row"><span class="st {s.status.replace(' ', '-')}">{s.status}</span> {r.name}{#if s.camel}<div class="muted mono">as Camel: {s.camel}</div>{/if}{#if s.message}<div class="d error">{s.message}</div>{/if}</div>{/if}
        {/each}
      {:else if flow.step === 'splitter' && split}
        {#each split.diagnostics as d}<div class="d {d.severity}">{d.message}</div>{/each}
        {#if split.ok}<h3>{split.count} message(s) <span class="muted">· {split.engine}</span>
          {#if split.count}<button class="small" onclick={gatherSplitResult} title="Pass the messages to a Gather step">Gather</button>{/if}</h3>{/if}
        {#each split.messages as m}
          <div class="msg">
            <div class="k">CamelSplitIndex {m.index} · CamelSplitComplete {m.complete}{#if m.size !== undefined} · CamelSplitSize {m.size}{/if}
              <button class="small" onclick={() => useAsFlowInput(m.body)}>Use as input</button></div>
            <pre>{m.body}</pre>
          </div>
        {/each}
      {:else if flow.step === 'messageDigest' && digested}
        {#each digested.diagnostics as d}<div class="d {d.severity}">{d.message}</div>{/each}
        {#if digested.ok}
          <h3>Header <span class="muted" title={digested.engine}>· {flow.digest.algorithm}</span>
            <button class="small" onclick={() => useAsFlowInput(digested.output.body, digested.output.headers, digested.output.properties)}>Use as input</button></h3>
          <div class="row"><b>{digested.header.name}</b> = <code>{digested.header.value}</code></div>
          {#if digested.canonical !== undefined}
            <h3>Canonical form <span class="muted">· what the digest is of</span></h3>
            <pre>{digested.canonical}</pre>
          {/if}
        {/if}
      {:else if (flow.step === 'encoder' && encoded) || (flow.step === 'decoder' && decoded)}
        {@const r = flow.step === 'encoder' ? encoded : decoded}
        {#each r.diagnostics as d}<div class="d {d.severity}">{d.message}</div>{/each}
        {#if r.ok}
          <h3>Output <span class="muted" title={r.engine}>· {r.bodySize} bytes{#if r.binary}, binary{/if}</span>
            <button class="small" onclick={() => useAsFlowInput(r.binary ? r.output : r.output.body, r.output.headers, r.output.properties)}>Use as input</button>
            {#if r.binary}<button class="small" onclick={() => saveBytes(r.output.bodyBase64, coding.scheme)} disabled={!app.project}
              title={app.project ? 'Save the bytes as a file of the project' : 'Open a project to save'}>Save…</button>{/if}</h3>
          {#if r.binary}<pre aria-label="Binary output">{r.preview}</pre>{:else}<pre>{r.body}</pre>{/if}
          {#if r.output.headers?.length}
            <h3>Headers</h3>
            <KeyValueTable rows={r.output.headers} readOnly emptyText="No headers" />
          {/if}
        {/if}
      {:else if (flow.step === 'filter' && filtered) || (flow.step === 'gather' && gathered) || (flow.step === 'converter' && converted)}
        {@const r = flow.step === 'filter' ? filtered : flow.step === 'gather' ? gathered : converted}
        {#each r.diagnostics as d}<div class="d {d.severity}">{d.message}</div>{/each}
        {#if r.ok}
          <h3>Output <span class="muted" title={r.engine}>{#if flow.step === 'converter'}{#if r.encoding}· {r.encoding}{/if}{:else}· {r.count ?? 1} {flow.step === 'filter' ? 'item(s) selected' : 'message(s) gathered'}{/if}</span>
            <button class="small" onclick={() => useAsFlowInput(r.body)}>Use as input</button></h3>
          <pre>{r.body}</pre>
        {/if}
      {:else}<p class="hint">Run the step (Ctrl+Enter in the body). Open a flow step from an imported iFlow to load its settings.</p>{/if}
    </div>
  </section>
</div>

<style>
  .flow { display: grid; gap: 0; background: var(--border); height: 100%; min-height: 0; }
  .pane { background: var(--bg); display: flex; flex-direction: column; min-width: 0; min-height: 0; }
  header { display: flex; align-items: center; gap: 8px; padding: 6px 10px; border-bottom: 1px solid var(--border); flex-wrap: wrap; min-height: 34px; box-sizing: border-box; }
  h2 { font-size: 12px; font-weight: 600; margin: 0; }
  h3 { font-size: 11px; text-transform: uppercase; color: var(--muted); margin: 12px 0 4px; display: flex; gap: 8px; align-items: center; }
  h3 .muted { text-transform: none; }
  .spacer { flex: 1; }
  .body { flex: 1; min-height: 0; overflow: auto; }
  .cfg, .res { flex: 1; overflow: auto; padding: 8px 10px; font-size: 12px; display: flex; flex-direction: column; gap: 6px; align-items: stretch; }
  .res { display: block; }
  .binary p { margin: 0 0 6px; font-size: 12px; }
  .field { display: flex; flex-direction: column; gap: 2px; font-size: 11px; color: var(--muted); }
  .field input, .field select { font-size: 12px; }
  .check { display: flex; align-items: center; gap: 6px; font-size: 12px; }
  textarea { width: 100%; box-sizing: border-box; font-family: var(--mono); font-size: 12px; padding: 5px 6px; border: 1px solid var(--border); border-radius: 4px; background: var(--bg); color: var(--fg); resize: vertical; }
  table { width: 100%; border-collapse: collapse; table-layout: fixed; }
  th { text-align: left; font-weight: 500; color: var(--muted); font-size: 11px; padding: 2px 3px; }
  td { padding: 2px 3px; }
  td input:not([type]), td select { width: 100%; box-sizing: border-box; }
  tr.taken td { background: var(--ok-bg); }
  .hint { color: var(--muted); font-size: 12px; margin: 4px 0; }
  .src.assumed { color: var(--warn); }
  .src { padding: 4px 10px; margin: 0; border-bottom: 1px solid var(--border-soft); font-family: var(--mono); font-size: 11px; }
  .row { padding: 3px 0; border-bottom: 1px solid var(--border-soft); }
  .k { color: var(--muted); font-size: 11px; display: flex; align-items: center; gap: 8px; }
  .row .k { display: inline; }
  .muted { color: var(--muted); font-weight: 400; }
  pre { font-family: var(--mono); font-size: 12px; white-space: pre-wrap; word-break: break-word; margin: 4px 0; background: var(--surface); border: 1px solid var(--border-soft); border-radius: 4px; padding: 6px; }
  code { font-family: var(--mono); overflow-wrap: anywhere; }
  .d { font-family: var(--mono); white-space: pre-wrap; padding: 3px 0; }
  .d.error { color: var(--err); }
  .d.warning { color: var(--warn); }
  .d.info { color: var(--muted); }
  .msg { border-bottom: 1px solid var(--border-soft); padding: 4px 0; }
  .pad { padding: 8px 10px; }
  .taken-line { font-size: 13px; margin: 4px 0 8px; }
  .st { display: inline-block; min-width: 86px; font-size: 10px; text-transform: uppercase; font-weight: 600; color: var(--muted); }
  .st.true { color: var(--ok); }
  .st.error { color: var(--err); }
  .from { color: var(--muted); font-weight: 400; font-family: var(--mono); }
  @media (max-width: 1100px) {
    .flow > :global(.gutter) { display: none; }
    .flow { grid-template-columns: 1fr !important; gap: 1px; grid-template-rows: minmax(220px, 1fr) minmax(300px, 1fr) minmax(260px, 1fr); }
  }
</style>
