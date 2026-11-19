import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { mkdtemp, mkdir, readFile, realpath, rename, symlink, writeFile } from 'node:fs/promises';
import { randomUUID, createHash } from 'node:crypto';
import { join, resolve } from 'node:path';
import { promisify } from 'node:util';
import { toolReceipts, receiptFileHash } from '../../app/src/appforge/assets/appforge-tool-receipts.mjs';

const exec = promisify(execFile);
const base = await realpath(await mkdtemp(resolve('build/appforge/tool-receipts-test-')));
const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const secret = 'sk-synthetic-never-share-with-receipts';
const python = '/usr/bin/python3';
const script = `import sys, time, os, signal\nprint('APPFORGE_PYTHON_RUNTIME '+'.'.join(map(str,sys.version_info[:3])),file=sys.stderr,flush=True)\nmode=sys.argv[1]\nif mode=='fail': print('private '+sys.argv[-1],file=sys.stderr);sys.exit(7)\nif mode=='signal': os.kill(os.getpid(),signal.SIGTERM)\nif mode=='wait': time.sleep(30)\nif mode=='output': print('x'*100000)\nprint('private '+sys.argv[-1])\n`;
let checks = 0;
async function fixture(phase = 'scan') {
  const directory = join(base, randomUUID()); await mkdir(directory);
  await writeFile(join(directory, 'appforge-general-harness.mjs'), 'owned inert runner identity fixture');
  await writeFile(join(directory, 'input.apk'), 'owned inert APK input identity fixture');
  await writeFile(join(directory, 'appforge_apk_analysis.py'), script);
  const inputSha = digest(await readFile(join(directory, 'input.apk')));
  const paths = { java: 'jre/bin/java', apktool: 'lib/apktool.jar', jadx: 'lib/jadx.jar', aapt2: 'bin/aapt2' };
  const identities = Buffer.from(JSON.stringify({ schema: 1, toolchainSha256: 'a'.repeat(64),
    tools: Object.fromEntries(['java', 'apktool', 'jadx', 'aapt2'].map(name => [name,
      { file: paths[name], sha256: 'b'.repeat(64), upstreamSha256: 'c'.repeat(64), version: 'owned-test-fixture', versionSource: 'verified-release-asset' }])) }));
  await writeFile(join(directory, 'appforge-tool-identities.json'), identities);
  const recorder = await toolReceipts(directory, phase, inputSha, 'appforge-general-harness.mjs', identities);
  const file = join(directory, 'tool-receipts-' + phase + '.json');
  async function run(mode, options = {}, signal) {
    const args = [join(directory, 'appforge_apk_analysis.py'), mode, secret];
    return recorder.run({ tool: 'python3', executable: python, artifact: join(directory, 'appforge_apk_analysis.py'), args, signal },
      () => exec(python, args, { timeout: 1000, maxBuffer: 200000, ...options, signal }));
  }
  return { directory, recorder, file, run, state: async () => JSON.parse(await readFile(file)) };
}

const one = await fixture();
assert.equal((await one.state()).executions.length, 0); checks++;
assert.ok((await one.run('ok')).stdout.includes(secret));
let record = (await one.state()).executions[0];
assert.equal(record.outcome, 'SUCCEEDED'); assert.equal(record.exitCode, 0);
assert.equal(record.versionSource, 'running-interpreter');
assert.match(record.version, /^[0-9]+\.[0-9]+\.[0-9]+$/); checks++;
assert.equal(record.inputFiles.find(row => row.file === 'input.apk').sha256, (await one.state()).inputSha256);
assert.equal(record.inputFiles.find(row => row.file === 'appforge_apk_analysis.py').sha256, record.artifactSha256); checks++;
assert.ok(record.finishedMs >= record.startedMs && record.durationMs >= 0); checks++;
await assert.rejects(one.run('fail'), error => error.code === 7);
record = (await one.state()).executions[1]; assert.equal(record.exitCode, 7); assert.equal(record.outcome, 'FAILED'); checks++;
await assert.rejects(one.run('signal'), error => error.signal === 'SIGTERM');
record = (await one.state()).executions[2]; assert.equal(record.signal, 'SIGTERM'); assert.equal(record.exitCode, undefined); checks++;
await assert.rejects(one.run('wait', { timeout: 70 }));
record = (await one.state()).executions[3]; assert.equal(record.outcome, 'TIMED_OUT'); assert.equal(record.exitCode, undefined); checks++;
await assert.rejects(one.run('output', { maxBuffer: 1024 }));
record = (await one.state()).executions[4]; assert.equal(record.outcome, 'OUTPUT_LIMIT'); checks++;
const abort = new AbortController();
const pending = one.run('wait', {}, abort.signal); setTimeout(() => abort.abort(), 70);
await assert.rejects(pending); record = (await one.state()).executions[5]; assert.equal(record.outcome, 'CANCELLED'); checks++;
await one.recorder.close(); assert.equal((await one.state()).closed, true); checks++;
const raw = await readFile(one.file, 'utf8');
assert.ok(!raw.includes(secret) && !raw.includes(base) && !raw.includes('/Users/') && !raw.includes('private ')); checks++;
await assert.rejects(one.run('ok'), /APPFORGE_TOOL_RECEIPT_INVALID/); checks++;

const unfinished = await fixture('build');
let release; const blocked = new Promise(resolve => { release = resolve; });
const started = unfinished.recorder.run({ tool: 'python3', executable: python, artifact: join(unfinished.directory, 'appforge_apk_analysis.py'),
  args: ['owned-fixture'], signal: new AbortController().signal }, () => blocked);
for (let attempt = 0; attempt < 100 && !(await unfinished.state()).executions.length; attempt++)
  await new Promise(resolve => setTimeout(resolve, 5));
record = (await unfinished.state()).executions[0];
assert.equal(record.outcome, 'UNFINISHED'); assert.equal(record.exitCode, undefined); checks++;
await assert.rejects(unfinished.recorder.close(), /APPFORGE_TOOL_RECEIPT_INVALID/); checks++;
release({ stdout: '', stderr: '' }); await started; await unfinished.recorder.close();
assert.equal((await unfinished.state()).executions[0].warningCode, 'APPFORGE_TOOL_VERSION_UNAVAILABLE'); checks++;
const changed = await fixture();
await rename(changed.file, changed.file + '.original'); await writeFile(changed.file, '{}');
await assert.rejects(changed.run('ok'), /APPFORGE_TOOL_RECEIPT_INVALID/); checks++;
const link = await fixture();
await symlink(join(link.directory, 'input.apk'), join(link.directory, 'linked.apk'));
await assert.rejects(link.recorder.run({ tool: 'python3', executable: python, artifact: join(link.directory, 'appforge_apk_analysis.py'),
  args: [join(link.directory, 'linked.apk')] }, () => { throw Error('must not run'); }), /APPFORGE_TOOL_RECEIPT_INVALID/); checks++;
await assert.rejects(receiptFileHash(join(link.directory, 'linked.apk')), /APPFORGE_TOOL_RECEIPT_INVALID/); checks++;
const persistence = await fixture();
const actualFailure = Object.assign(Error('owned child failure'), { code: 7, stdout: '', stderr: '' });
await assert.rejects(persistence.recorder.run({ tool: 'python3', executable: python,
  artifact: join(persistence.directory, 'appforge_apk_analysis.py'), args: [] }, async () => {
    await rename(persistence.file, persistence.file + '.original'); await writeFile(persistence.file, '{}');
    throw actualFailure;
  }), error => error === actualFailure && error.cause?.message === 'APPFORGE_TOOL_RECEIPT_INVALID'); checks++;

console.log(JSON.stringify({ status: 'PASS', checks, directory: base, completeSnapshotDirectory: one.directory,
  evidence: 'real host Python subprocesses; fixture tool identity metadata; no Android or release-asset execution claim' }));
