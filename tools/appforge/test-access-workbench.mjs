import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { copyFile, mkdir, mkdtemp, readFile, rm, symlink } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { testRuntime } from '../test-runtime-fixture.mjs';
import { createAccessWorkbench } from './access-workbench.mjs';

const raw = testRuntime('raw');
const fixture = resolve(process.argv[2]);
const modules = join(raw, 'node_modules/@deepseek-ai');
const { Context } = await import(pathToFileURL(join(modules, 'cordis/lib/index.js')));
const { ToolRuntime } = await import(pathToFileURL(join(modules, 'dsh-tools/lib/index.js')));
const directory = await mkdtemp(resolve('app/build/appforge-access-'));
const workspace = join(directory, 'workspace');
const dependencies = { Context, ToolRuntime };
const inspect = 'appforge_inspect_apk';
const shell = 'bash';
const probe = { command: 'printf appforge-full-probe' };
let calls = 0;
let workbench;

async function dispatch(name, args) {
  calls++;
  return workbench.dispatch(name, args, new AbortController().signal);
}

async function rejected(name, args) {
  const result = await dispatch(name, args);
  assert.equal(result.isError, true, JSON.stringify(result));
}

async function succeeded(name, args) {
  const result = await dispatch(name, args);
  assert.equal(result.isError, false, JSON.stringify(result));
  return JSON.parse(result.content[0].text);
}

try {
  await mkdir(workspace);
  await copyFile(fixture, join(workspace, 'fixture.apk'));
  await symlink(fixture, join(workspace, 'link.apk'));
  const expected = createHash('sha256').update(await readFile(fixture)).digest('hex');
  workbench = await createAccessWorkbench(dependencies, workspace);
  const { owner } = workbench;
  assert.equal(owner.mode(), 'restricted');
  assert.equal((await succeeded(inspect, { file: 'fixture.apk' })).sha256, expected);
  await rejected(inspect, { file: '../fixture.apk' });
  await rejected(inspect, { file: fixture });
  await rejected(inspect, { file: 'link.apk' });
  await rejected(shell, probe);
  await rejected('run_code', { code: 'await tools.bash({command:"printf denied"})' });
  await rejected('plugin_install', { source: 'invalid-probe' });
  await rejected('enableFullAccess', {});

  owner.enableFullAccess();
  assert.equal(owner.mode(), 'full');
  assert.equal((await succeeded(shell, probe)).stdout, 'appforge-full-probe');
  owner.revokeFullAccess();
  assert.equal(owner.mode(), 'restricted');
  await rejected(shell, probe);
  assert.equal((await succeeded(inspect, { file: 'fixture.apk' })).sha256, expected);

  owner.enableFullAccess();
  await owner.close();
  await assert.rejects(() => dispatch(shell, probe), /APPFORGE_WORKBENCH_CLOSED/);
  await assert.rejects(() => dispatch(inspect, { file: 'fixture.apk' }), /APPFORGE_WORKBENCH_CLOSED/);
  assert.throws(() => owner.enableFullAccess(), /APPFORGE_WORKBENCH_CLOSED/);
  workbench = await createAccessWorkbench(dependencies, workspace);
  assert.equal(workbench.owner.mode(), 'restricted');
  await rejected(shell, probe);
  console.log(JSON.stringify({ status: 'PASS', runtime: 'locked official ToolRuntime', calls }));
} finally {
  await workbench?.owner.close();
  await rm(directory, { recursive: true });
}
