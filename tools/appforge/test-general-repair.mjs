import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { buildRepairContext, repairModelPayload } from '../../app/src/appforge/assets/appforge-general-repair.mjs';
import { generalRebuildFailureCode } from '../../app/src/appforge/assets/appforge-build-error.mjs';

const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const candidate = 'a'.repeat(64), failure = 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED';
const metadata = { inputSha: 'b'.repeat(64), sourcePackage: 'org.example.reader', targetPackage: 'org.example.reader.appforge', versionCode: 7 };
const plan = { schema: 2, recipe: 'appforge-structured-v2', planner: 'deepseek', ...metadata, analysisSha: 'c'.repeat(64),
  selections: [{ candidateId: candidate, after: false }] };
const previous = Buffer.from(JSON.stringify(plan)), id = randomUUID();
const context = { previousTask: id, previousPlanSha256: digest(previous), failureCode: failure };
const payload = { request: 'Remove sponsored card', analysis: { candidates: [{ id: candidate, value: true }] } };
let checks = 0;
assert.equal(buildRepairContext(metadata, false), undefined); checks++;
assert.deepEqual(buildRepairContext({ ...metadata, buildReplanAllowed: true, repair: context }, false), context); checks++;
for (const change of [{ repair: context }, { buildReplanAllowed: false, repair: context },
  { buildReplanAllowed: 'true' }, { buildReplanAllowed: true, repair: { ...context, path: '/private/owned' } },
  { buildReplanAllowed: true, repair: { ...context, failureCode: 'APPFORGE_NATIVE_SIGNING_FAILED' } },
  { buildReplanAllowed: true, repair: { ...context, previousTask: '1-1-1-1-1' } }]) {
  assert.throws(() => buildRepairContext({ ...metadata, ...change }, false), /APPFORGE_GENERAL_REPLAN_INVALID/); checks++;
}
assert.throws(() => buildRepairContext({ ...metadata, buildReplanAllowed: true, repair: context }, true), /APPFORGE_GENERAL_REPLAN_INVALID/); checks++;
const model = repairModelPayload(payload, previous, context, metadata, plan.analysisSha);
assert.deepEqual(model.repair, { failureCode: failure, previousChanges: plan.selections }); checks++;
assert.ok(!JSON.stringify(model).includes(id) && !JSON.stringify(model).includes('previousPlanSha256')); checks++;
assert.throws(() => repairModelPayload(payload, previous, context, { ...metadata, inputSha: 'd'.repeat(64) }, plan.analysisSha), /APPFORGE_GENERAL_REPLAN_INVALID/); checks++;
assert.throws(() => repairModelPayload(payload, previous, context, metadata, 'e'.repeat(64)), /APPFORGE_GENERAL_REPLAN_INVALID/); checks++;
assert.throws(() => repairModelPayload(payload, Buffer.from('{}'), context, metadata, plan.analysisSha), /APPFORGE_GENERAL_REPLAN_INVALID/); checks++;
for (const selections of [[{ candidateId: 'f'.repeat(64), after: false }], [{ candidateId: candidate, after: 'false' }],
  [{ candidateId: candidate, after: false, path: '/private/owned' }], [plan.selections[0], plan.selections[0]]]) {
  const bytes = Buffer.from(JSON.stringify({ ...plan, selections }));
  assert.throws(() => repairModelPayload(payload, bytes, { ...context, previousPlanSha256: digest(bytes) }, metadata, plan.analysisSha), /APPFORGE_GENERAL_REPLAN_INVALID/); checks++;
}

const tree = '/owned-fixture/patched';
const resource = `W: ${tree}/res/values/bools.xml:1: error: invalid bool.\nException in thread "main" brut.androlib.exceptions.AndrolibException: compiler\n`;
assert.equal(generalRebuildFailureCode({ code: 1, stderr: resource }, tree), failure); checks++;
assert.equal(generalRebuildFailureCode({ code: 1, stderr: resource.replaceAll('\n', '\r\n') }, tree), failure); checks++;
const smali = `${tree}/smali_classes2/org/Owned.smali[29,4] extraneous input\nException in thread "main" brut.androlib.exceptions.AndrolibException: Could not smali file: ${tree}/smali_classes2/org/Owned.smali\n`;
assert.equal(generalRebuildFailureCode({ code: 1, stderr: smali }, tree), failure); checks++;
for (const change of [{ code: 0 }, { code: 'ENOENT' }, { code: 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER' }, { killed: true }, { signal: 'SIGKILL' },
  { cause: Error('owned receipt persistence fault') }, { stderr: resource + 'java.lang.OutOfMemoryError' },
  { stderr: resource + 'Permission denied' }, { stderr: resource.replaceAll(tree, '/other/tree') }, { stderr: 'unknown failure' }]) {
  assert.equal(generalRebuildFailureCode({ code: 1, stderr: resource, ...change }, tree), null); checks++;
}
assert.equal(generalRebuildFailureCode({ code: 'ENOSPC' }, tree), 'APPFORGE_HARNESS_BUILD_STORAGE_INSUFFICIENT'); checks++;
const proof = { status: 'PASS', checks, scope: 'strict payload and failure classification; synthetic diagnostics unless actualProbe is present' };
if (process.argv[2]) {
  const root = resolve(process.argv[2]), rows = JSON.parse(await readFile(resolve(root, 'actual-build-failures.json')));
  assert.deepEqual(rows.map(row => row.case), ['resource', 'smali']);
  proof.actualProbe = [];
  for (const row of rows) {
    const stderr = await readFile(resolve(root, row.case + '-stderr.txt'), 'utf8');
    assert.ok(Number.isInteger(row.exitCode) && row.exitCode > 0);
    assert.equal(generalRebuildFailureCode({ code: row.exitCode, stderr }, resolve(root, row.case)), failure);
    proof.actualProbe.push({ case: row.case, exitCode: row.exitCode, stderrSha256: digest(stderr) });
  }
}
console.log(JSON.stringify(proof));
