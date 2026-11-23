// 使用锁定的真实 Harness SDK 和本机 SSE 服务，验证通用计划的边界和请求次数。
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import Module, { createRequire } from 'node:module';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { testRuntime } from '../test-runtime-fixture.mjs';
import { proposeGeneralPatch } from '../../app/src/appforge/assets/appforge-general-planner.mjs';
import { repairModelPayload } from '../../app/src/appforge/assets/appforge-general-repair.mjs';
import { createHash } from 'node:crypto';

const require = createRequire(join(testRuntime('managed'), 'package.json'));
const load = name => import(pathToFileURL(require.resolve('@deepseek-ai/' + name)));
const original = Module._load;
const id = randomUUID();
Module._load = function (name, ...args) {
  if (name !== '/run/dsha-launcher/native-consent.cjs') return original.call(this, name, ...args);
  return { readConnection: () => ({ applicationId: 'fixture.appforge', generation: 1 }),
    bridgeFetch: async () => ({ schema: 1, available: true, globalAllow: false, revision: 0,
      installationId: id, bridgeRunId: id, webGeneration: 1, runtimeInstanceId: id + ':1' }) };
};
const candidate = 'a'.repeat(64), good = { changes: [{ candidateId: candidate, after: false }] };
const payload = { request: 'Remove the sponsored card and preserve the article.', analysis: { schema: 1,
  packageName: 'org.example.reader', codeReferencesAreHints: true, sdkHintsAreProof: false,
  candidates: [{ id: candidate, kind: 'boolean-method', value: true, method: 'showSponsoredCard()Z',
    classDescriptor: 'Lorg/example/Reader;', evidence: ['if (showSponsoredCard()) { addSponsoredCard(); }'] },
    { id: 'c'.repeat(64), kind: 'resource-string', value: 'Sponsored area', name: 'ad_caption', qualifier: 'values' }] } };
const results = [];
for (const scenario of ['valid', 'correct-once', 'exhausted', 'unsupported', 'io-failure', 'cancel', 'wrong-type',
  'repair-valid', 'repair-correct-once', 'repair-unsupported', 'repair-repeated-plan',
  'output-limit', 'repair-output-limit']) {
  let requests = 0, validations = 0;
  const parentTask = randomUUID();
  const parent = Buffer.from(JSON.stringify({ schema: 2, recipe: 'appforge-structured-v2', planner: 'deepseek', inputSha: 'd'.repeat(64),
    sourcePackage: 'org.example.reader', targetPackage: 'org.example.reader.appforge', versionCode: 7,
    analysisSha: 'e'.repeat(64), selections: [{ candidateId: 'c'.repeat(64), after: 'Owned prior failed selection' }] }));
  const data = scenario.startsWith('repair-') ? repairModelPayload(payload, parent,
    { previousTask: parentTask, previousPlanSha256: createHash('sha256').update(parent).digest('hex'), failureCode: 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED' },
    { inputSha: 'd'.repeat(64), sourcePackage: 'org.example.reader', targetPackage: 'org.example.reader.appforge', versionCode: 7 }, 'e'.repeat(64)) : payload;
  const abort = new AbortController();
  const server = createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const body = JSON.parse(Buffer.concat(chunks));
    requests++;
    assert.equal(body.tools?.length ?? 0, 0);
    assert.equal(body.max_tokens, 8192, 'Keep a bounded output budget that also admits reasoning');
    assert.equal(body.thinking.type, 'enabled', 'Do not disable the existing reasoning behavior');
    const sent = JSON.stringify(body);
    assert.ok(sent.includes(payload.request));
    assert.ok(!sent.includes('owned-general-private'), 'SDK must not add private task paths to the model request');
    assert.ok(!sent.includes(parentTask), 'Parent task identity must stay local');
    if (scenario.startsWith('repair-')) {
      assert.ok(sent.includes('APPFORGE_GENERAL_BUILD_REBUILD_FAILED') && sent.includes('previousChanges'));
      assert.ok(!sent.includes('previousPlanSha256') && !sent.includes('stderr'));
    }
    let reply = good;
    if (['correct-once', 'repair-correct-once'].includes(scenario) && requests === 1) reply = { changes: [...good.changes], command: 'echo forbidden' };
    if (scenario === 'exhausted') reply = { changes: [{ candidateId: 'b'.repeat(64), after: false }] };
    if (['unsupported', 'repair-unsupported'].includes(scenario)) reply = { unsupported: true };
    if (scenario === 'wrong-type') reply = { changes: [{ candidateId: candidate, after: 0 }] };
    if (scenario === 'repair-repeated-plan') reply = { changes: JSON.parse(parent).selections };
    if (scenario === 'cancel') abort.abort();
    res.writeHead(200, { 'content-type': 'text/event-stream' });
    const send = (type, data) => res.write('event: ' + type + '\ndata: ' + JSON.stringify({ type, ...data }) + '\n\n');
    send('message_start', { message: { usage: { input_tokens: 5, output_tokens: 0 } } });
    send('content_block_start', { index: 0, content_block: { type: 'text', text: JSON.stringify(reply) } });
    send('content_block_stop', { index: 0 });
    send('message_delta', { delta: { stop_reason: scenario.endsWith('output-limit') ? 'max_tokens' : 'end_turn' },
      usage: { output_tokens: scenario.endsWith('output-limit') ? 8192 : 5 } });
    send('message_stop', {}); res.end();
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  try {
    const pending = proposeGeneralPatch(load, data, { id: randomUUID(), directory: '/owned-general-private',
      model: 'owned-local', baseURL: 'http://127.0.0.1:' + server.address().port, apiKey: 'owned-test-value',
      maxReplans: scenario === 'wrong-type' ? 0 : 1, signal: abort.signal,
      validate: async changes => {
        validations++;
        if (scenario === 'io-failure') throw Error('APPFORGE_PATCH_INPUT_CHANGED');
        assert.deepEqual(changes, good.changes);
        return { bound: true };
      } });
    if (['valid', 'correct-once', 'repair-valid', 'repair-correct-once'].includes(scenario)) {
      const result = await pending;
      assert.deepEqual(result.patch, { bound: true });
      assert.equal(result.replansUsed, ['valid', 'repair-valid'].includes(scenario) ? 0 : 1);
    } else await assert.rejects(pending, scenario === 'cancel' ? { name: 'AbortError' }
      : new RegExp(scenario === 'io-failure' ? 'APPFORGE_PATCH_INPUT_CHANGED'
          : scenario.endsWith('output-limit') ? 'APPFORGE_MODEL_OUTPUT_LIMIT'
          : ['unsupported', 'repair-unsupported'].includes(scenario) ? 'APPFORGE_MODEL_PLAN_UNSUPPORTED' : 'APPFORGE_MODEL_PLAN_INVALID'));
    assert.equal(requests, ['correct-once', 'exhausted', 'repair-correct-once', 'repair-repeated-plan'].includes(scenario) ? 2 : 1);
    assert.equal(validations, ['valid', 'correct-once', 'io-failure', 'repair-valid', 'repair-correct-once'].includes(scenario) ? 1 : 0);
    results.push({ scenario, requests, validations });
  } finally {
    server.closeAllConnections(); await new Promise(resolve => server.close(resolve));
  }
}
Module._load = original;
console.log(JSON.stringify({ status: 'PASS', sdk: 'locked managed Harness', results }));
