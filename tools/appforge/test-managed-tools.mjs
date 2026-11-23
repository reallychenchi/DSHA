// 实际锁定 ToolRuntime + APK 许可客户端；仅将固定 guest SDK 路径映射到 APK 原文件。
import assert from 'node:assert/strict';
import Module, { createRequire } from 'node:module';
import { createServer } from 'node:http';
import { mkdir, mkdtemp, readFile, realpath, rename, rm, symlink, writeFile } from 'node:fs/promises';
import { resolve, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { once } from 'node:events';
import { randomUUID } from 'node:crypto';
import { testRuntime } from '../test-runtime-fixture.mjs';
import { managedTools } from '../../app/src/appforge/assets/appforge-managed-tools.mjs';
import { managedToolFailureCode } from '../../app/src/appforge/assets/appforge-build-error.mjs';

const root = testRuntime('managed');
const load = name => import(pathToFileURL(join(root, 'node_modules/@deepseek-ai', name, 'lib/index.js')));
const { Context } = await load('cordis');
const { ToolRuntime } = await load('dsh-tools');
const directory = await realpath(await mkdtemp(resolve('app/build/appforge-managed-')));
const run = randomUUID(), token = 'a'.repeat(64);
let active = true, effects = 0, queries = 0;
const server = createServer((req, res) => {
  assert.equal(req.url, '/v1/consent');
  assert.equal(req.headers.authorization, 'Bearer ' + token);
  queries++;
  res.end(JSON.stringify({ result: JSON.stringify(active
    ? { schema: 1, available: true, globalAllow: false, revision: 0,
        installationId: run, bridgeRunId: run, webGeneration: 1, runtimeInstanceId: run + ':1' }
    : { schema: 1, available: false }) }));
});
server.listen(0, '127.0.0.1');
await once(server, 'listening');
Object.assign(process.env, { APPFORGE_CONSENT_ID: run, APPFORGE_CONSENT_TOKEN: token,
  APPFORGE_CONSENT_PACKAGE: 'dsh.android.client.appforge', APPFORGE_CONSENT_PORT: String(server.address().port) });
const require = createRequire(import.meta.url);
const sdk = require('../../app/src/appforge/assets/appforge-command-consent.cjs');
const original = Module._load;
Module._load = function(name, ...args) {
  return name === '/run/dsha-launcher/native-consent.cjs' ? sdk : original.call(this, name, ...args);
};
const contexts = [];
async function tools(phase, path = directory) {
  const ctx = new Context();
  contexts.push(ctx);
  ctx.provide('systemPrompt', { tools() {}, context() {}, getContextOrder() { return 10; } });
  return managedTools(ctx, ToolRuntime, path, phase, 'owned-skill');
}
try {
  await writeFile(join(directory, 'input.apk'), 'self-owned test input');
  const analyze = await tools('analyze');
  analyze.register('appforge_analyze_apk', 'Controlled analysis', async () => {
    effects++;
    return { bytes: (await readFile(join(directory, 'input.apk'))).length };
  });
  assert.equal((await analyze.invoke('appforge_analyze_apk', {})).isError, false);
  assert.equal(effects, 1);
  await assert.rejects(analyze.invoke('appforge_analyze_apk', { file: '../outside.apk' }), /ARGUMENTS/);
  await assert.rejects(analyze.invoke('skill', { name: '../outside' }), /ARGUMENTS/);
  for (const name of ['bash', 'run_code', 'plugin_install', 'appforge_build_apk']) {
    await assert.rejects(analyze.invoke(name, {}), /TOOL_BLOCKED/);
    assert.equal((await analyze.runtime.execute({ name, arguments: {}, callId: name,
      signal: AbortSignal.timeout(3000) })).isError, true);
    assert.throws(() => analyze.register(name, 'Blocked', () => { effects++; }), /TOOL_BLOCKED/);
  }
  assert.equal(effects, 1);
  const build = await tools('build');
  build.register('appforge_build_apk', 'Controlled build', async () => { effects++; return {}; });
  assert.equal((await build.invoke('appforge_build_apk', {})).isError, false);
  assert.equal(effects, 2);
  const failedBuild = await tools('build');
  failedBuild.register('appforge_build_apk', 'Owned compiler rejection', async () => {
    throw Error('APPFORGE_GENERAL_BUILD_REBUILD_FAILED');
  });
  const failedResult = await failedBuild.invoke('appforge_build_apk', {});
  assert.equal(failedResult.isError, true);
  assert.equal(failedResult.content[0].text, 'Error: APPFORGE_GENERAL_BUILD_REBUILD_FAILED');
  assert.equal(managedToolFailureCode(failedResult), 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED');
  assert.equal(effects, 2);
  for (const error of [undefined, { message: 'unknown /private/diagnostic' },
    { message: 'Error: APPFORGE_GENERAL_BUILD_REBUILD_FAILED' },
    { message: 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED\n' },
    { message: 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED\nextra' }]) {
    assert.equal(managedToolFailureCode({ isError: true, error,
      content: [{ type: 'text', text: 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED' }] }), 'APPFORGE_HARNESS_FAILED');
  }
  assert.equal(managedToolFailureCode({ isError: false,
    error: { message: 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED' } }), 'APPFORGE_HARNESS_FAILED');
  active = false;
  assert.equal((await build.invoke('appforge_build_apk', {})).isError, true);
  assert.equal(effects, 2);
  active = true;
  await symlink(directory, directory + '-link');
  await assert.rejects(tools('analyze', directory + '-link'), /WORKSPACE_CHANGED/);
  await rename(directory, directory + '-original');
  await mkdir(directory);
  await assert.rejects(analyze.invoke('appforge_analyze_apk', {}), /WORKSPACE_CHANGED/);
  assert.equal(effects, 2);
  console.log(JSON.stringify({ status: 'PASS', runtime: 'locked managed ToolRuntime',
    nativeTransport: 'APK client with globalAllow=false', effects, queries,
    checks: ['analysis', 'build', 'phase whitelist', 'general tools denied', 'outside arguments denied',
      'structured build error retained', 'display text never treated as error code',
      'revoked native consent', 'linked workspace denied', 'replaced workspace denied'] }));
} finally {
  for (const ctx of contexts) await ctx.fiber.dispose();
  Module._load = original;
  server.close();
  await Promise.all([directory, directory + '-original', directory + '-link'].map(path => rm(path, { recursive: true, force: true })));
}
