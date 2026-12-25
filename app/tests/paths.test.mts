// Unit tests of path comparison: node --test tests/
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isArchive, pathKey, projectPath, shownInTree, namesFile } from '../src/lib/paths.ts';

test('pathKey gives every spelling of a project path the same key', () => {
  const key = pathKey('scripts/new-script.groovy');
  for (const p of ['scripts/./new-script.groovy', 'scripts//new-script.groovy', 'scripts\\new-script.groovy',
    './Scripts/New-Script.groovy', 'mappings/../scripts/new-script.groovy', '/scripts/new-script.groovy']) {
    assert.equal(pathKey(p), key, p);
  }
  assert.notEqual(pathKey('scripts/other.groovy'), key);
});

test('projectPath: a case-relative file as a project path, keeping ".." above the root', () => {
  assert.equal(projectPath('tests/case', 'note.txt'), 'tests/case/note.txt');
  assert.equal(projectPath('tests/case', '../../inputs/./a.pdf'), 'inputs/a.pdf');
  // Above the project root the ".." stay, so the engine refuses the file instead of reading another one.
  assert.equal(projectPath('tests/case', '../../../etc/passwd'), '../etc/passwd');
  assert.equal(projectPath('', 'a/b'), 'a/b');
  // Absolute paths stay as written, so the engine refuses them instead of reading a file inside the project.
  assert.equal(projectPath('tests/case', '/etc/x.txt'), '/etc/x.txt');
  assert.equal(projectPath('tests/case', 'C:\\data\\x.txt'), 'C:\\data\\x.txt');
  assert.equal(projectPath('tests/case', 'C:/data/x.txt'), 'C:/data/x.txt');
  assert.equal(projectPath('tests/case', '\\\\server\\share\\x.txt'), '\\\\server\\share\\x.txt');
  assert.equal(projectPath('tests/case', '..\\..\\..\\x.txt'), '../x.txt', 'backslashes as separators');
});

test('a diagnostic belongs to the file its URI names, also with spaces and umlauts', () => {
  assert.ok(namesFile('file:///tmp/p/m/%C3%A4%20b.xsl', 'm/ä b.xsl'));
  assert.ok(namesFile('cpiwb:/m/ä%20b.xsl', 'm/ä b.xsl'));
  assert.ok(namesFile('cpiwb:/mapping.xsl', 'mapping.xsl'));
  assert.ok(namesFile('100%.xsl', '100%.xsl'), 'no escape');
  assert.ok(!namesFile('file:///tmp/p/types.xsd', 'main.xsd'));
  assert.ok(!namesFile('file:///tmp/p/xmain.xsd', 'main.xsd'));
  const files = ['map.xsl', 'lib/map.xsl'];
  assert.ok(!namesFile('file:///tmp/p/lib/map.xsl', 'map.xsl', files), 'the included file of the same name');
  assert.ok(namesFile('file:///tmp/p/lib/map.xsl', 'lib/map.xsl', files));
  assert.ok(namesFile('file:///tmp/p/map.xsl', 'map.xsl', files));
});

test('the sidebar lists the archives a Decoder reads, with the files a tab opens', () => {
  for (const p of ['inputs/order.zip', 'inputs/long.xml.gz', 'archives/Order.ZIP', 'inputs/a.GZ']) {
    assert.ok(shownInTree(p), p);
    assert.ok(isArchive(p), p);
  }
  for (const p of ['mappings/a.xsl', 'scripts/a.groovy', 'scripts/a.gsh', 'inputs/a.csv']) {
    assert.ok(shownInTree(p), p);
    assert.ok(!isArchive(p), p);
  }
  for (const p of ['inputs/a.pdf', 'inputs/zip', 'inputs/a.gzip', 'README.md']) assert.ok(!shownInTree(p), p);
});
