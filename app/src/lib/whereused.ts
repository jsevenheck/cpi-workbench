// The Where used tab's data: what `iflow.search` and `iflow.index` return (engine/core IflowIndex.java) and how the tab
// groups it. No imports of values: the unit tests load this on plain Node.

/** A property of an element, adapter or route in an imported iFlow. */
export interface IndexEntry {
  iflow: string;
  /** The element, adapter (message flow) or route (sequence flow) the property belongs to. */
  element: string;
  /** The diagram node to select for it: the element itself, an adapter's system, a route's Router. */
  node: string;
  name: string | null;
  type: string;
  /** What it is: a step's activity type, `SFTP receiver`, `Route`, … */
  label: string;
  key: string;
  value: string;
  /** address, credential, queue, key (a keystore alias) or file, where the key says so (plan F69); null otherwise. */
  kind: string | null;
}

export interface ParameterUse { element: string; node: string; name: string | null; key: string }

export interface Parameter {
  name: string;
  value: string | null;
  /** From parameters.propdef, where the export has one. */
  type: string | null;
  required: boolean | null;
  description: string | null;
  uses: ParameterUse[];
  unused: boolean;
  unresolved: boolean;
  /** Another iFlow gives this name another value (a hint, not an error): the values are in the index's parameterValues. */
  differs?: boolean;
}

/** A parameter name that iFlows give different values: each value once, with the iFlows that give it. */
export interface ParameterValues { name: string; values: { value: string; iflows: string[] }[] }

/** The values other than `own` that iFlows give the parameter `name`. */
export function otherValues(groups: ParameterValues[], name: string, own: string | null): { value: string; iflows: string[] }[] {
  return groups.find((g) => g.name === name)?.values.filter((v) => v.value !== own) ?? [];
}

/** A step that sets or reads a header or property, and how (a Content Modifier row, a condition, a script call). */
export interface VariablePlace { element: string; node: string; name: string | null; how: string }

/**
 * An iFlow that calls this one through ProcessDirect and sets the name (IflowIndex.fromCallers): whether the value
 * arrives by SAP's documentation (plan F70), `why` in a sentence, and the caller's steps that set it.
 */
export interface VariableCaller { iflow: string; arrives: 'yes' | 'no' | 'unknown'; why: string; sets: VariablePlace[] }

/** A header or property an iFlow's steps set or read (IflowIndex.variables); notSet: read, but no step sets it. */
export interface Variable {
  name: string; kind: 'header' | 'property'; sets: VariablePlace[]; reads: VariablePlace[]; notSet: boolean;
  callers?: VariableCaller[];
}

/** ProcessDirect address or JMS queue: the iFlows whose receiver sends there (from) and whose sender listens (to). */
export interface LinkEnd { iflow: string; element: string; node: string; name: string | null; written?: string }
export interface Link { adapter: string; address: string; from: LinkEnd[]; to: LinkEnd[]; unresolved?: boolean }

export interface IndexedIflow {
  iflow: string;
  name: string | null;
  file: string;
  error: string | null;
  entries: IndexEntry[];
  parameters: Parameter[];
  variables?: Variable[];
  /** Scripts and Message Mappings the variables could not read, or not in full. */
  scriptsUnread?: { file: string; step: string | null; error: string }[];
}

export const KINDS: [string, string][] = [['', 'Anything'], ['address', 'Address'], ['credential', 'Credential'],
  ['queue', 'Queue'], ['key', 'Key alias'], ['file', 'File'], ['parameter', 'Parameter']];

/** Keys the index leaves out (IflowIndex.SKIPPED): searching for their values finds nothing. Keep both in step. */
export const SKIPPED_KEYS = new Set(['cmdVariantUri', 'componentVersion', 'componentNS', 'componentSWCVName', 'componentSWCVId']);

/**
 * What to search for a property value shown in the diagram. `iflow.models` cuts long values and ends them with `…`;
 * the index holds them whole, so the part before the cut is searched. Null for a key the index leaves out.
 */
export function whereUsedQuery(key: string, value: unknown): string | null {
  const v = value == null ? '' : String(value);
  if (!v || SKIPPED_KEYS.has(key)) return null;
  return v.length > 2000 && v.endsWith('…') ? v.slice(0, -1) : v;
}

export interface HitGroup {
  iflow: string;
  elements: { element: string; node: string; name: string; label: string; hits: IndexEntry[] }[];
}

/** Hits grouped by iFlow, then by element, in the order the engine found them. */
export function groupHits(hits: IndexEntry[]): HitGroup[] {
  const groups = new Map<string, Map<string, HitGroup['elements'][number]>>();
  for (const h of hits) {
    let byElement = groups.get(h.iflow);
    if (!byElement) groups.set(h.iflow, (byElement = new Map()));
    let el = byElement.get(h.element);
    if (!el) byElement.set(h.element, (el = { element: h.element, node: h.node, name: h.name || h.element, label: h.label, hits: [] }));
    el.hits.push(h);
  }
  return [...groups].map(([iflow, els]) => ({ iflow, elements: [...els.values()] }));
}

/** The parts of a value around each case-insensitive match of the query, for highlighting. */
export function highlight(value: string, query: string): { text: string; match: boolean }[] {
  const q = query.trim().toLowerCase();
  if (!q) return [{ text: value, match: false }];
  const out: { text: string; match: boolean }[] = [];
  // Lower case can change a character's length ('İ' becomes two units): `from` maps each unit of `lower` to the
  // value's index of the character it came from.
  let lower = '';
  const from: number[] = [];
  for (let i = 0; i < value.length; ) {
    const ch = String.fromCodePoint(value.codePointAt(i)!);
    const lc = ch.toLowerCase();
    lower += lc;
    for (let k = 0; k < lc.length; k++) from.push(i);
    i += ch.length;
  }
  from.push(value.length);
  let at = 0;
  for (let i = lower.indexOf(q); i >= 0; i = lower.indexOf(q, i + q.length)) {
    let e = i + q.length;
    while (e < lower.length && from[e] === from[e - 1]) e++; // a match ending inside a character marks all of it
    const start = Math.max(from[i], at), end = from[e];
    if (end <= start) continue;
    if (start > at) out.push({ text: value.slice(at, start), match: false });
    out.push({ text: value.slice(start, end), match: true });
    at = end;
  }
  if (at < value.length) out.push({ text: value.slice(at), match: false });
  return out;
}

/** Per iFlow, each externalized parameter's value from `parameters.prop`. */
export function parameterValues(index: IndexedIflow[]): Map<string, Map<string, string>> {
  return new Map(index.map((i) => [i.iflow,
    new Map(i.parameters.filter((p) => p.value != null).map((p) => [p.name, p.value as string]))]));
}

/** The value with each `{{parameter}}` that has a value replaced by it (IflowIndex.PARAM); null if none has one. */
export function resolveParameters(value: string, params: Map<string, string> | undefined): string | null {
  let replaced = false;
  // A Content Modifier's table is XML text: a name in it is escaped once more (IflowIndex.unescapeXml).
  const table = value.trimStart().startsWith('<row');
  const entities: Record<string, string> = { lt: '<', gt: '>', amp: '&', apos: "'", quot: '"' };
  const out = value.replace(/\{\{([^{}]+)\}\}/g, (all, raw: string) => {
    const name = table ? raw.trim().replace(/&(lt|gt|amp|apos|quot);/g, (_, e: string) => entities[e]) : raw.trim();
    const v = params?.get(name);
    if (v == null) return all;
    replaced = true;
    return v;
  });
  return replaced ? out : null;
}

/** The iFlows' display names; a name that several iFlows share gets the iFlow's folder after it. */
export function iflowLabels(models: { iflow: string; name?: string | null }[]): Map<string, string> {
  const count = new Map<string, number>();
  for (const m of models) count.set(m.name ?? m.iflow, (count.get(m.name ?? m.iflow) ?? 0) + 1);
  return new Map(models.map((m) => {
    const name = m.name ?? m.iflow;
    return [m.iflow, count.get(name)! > 1 && name !== m.iflow ? `${name} · ${m.iflow}` : name];
  }));
}

export interface InventoryGroup {
  kind: string;
  label: string;
  /** Each distinct value with the number of places that use it, most used first, and what its parameters resolve to. */
  values: { value: string; count: number; resolved: string[] }[];
}

/** Ignoring case, then by code point: the same order on every machine, and in the MCP server (mcp/whereused.rs). */
function byText(a: string, b: string): number {
  const x = a.toLowerCase(), y = b.toLowerCase();
  return x < y ? -1 : x > y ? 1 : a < b ? -1 : a > b ? 1 : 0;
}

/** The overview of an empty search: the distinct addresses, credentials, queues, key aliases and files the iFlows use. */
export function inventory(index: IndexedIflow[]): InventoryGroup[] {
  const kinds = KINDS.filter(([id]) => id && id !== 'parameter');
  const params = parameterValues(index);
  const counts = new Map<string, Map<string, { count: number; resolved: Set<string> }>>(kinds.map(([id]) => [id, new Map()]));
  for (const i of index) {
    for (const e of i.entries) {
      const byValue = e.kind ? counts.get(e.kind) : undefined;
      if (!byValue || !e.value) continue;
      let v = byValue.get(e.value);
      if (!v) byValue.set(e.value, (v = { count: 0, resolved: new Set() }));
      v.count++;
      const r = resolveParameters(e.value, params.get(i.iflow));
      if (r != null) v.resolved.add(r);
    }
  }
  return kinds.map(([kind, label]) => ({ kind, label,
    values: [...counts.get(kind)!].map(([value, v]) => ({ value, count: v.count, resolved: [...v.resolved].sort() }))
      .sort((a, b) => b.count - a.count || byText(a.value, b.value)) }))
    .filter((g) => g.values.length);
}

/** For a search: each iFlow's parameters whose name or value contains the query (ignoring case); iFlows without one left out. */
export function matchingParameters(index: IndexedIflow[], query: string): IndexedIflow[] {
  const q = query.trim().toLowerCase();
  if (!q) return [];
  return index.map((i) => ({ ...i, parameters: i.parameters.filter((p) =>
    p.name.toLowerCase().includes(q) || (p.value ?? '').toLowerCase().includes(q)) }))
    .filter((i) => i.parameters.length);
}

/** For a search: each iFlow's headers and properties whose name contains the query (ignoring case); iFlows without one left out. */
export function matchingVariables(index: IndexedIflow[], query: string): IndexedIflow[] {
  const q = query.trim().toLowerCase();
  if (!q) return [];
  return index.map((i) => ({ ...i, variables: (i.variables ?? []).filter((v) => v.name.toLowerCase().includes(q)) }))
    .filter((i) => i.variables.length);
}

export interface TableHit {
  /** Each shown row's non-empty cells, by the cell's id (Action, Type, Name, Value, …). */
  rows: { id: string; text: string }[][];
  /** Rows of the table not shown because they do not contain the query. */
  hidden: number;
}

/**
 * A Content Modifier table (`<row><cell id='Name'>…</cell>…</row>…`, XML text in the property) as rows of cells, only
 * those containing the query, or all when none does (a hit by key name). Null for a value that is no table.
 */
export function tableHit(value: string, query: string): TableHit | null {
  if (!value.trimStart().startsWith('<row')) return null;
  const entities: Record<string, string> = { lt: '<', gt: '>', amp: '&', apos: "'", quot: '"' };
  const decode = (t: string) => t.replace(/&(lt|gt|amp|apos|quot);/g, (_, e: string) => entities[e]);
  const rows = [...value.matchAll(/<row>([\s\S]*?)<\/row>/g)].map((r) =>
    [...r[1].matchAll(/<cell id=['"]([^'"]*)['"]>([\s\S]*?)<\/cell>/g)]
      .map((c) => ({ id: c[1], text: decode(c[2]) })).filter((c) => c.text !== ''));
  if (!rows.length) return null;
  const q = query.trim().toLowerCase();
  const hits = q ? rows.filter((r) => r.some((c) => c.text.toLowerCase().includes(q))) : [];
  return hits.length ? { rows: hits, hidden: rows.length - hits.length } : { rows, hidden: 0 };
}
