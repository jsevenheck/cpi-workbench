// Starts `cpi-workbench mcp` the way an MCP client does (a child process with piped stdio) and checks
// both protocol eras and a run on each kind of engine. CI runs it against the release build on every OS,
// which on Windows is a GUI-subsystem executable.
//   node scripts/mcp-smoke.mjs <cpi-workbench binary> <project folder>
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import readline from 'node:readline';

const [binArg, projectArg] = process.argv.slice(2);
if (!binArg || !projectArg) {
  console.error('usage: node scripts/mcp-smoke.mjs <cpi-workbench binary> <project folder>');
  process.exit(2);
}
const [bin, project] = [path.resolve(binArg), path.resolve(projectArg)];

const waiting = new Map();
function start(args, options = {}) {
  const c = spawn(bin, ['mcp', ...args], { stdio: ['pipe', 'pipe', 'inherit'], windowsHide: true, ...options });
  readline.createInterface({ input: c.stdout }).on('line', (line) => {
    const msg = JSON.parse(line);
    waiting.get(msg.id)?.(msg);
    waiting.delete(msg.id);
  });
  return c;
}
let child = start(['--project', project]);
const timer = setTimeout(() => fail('no answer within 120 s'), 120_000);

let nextId = 1;
function request(method, params) {
  const id = nextId++;
  child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id, method, params }) + '\n');
  return new Promise((resolve) => waiting.set(id, resolve));
}
const meta = { 'io.modelcontextprotocol/protocolVersion': '2026-07-28', 'io.modelcontextprotocol/clientCapabilities': {},
  'io.modelcontextprotocol/clientInfo': { name: 'mcp-smoke', version: '1' } };

function fail(message) {
  console.error('MCP smoke test failed:', message);
  child.kill();
  process.exit(1);
}
function check(cond, message, detail) {
  if (!cond) fail(`${message}: ${JSON.stringify(detail)}`);
  console.log('ok -', message);
}

const discover = await request('server/discover', { _meta: meta });
check(discover.result?.supportedVersions?.[0] === '2026-07-28', 'server/discover (2026-07-28)', discover);

const init = await request('initialize', { protocolVersion: '2025-11-25', capabilities: {}, clientInfo: { name: 'mcp-smoke', version: '1' } });
check(init.result?.protocolVersion === '2025-11-25', 'initialize (2025-11-25)', init);
child.stdin.write(JSON.stringify({ jsonrpc: '2.0', method: 'notifications/initialized' }) + '\n');

const list = await request('tools/list', {});
check(list.result?.tools?.length === 14, 'tools/list', list);
const prompts = await request('prompts/list', {});
check(prompts.result?.prompts?.[0]?.name === 'develop_step', 'prompts/list', prompts);

async function tool(name, args) {
  const r = await request('tools/call', { name, arguments: args, _meta: meta });
  if (r.result?.isError) fail(`${name}: ${r.result.content?.[0]?.text}`);
  return r.result?.structuredContent;
}

const info = await tool('project_info', {});
check(info.runtimes.every((r) => r.installed), 'all runtimes installed', info.runtimes);

const file = await tool('read_file', { path: 'cpi-workbench.json' });
check(typeof file.content === 'string' && file.totalLines >= 0, 'read_file', file);
const ref = await tool('reference', { topic: 'script-api' });
check(ref.text.includes('getMappedValue'), 'reference (generated into the release build)', ref.text.slice(0, 200));

const xslt = await tool('run_xslt', { runtime: 'both', body: '<a/>', headers: { h: 'hello' },
  mapping: "<xsl:stylesheet version='2.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'><xsl:param name='h'/>"
    + "<xsl:output method='text'/><xsl:template match='/'><xsl:value-of select='$h'/></xsl:template></xsl:stylesheet>" });
check(xslt.runs.every((r) => r.result?.output?.body === 'hello'), 'run_xslt on both Saxon lines', xslt);

for (const runtime of ['groovy-1.x', 'groovy-2.x']) {
  const g = await tool('run_groovy', { runtime, body: 'abc', script: 'def processData(m) { m.setBody(m.getBody(String).reverse()); m }' });
  check(g.output?.body === 'cba', `run_groovy on ${runtime}`, g);
}

const route = await tool('run_flow_step', { headers: { SenderId: 'ERP' }, step: { type: 'router', config: { routes: [
  { name: 'ERP', expressionType: 'nonxml', condition: "${header.SenderId} = 'ERP'", default: false },
  { name: 'Other', expressionType: 'nonxml', condition: '', default: true }] } } });
check(route.taken === 'ERP', 'run_flow_step (Router, Camel Simple)', route);

const first = await tool('run_groovy', { runtime: 'groovy-1.x', body: 'abc', headers: { h: 'x' },
  script: 'def processData(m) { m.setBody(m.getBody(String).toUpperCase()); m }' });
const next = await tool('run_groovy', { runtime: 'groovy-2.x', messageFrom: first.runId,
  script: "def processData(m) { m.setBody(m.getBody(String) + m.getHeaders()['h']); m }" });
check(next.output?.body === 'ABCx', 'messageFrom passes a run on by its runId', next);

const filtered = await tool('run_flow_step', { body: '<a><b>2</b><b>3</b></a>',
  headers: { first: `marker function:simple('\${header.qty}') and "quotes"`, qty: '2' },
  step: { type: 'filter', config: { valueType: 'string',
    expression: `//b[contains(function:simple("\${header.first}"), 'marker')][. = function:simple('\${header.qty}')][. = function:simple('\${header.qty}')]` } } });
check(filtered.ok && filtered.body === '2', 'Filter leaves call-like text in substituted values literal', filtered);

// Bytes and metadata travel through a header/property-only Content Modifier, not via a text preview.
const payload = '<order>Grüße</order>\n';
const gz = await tool('run_flow_step', { body: payload, headers: { Keep: 'yes' },
  step: { type: 'encoder', config: { scheme: 'gzipCompress' } } });
check(gz.output?.binary === true && typeof gz.output.bodyBase64 === 'string', 'GZIP Encoder returns bytes', gz);
const cm = await tool('run_flow_step', { messageFrom: gz.runId, step: { type: 'contentModifier', config: {
  headers: [{ name: 'Encoding', value: 'gzip' }], properties: [{ name: 'Processed', value: 'yes' }],
} } });
check(cm.output?.binary === true && cm.output.bodyBase64 === gz.output.bodyBase64 && !('body' in cm.output),
  'Content Modifier preserves the exact GZIP bytes', cm);
const gunzip = await tool('run_flow_step', { messageFrom: cm.runId,
  step: { type: 'decoder', config: { scheme: 'gzipDecompress' } } });
const row = (table, name) => gunzip.output?.[table]?.find((r) => r.name === name)?.value;
check(gunzip.output?.body === payload && row('headers', 'Keep') === 'yes' && row('headers', 'Encoding') === 'gzip'
  && row('properties', 'Processed') === 'yes', 'Decoder receives the bytes, headers and properties via messageFrom', gunzip);

async function stop() {
  const exited = new Promise((resolve) => child.on('exit', resolve));
  child.stdin.end();
  return exited;
}
const code = await stop();
check(code === 0, 'exits when stdin closes', code);

// As Claude Desktop starts it without a folder: no project argument, and a working directory that is no project.
const { CLAUDE_PROJECT_DIR: _, ...env } = process.env;
const elsewhere = fs.mkdtempSync(path.join(os.tmpdir(), 'mcp-smoke-'));
child = start([], { cwd: elsewhere, env });
const none = await tool('project_info', {});
check(typeof none.temporary === 'string' && fs.existsSync(none.project), 'no folder: a temporary project', none);
await tool('save_file', { path: 'mappings/x.xsl', content: '<x/>' });
const inline = await tool('run_groovy', { body: 'abc', script: 'def processData(m) { m.setBody(m.getBody(String).reverse()); m }' });
check(inline.output?.body === 'cba', 'no folder: run_groovy', inline);
check(await stop() === 0 && !fs.existsSync(none.project) && fs.readdirSync(elsewhere).length === 0,
  'the temporary project is deleted at the end', none.project);

// Some clients kill the server (Codex): the next start deletes what it left.
child = start([], { cwd: elsewhere, env });
const killed = (await tool('project_info', {})).project;
await new Promise((resolve) => { child.on('exit', resolve); child.kill('SIGKILL'); });
await new Promise((resolve) => setTimeout(resolve, 1000)); // its engines stop
child = start([], { cwd: elsewhere, env });
await tool('project_info', {});
check(!fs.existsSync(killed), "a killed server's temporary project is deleted at the next start", killed);
await stop();
fs.rmdirSync(elsewhere);
clearTimeout(timer);
