<script lang="ts">
  // Where an address, credential, queue, key alias, file or parameter is used across the imported iFlows. An empty
  // search shows an overview: what the iFlows use, by kind, and each iFlow's externalized parameters. Read-only: the
  // engine reads the exports (IflowIndex.java); a hit selects its element in the diagram, a script or mapping opens in its tab.
  import { onMount } from 'svelte';
  import { app, whereUsed, searchIflows, loadIflowIndex, selectIflowNode, iflowStepFor, openIflowStep } from '../lib/store.svelte';
  import { KINDS, groupHits, highlight, inventory, iflowLabels, matchingParameters, matchingVariables, parameterValues, otherValues,
    resolveParameters, tableHit, type IndexEntry, type IndexedIflow, type LinkEnd, type TableHit, type VariablePlace } from '../lib/whereused';

  let groups = $derived(groupHits(whereUsed.hits));
  let labels = $derived(iflowLabels(app.iflowModels));
  let params = $derived(parameterValues(whereUsed.index));
  let timer: ReturnType<typeof setTimeout> | undefined;

  function typed() {
    clearTimeout(timer);
    timer = setTimeout(() => void searchIflows(), 250);
  }

  function show(iflow: string, node: string) {
    selectIflowNode(iflow, node, true);
  }

  function openFile(h: IndexEntry) {
    const step = iflowStepFor(h.iflow, h.element);
    if (step) openIflowStep(step);
  }

  /** Searches for a value of the overview, as that kind. */
  function pick(kind: string, value: string) {
    clearTimeout(timer);
    whereUsed.query = value;
    whereUsed.kind = kind;
    void searchIflows();
  }

  function overview() {
    clearTimeout(timer);
    whereUsed.query = '';
    whereUsed.kind = '';
    void searchIflows();
  }

  // Read each time the tab opens: a rescan or import since may have changed the iFlows.
  onMount(() => void loadIflowIndex());

  let searching = $derived(!!whereUsed.searched || !!whereUsed.kind);
  let shownIndex = $derived(whereUsed.index.filter((i) => !whereUsed.iflow || i.iflow === whereUsed.iflow));
  let uses = $derived(inventory(shownIndex));
  // A search also finds parameters by name or value (parameters.prop), unless Kind asks for another kind of setting.
  let paramHits = $derived(searching && (!whereUsed.kind || whereUsed.kind === 'parameter')
    ? matchingParameters(shownIndex, whereUsed.searched) : []);
  // And headers and properties by name, also those only scripts use, unless Kind narrows the search.
  let variableHits = $derived(searching && !whereUsed.kind ? matchingVariables(shownIndex, whereUsed.searched) : []);
  let unreadScripts = $derived(searching && !whereUsed.kind
    ? shownIndex.flatMap((i) => (i.scriptsUnread ?? []).map((u) => ({ ...u, iflow: i.iflow }))) : []);
  let openDiffers = $state(new Set<string>());
  function toggleDiffers(key: string, open: boolean) {
    const next = new Set(openDiffers);
    if (open) next.add(key); else next.delete(key);
    openDiffers = next;
  }
  // Some sources could not be read: a search answers only for the rest.
  let incomplete = $derived(unreadScripts.length > 0 || !!whereUsed.searchError || shownIndex.some((i) => i.error)
    || !!whereUsed.error || whereUsed.indexLoading);
  let shownLinks = $derived(whereUsed.links.filter((l) => !whereUsed.iflow
    || [...l.from, ...l.to].some((e) => e.iflow === whereUsed.iflow)));
</script>

{#snippet places(iflow: string, list: VariablePlace[])}
  {#each list as p, n}{n ? ', ' : ''}<button class="link" onclick={() => show(iflow, p.node)} title="Show in the diagram">{p.name || p.element}</button>
    <span class="muted small">{p.how}</span>{/each}
{/snippet}

{#snippet notRead()}
  <!-- A search finds headers and properties only in the scripts it could read: say which it could not. -->
  {#each unreadScripts as u}<p class="muted small">Not read: {u.file}{u.step ? ` (${u.step})` : ''} in {labels.get(u.iflow) ?? u.iflow}: {u.error}</p>{/each}
{/snippet}

{#snippet varTable(i: IndexedIflow, q: string)}
  <table class="vars">
    <thead><tr><th>Header / property</th><th>Set or deleted in</th><th>Read in</th></tr></thead>
    <tbody>
      {#each i.variables ?? [] as v (v.kind + v.name)}
        <tr>
          <td class="mono">{@render marked(v.name, q)}<span class="kind">{v.kind}</span>
            {#if v.notSet}<span class="flag" title="No step of this iFlow sets it: it comes from the sender, an adapter, the runtime or a calling iFlow, or a script builds its name">not set here</span>{/if}</td>
          <td>{@render places(i.iflow, v.sets)}
            {#each v.callers ?? [] as c}<div class="caller">
              <span class="flag" class:warn={c.arrives === 'no'}>{c.arrives === 'yes' ? 'arrives from' : c.arrives === 'no' ? 'does not arrive from' : 'may not arrive from'}</span>
              {labels.get(c.iflow) ?? c.iflow}: {@render places(c.iflow, c.sets)}
              {#if c.arrives !== 'yes'}<div class="muted small">{c.why}</div>{/if}</div>{/each}</td>
          <td>{@render places(i.iflow, v.reads)}</td>
        </tr>
      {/each}
    </tbody>
  </table>
{/snippet}

{#snippet ends(list: LinkEnd[])}
  {#each list as e, n}{n ? ', ' : ''}<button class="link" onclick={() => show(e.iflow, e.node)} title="Show in the diagram">{labels.get(e.iflow) ?? e.iflow}</button>{#if e.written}
    <span class="muted mono small" title="As the iFlow writes it">({e.written})</span>{/if}{:else}<span class="muted">no imported iFlow</span>{/each}
{/snippet}

{#snippet paramTable(i: IndexedIflow, q: string)}
            <table class="params">
              <thead><tr><th>Parameter</th><th>Value</th><th>Used in</th></tr></thead>
              <tbody>
                {#each i.parameters as p (p.name)}
                  <tr>
                    <td class="mono">{@render marked(p.name, q)}
                      {#if p.unused}<span class="flag">unused</span>{/if}
                      {#if p.unresolved}<span class="flag warn">no value</span>{/if}
                      {#if p.differs}{@const others = otherValues(whereUsed.parameterValues, p.name, p.value)}{@const count = others.reduce((n, o) => n + o.iflows.length, 0)}<details class="differs" open={openDiffers.has(i.iflow + '\u0000' + p.name)} ontoggle={(e) => toggleDiffers(i.iflow + '\u0000' + p.name, (e.currentTarget as HTMLDetailsElement).open)}><summary class="flag">{count === 1 ? 'differs in 1 iFlow' : `differs in ${count} iFlows`}</summary>
                        <!-- Built when opened: a package with many iFlows has many such lists. -->
                        {#if openDiffers.has(i.iflow + '\u0000' + p.name)}<ul class="small">{#each others as o}<li><span class="mono">{o.value}</span>: {o.iflows.map((f) => labels.get(f) ?? f).join(', ')}</li>{/each}</ul>{/if}</details>{/if}
                      {#if p.required}<span class="flag">required</span>{/if}
                      {#if p.type}<span class="muted small">{p.type.replace(/^xsd:/, '')}</span>{/if}
                      {#if p.description}<div class="muted small desc">{p.description}</div>{/if}</td>
                    <td class="mono">{@render marked(p.value ?? '', q)}</td>
                    <td>{#each p.uses as u, n}{n ? ', ' : ''}<button class="link" onclick={() => show(i.iflow, u.node)}
                      title="Show in the diagram">{u.name || u.element}</button> <span class="muted mono small">{u.key}</span>{/each}</td>
                  </tr>
                {/each}
              </tbody>
            </table>
{/snippet}

<!-- A Content Modifier table: the rows with the match, as their cells, not the table's XML text. -->
{#snippet table(t: TableHit, iflow: string)}
  {#each t.rows as row}
    <div class="trow">{#each row as c}<span class="cell"><span class="cid">{c.id}</span> {@render marked(c.text, whereUsed.searched)}{@render resolved(c.text, iflow)}</span>{/each}</div>
  {/each}
  {#if t.hidden}<div class="muted small">+ {t.hidden} other {t.hidden === 1 ? 'row' : 'rows'}</div>{/if}
{/snippet}

{#snippet resolved(text: string, iflow: string)}{#if resolveParameters(text, params.get(iflow)) != null}<span class="resolved">→ {resolveParameters(text, params.get(iflow))}</span>{/if}{/snippet}

{#snippet marked(text: string, q: string)}{#each highlight(text, q) as part}{#if part.match}<mark>{part.text}</mark>{:else}{part.text}{/if}{/each}{/snippet}

<div class="wu">
  <header class="bar">
    {#if searching}<button class="small" onclick={overview} title="Clear the search and show what the iFlows use">← Overview</button>{/if}
    <input class="mono q" bind:value={whereUsed.query} oninput={typed} onkeydown={(e) => e.key === 'Enter' && searchIflows()}
      placeholder="A host, credential alias, queue, file, {'{{'}parameter{'}}'} or any value" aria-label="Search the iFlows" />
    <select bind:value={whereUsed.kind} onchange={() => searchIflows()} aria-label="Kind">
      {#each KINDS as [id, label]}<option value={id}>{label}</option>{/each}
    </select>
    {#if app.iflowModels.length > 1}
      <select bind:value={whereUsed.iflow} onchange={() => searchIflows()} aria-label="iFlow">
        <option value="">All iFlows</option>
        {#each app.iflowModels as m}<option value={m.iflow}>{labels.get(m.iflow)}</option>{/each}
      </select>
    {/if}
  </header>
  {#if whereUsed.error}<p class="err">{whereUsed.error}</p>{/if}
  {#if (searching || whereUsed.searchFailed) && whereUsed.searchError}<p class="err">{whereUsed.searchError}</p>{/if}

  <div class="body">
    {#if !searching}
      <p class="muted small">What the imported iFlows use. Click a value to see every place that uses it, or type any
        value, a key name (<code>address</code>) or a <code>{'{{'}parameter{'}}'}</code> above. Settings are searched as the
        export writes them: one that holds a parameter is found by the parameter's name, not by its value.</p>
      {#each uses as g (g.kind)}
        <!-- Files are many and each used once or twice: folded, by file name. -->
        <details class="kind-group" open={g.kind !== 'file'}>
          <summary><h3>{g.label} <span class="muted small">{g.values.length}</span></h3></summary>
          <ul class="values">
            {#each g.values as v (v.value)}
              <li><button class="link mono" onclick={() => pick(g.kind, v.value)} title={g.kind === 'file' ? v.value : 'Show where it is used'}>{g.kind === 'file' ? v.value.split('/').pop() : v.value}</button>
                {#if v.resolved.length === 1}<span class="mono resolved">→ {v.resolved[0]}</span>
                {:else if v.resolved.length > 1}<span class="mono resolved" title={v.resolved.join('\n')}>→ {v.resolved.length} values</span>{/if}
                <span class="muted small">{v.count} {v.count === 1 ? 'place' : 'places'}</span></li>
            {/each}
          </ul>
        </details>
      {/each}
      <section>
        <h3>Parameters</h3>
        <p class="muted small">Externalized parameters (<code>{'{{'}name{'}}'}</code>) with their values from each export's
          <code>parameters.prop</code>, type and description from <code>parameters.propdef</code>. <b>Unused</b>: given a value or a definition, but nothing uses it. <b>No value</b>: used, but the export has no value for it.
          <b>Differs</b>: another imported iFlow gives the same name another value (open it for the values); often intended.</p>
        {#each shownIndex as i (i.iflow)}
          <h4>{labels.get(i.iflow) ?? i.name ?? i.iflow}</h4>
          {#if i.error}<p class="err">{i.error}</p>{/if}
          {#if i.parameters.length}{@render paramTable(i, '')}
          {:else if !i.error}<p class="muted small">No externalized parameters.</p>{/if}
        {/each}
      </section>
      <section>
        <h3>Headers and properties</h3>
        <p class="muted small">Where Content Modifier rows, <code>${'{'}header.x}</code> / <code>${'{'}property.x}</code> in any
          setting and the scripts' <code>getHeader</code>, <code>setHeader</code>, <code>getProperty</code>,
          <code>setProperty</code> calls with a literal name set or read each name; <code>$name</code> in the XPath
          of a Content Modifier row, Filter or Router condition reads the header, else the property, so it is listed as a property only when this iFlow sets just a property of that name.
          A Message Mapping reads the constant names it gives to <code>getHeader</code>, <code>getProperty</code> and its custom functions.
          Scripts are read as text: a name built at
          run time is missing, a call in a comment counts. <b>Not set here</b>: read, but no step of this iFlow sets it.
          If an imported iFlow that calls it through ProcessDirect does, that one is named, with whether the value arrives:
          by SAP's documentation, a header does only if this iFlow's <i>Allowed Header(s)</i> name it, a property does not.</p>
        {#each shownIndex.filter((i) => i.variables?.length || i.scriptsUnread?.length || i.error) as i (i.iflow)}
          <h4>{labels.get(i.iflow) ?? i.name ?? i.iflow}</h4>
          {#if i.error}<p class="err">Incomplete: {i.error}</p>{/if}
          {@render varTable(i, '')}
          {#each i.scriptsUnread ?? [] as u}<p class="muted small">Not read: {u.file}{u.step ? ` (${u.step})` : ''}: {u.error}</p>{/each}
        {:else}<p class="muted small">No step sets or reads a header or property by name.</p>{/each}
      </section>
      <section>
        <h3>Links between iFlows</h3>
        <p class="muted small">ProcessDirect addresses and JMS queues, <code>{'{{'}parameters{'}}'}</code> resolved, compared
          exactly as written: the iFlows whose receiver adapter sends there and whose sender adapter receives from there.</p>
        {#each shownLinks as l (JSON.stringify([l.adapter, l.address, l.from, l.to]))}
          <div class="link-row"><span class="kind">{l.adapter}</span> <span class="mono">{l.address}</span>{#if l.unresolved}<span
            class="flag warn" title="A parameter without a value in parameters.prop: iFlows that share its name need not be connected">no value</span>{/if}:
            {@render ends(l.from)} → {@render ends(l.to)}</div>
        {:else}<p class="muted small">No ProcessDirect or JMS adapter.</p>{/each}
      </section>
    {:else if whereUsed.searchFailed}
      <p class="muted">No answer for “{whereUsed.searched}”: the search failed (above). Try again.</p>
    {:else if !groups.length && !paramHits.length && !variableHits.length}
      {#if whereUsed.indexLoading}
        <p class="muted">No setting of the iFlows contains “{whereUsed.searched}”; their parameters, headers and properties are still being read.</p>
      {:else if whereUsed.error}
        <p class="muted">No setting of the iFlows contains “{whereUsed.searched}”; their parameters, headers and properties could not be read (above).</p>
      {:else}
        <p class="muted">Nothing in the {incomplete ? 'files that could be read' : 'imported iFlows'} uses “{whereUsed.searched}”{whereUsed.kind ? ` as ${whereUsed.kind}` : ''}.</p>
      {/if}
      {@render notRead()}
    {:else}
      {#if whereUsed.indexLoading}<p class="muted small">Parameters, headers and properties are still being read; more may follow.</p>{/if}
      {@render notRead()}
      {#if paramHits.length}
        <section class="param-hits">
          <h3>Parameters <span class="muted small">whose name or value contains “{whereUsed.searched}”</span></h3>
          {#each paramHits as i (i.iflow)}
            <h4>{labels.get(i.iflow) ?? i.name ?? i.iflow}</h4>
            {@render paramTable(i, whereUsed.searched)}
          {/each}
        </section>
      {/if}
      {#if variableHits.length}
        <section class="param-hits">
          <h3>Headers and properties <span class="muted small">whose name contains “{whereUsed.searched}”</span></h3>
          {#each variableHits as i (i.iflow)}
            <h4>{labels.get(i.iflow) ?? i.name ?? i.iflow}</h4>
            {@render varTable(i, whereUsed.searched)}
          {/each}
        </section>
      {/if}
      {#if groups.length}
        <p class="muted small">{whereUsed.hits.length} {whereUsed.hits.length === 1 ? 'place' : 'places'} in {groups.length} {groups.length === 1 ? 'iFlow' : 'iFlows'}</p>
      {:else}
        <p class="muted small">No setting of the iFlows contains “{whereUsed.searched}”: settings name a parameter, so use its name to find them.</p>
      {/if}
      {#each groups as g (g.iflow)}
        <section>
          <h3>{labels.get(g.iflow) ?? g.iflow}</h3>
          {#each g.elements as el (el.element)}
            <div class="el">
              <button class="link name" onclick={() => show(g.iflow, el.node)} title="Show in the diagram">{el.name}</button>
              <span class="muted small">{el.label}</span>
              <table>
                <tbody>
                  {#each el.hits as h}
                    <tr>
                      <td class="mono key">{h.key}{#if h.kind}<span class="kind">{h.kind}</span>{/if}</td>
                      <td class="mono">{#if tableHit(h.value, whereUsed.searched)}{@render table(tableHit(h.value, whereUsed.searched)!, h.iflow)}
                        {:else}{@render marked(h.value, whereUsed.searched)}{@render resolved(h.value, h.iflow)}{/if}</td>
                      <td>{#if h.kind === 'file' && iflowStepFor(h.iflow, h.element)}<button class="small" onclick={() => openFile(h)}>Open</button>{/if}</td>
                    </tr>
                  {/each}
                </tbody>
              </table>
            </div>
          {/each}
        </section>
      {/each}
    {/if}
  </div>
</div>

<style>
  .wu { display: flex; flex-direction: column; height: 100%; min-height: 0; }
  .bar { display: flex; gap: 8px; align-items: center; padding: 6px 10px; border-bottom: 1px solid var(--border); flex-wrap: wrap; }
  .q { flex: 1; min-width: 220px; padding: 4px 6px; }
  .body { overflow: auto; padding: 10px 14px; flex: 1; }
  h3 { font-size: 13px; margin: 14px 0 6px; }
  h4 { font-size: 12px; margin: 10px 0 4px; }
  .values { list-style: none; margin: 0; padding: 0 0 0 8px; border-left: 2px solid var(--border-soft); }
  .values li { padding: 1px 0; word-break: break-all; }
  .resolved { margin-left: 6px; color: var(--muted); }
  .link-row { padding: 2px 0; word-break: break-all; }
  .trow { padding: 1px 0; }
  .cell { margin-right: 14px; }
  .cid { font-family: inherit; font-size: 10px; color: var(--muted); }
  summary { cursor: pointer; }
  summary h3 { display: inline; }
  table.params, table.vars { table-layout: fixed; }
  table.params th:nth-child(1), table.vars th:nth-child(1) { width: 30%; }
  table.params th:nth-child(2) { width: 30%; }
  .el { margin: 0 0 10px; padding-left: 8px; border-left: 2px solid var(--border-soft); }
  .name { font-weight: 600; }
  table { border-collapse: collapse; width: 100%; font-size: 12px; margin-top: 4px; }
  td, th { padding: 2px 6px; vertical-align: top; text-align: left; border-bottom: 1px solid var(--border-soft); }
  td.key { width: 22%; white-space: nowrap; }
  td.mono { word-break: break-all; }
  .kind, .flag { white-space: nowrap; margin-left: 6px; font-family: inherit; font-size: 10px; padding: 0 4px; border-radius: 3px; border: 1px solid var(--border); color: var(--muted); }
  .desc { font-family: inherit; }
  .caller { overflow-wrap: anywhere; }
  .caller .flag { margin-left: 0; }
  .flag.warn { color: var(--warn); border-color: var(--warn); }
  .differs { display: inline; }
  .differs summary { display: inline; cursor: pointer; }
  .differs ul { margin: 2px 0 2px 6px; padding-left: 12px; }
  mark { background: var(--changed-bg); color: inherit; }
  .err { color: var(--err); margin: 6px 14px; }
  .muted { color: var(--muted); }
  .small { font-size: 12px; }
  .link { background: none; border: none; padding: 0; color: var(--accent); cursor: pointer; font: inherit; }
</style>
