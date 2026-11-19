import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { createServer } from 'node:http';
import { join } from 'node:path';
import Module, { createRequire } from 'node:module';
import { pathToFileURL } from 'node:url';
import test, { after } from 'node:test';
import { testRuntime } from '../test-runtime-fixture.mjs';
import { runModelTurn } from '../../app/src/appforge/assets/appforge-model-turn.mjs';
import { proposeFixturePatch } from '../../app/src/appforge/assets/appforge-patch-planner.mjs';
import { proposeDraftNotes } from '../../app/src/appforge/assets/appforge-draft-model.mjs';

const require = createRequire(join(testRuntime('managed'), 'package.json'));
const load = name => import(pathToFileURL(require.resolve('@deepseek-ai/' + name)));
const toolName = 'appforge_shell';
const originalLoad = Module._load;
const installationId = randomUUID();
const bridgeRunId = randomUUID();
let consentReads = 0;
let consentAvailable = true;
Module._load = function (request, ...args) {
  if (request !== '/run/dsha-launcher/native-consent.cjs') return originalLoad.call(this, request, ...args);
  return {
    readConnection: () => ({ applicationId: 'fixture.appforge', generation: 1 }),
    async bridgeFetch(route, { expectedConnectionGeneration, signal }) {
      assert.equal(route, '/device/consent');
      assert.equal(expectedConnectionGeneration, 1);
      assert.ok(signal instanceof AbortSignal);
      consentReads++;
      return { ok: true, json: async () => ({ result: JSON.stringify({
        schema: 1, available: consentAvailable, globalAllow: false, revision: 0,
        installationId, bridgeRunId, webGeneration: 1, runtimeInstanceId: bridgeRunId + ':1',
      }) }) };
    },
  };
};

after(() => { Module._load = originalLoad; });

for (const [status, type, expected] of [
  [401, 'authentication_error', 'AUTH'], [403, 'permission_error', 'AUTH'],
  [402, 'billing_error', 'QUOTA'], [429, 'rate_limit_error', 'RATE_LIMIT'],
  [503, 'api_error', 'SERVER'], [400, 'invalid_request_error', 'INVALID_REQUEST'],
]) {
  test('模型 HTTP 失败保留稳定分类且不携带服务端原文：' + status, { timeout: 12_000 }, async () => {
    let requests = 0;
    const unsafe = 'sk-owned-provider-error-secret';
    const server = createServer(async (req, res) => {
      for await (const chunk of req) {}
      requests++;
      res.writeHead(status, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ error: { type, message: unsafe } }));
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    try {
      await assert.rejects(proposeFixturePatch(load, {
        id: randomUUID(), directory: '/owned-appforge-job', request: 'Hide the owned banner',
        resource: 'fixture_ad_enabled', maxReplans: 2, model: 'owned-local',
        baseURL: 'http://127.0.0.1:' + server.address().port, apiKey: 'owned-fixture',
        signal: AbortSignal.timeout(8_000),
      }), error => {
        assert.equal(error.message, 'APPFORGE_MODEL_' + expected);
        assert.ok(!String(error.stack).includes(unsafe));
        assert.equal(error.cause, undefined);
        return true;
      });
      assert.equal(requests, 1, 'HTTP failure must not consume a model repair retry');
    } finally {
      server.closeAllConnections();
      await new Promise(resolve => server.close(resolve));
    }
  });
}

function stream(res, blocks, stop) {
  res.writeHead(200, { 'content-type': 'text/event-stream' });
  const send = (type, fields) => res.write('event: ' + type + '\ndata: ' + JSON.stringify({ type, ...fields }) + '\n\n');
  send('message_start', { message: { usage: { input_tokens: 5, output_tokens: 0 } } });
  blocks.forEach((content_block, index) => {
    send('content_block_start', { index, content_block });
    send('content_block_stop', { index });
  });
  send('message_delta', { delta: { stop_reason: stop }, usage: { output_tokens: 5 } });
  send('message_stop', {});
  res.end();
}

for (const scenario of ['valid', 'extra-operation', 'private-path', 'credential', 'code-block', 'oversized',
  'tools', 'invalid-facts', 'unverified-claim', 'cancel', 'structured-valid', 'structured-no-effect',
  'structured-bad-operation', 'structured-private-value', 'structured-fake-observation', 'structured-invalid-version']) {
  test('Skill AI 提炼只产生受审文档候选：' + scenario, { timeout: 12_000 }, async () => {
    let facts = {
      sourcePackage: 'cn.appforge.sprint1.adfixture', versionCodes: [1],
      resource: 'fixture_ad_enabled', before: true, after: false,
      recipeToolVersions: { jadx: '1.5.6', apktool: '3.0.3', aapt2: 'ReVanced v1.1.0' },
      validation: { buildSigned: true, testedDevices: 0, adGoneVerified: false },
    };
    if (scenario === 'invalid-facts') facts.privateNotes = 'private-old-notes';
    if (scenario === 'unverified-claim') facts.validation.adGoneVerified = true;
    if (scenario.startsWith('structured-')) {
      facts = { schemaVersion: 2, sourcePackage: 'org.example.reader', versionCodes: [7],
        operations: [{ type: 'boolean-method', selector: { classDescriptor: 'Lorg/example/Reader;', method: 'showSponsoredCard()Z' },
          from: true, to: false }], recipeToolVersions: facts.recipeToolVersions,
        validation: { buildSigned: true, testedDevices: 0, effectVerified: false } };
      if (scenario === 'structured-valid') facts.validation = { buildSigned: true, testedDevices: 1, effectVerified: true, manualObservation: 'EFFECT_PASSED' };
      if (scenario === 'structured-bad-operation') facts.operations[0].selector = { file: 'smali/Reader.smali' };
      if (scenario === 'structured-private-value') facts.operations = [{ type: 'resource-string', selector: { name: 'title', qualifier: 'values' },
        from: 'sk-owned-fixture-secret-value', to: 'Reader' }];
      if (scenario === 'structured-fake-observation') facts.validation.effectVerified = true;
      if (scenario === 'structured-invalid-version') facts.versionCodes = [Number.MAX_SAFE_INTEGER + 1];
    }
    const reply = { title: '自有夹具方法', notes: '先核对身份，分析后审批，只改副本，签名后由系统安装。保留原版，效果需要另行核对。' };
    if (scenario === 'extra-operation') reply.operation = 'unapproved';
    if (scenario === 'private-path') reply.notes = 'Read /data/user/0/private-data';
    if (scenario === 'credential') reply.notes = 'Authorization: Bearer fixture-secret';
    if (scenario === 'code-block') reply.notes = '```sh\necho unapproved\n```';
    if (scenario === 'oversized') reply.notes = '字'.repeat(1100);
    let requests = 0;
    const abort = new AbortController();
    const server = createServer(async (req, res) => {
      const chunks = [];
      for await (const data of req) chunks.push(data);
      const body = JSON.parse(Buffer.concat(chunks));
      requests++;
      assert.equal(body.tools?.length ?? 0, 0);
      assert.equal(body.max_tokens, 4096);
      const sent = JSON.stringify(body);
      assert.ok(sent.includes('recipeToolVersions'));
      assert.ok(!sent.includes('private-old-notes'));
      assert.ok(!sent.includes('originalSignerSha256'));
      assert.ok(!sent.includes('/owned-appforge-draft'));
      if (scenario === 'cancel') abort.abort();
      stream(res, scenario === 'tools' ? [{ type: 'tool_use', id: 'forbidden', name: toolName, input: {} }]
        : [{ type: 'text', text: JSON.stringify(reply) }], scenario === 'tools' ? 'tool_use' : 'end_turn');
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    try {
      const pending = proposeDraftNotes(load, {
        facts, id: randomUUID(), directory: '/owned-appforge-draft', model: 'owned-local',
        baseURL: 'http://127.0.0.1:' + server.address().port, apiKey: 'owned-fixture', signal: abort.signal,
      });
      const invalidFacts = ['invalid-facts', 'unverified-claim', 'structured-bad-operation', 'structured-private-value',
        'structured-fake-observation', 'structured-invalid-version'].includes(scenario);
      if (['valid', 'structured-valid', 'structured-no-effect'].includes(scenario)) assert.deepEqual(await pending, reply);
      else if (invalidFacts)
        await assert.rejects(pending, /APPFORGE_DRAFT_MODEL_INPUT/);
      else if (scenario === 'cancel') await assert.rejects(pending, { name: 'AbortError' });
      else await assert.rejects(pending, scenario === 'tools' ? /APPFORGE_MODEL_INCOMPLETE/ : /APPFORGE_DRAFT_MODEL_INVALID/);
      assert.equal(requests, invalidFacts ? 0 : 1);
    } finally {
      server.closeAllConnections();
      await new Promise(resolve => server.close(resolve));
    }
  });
}

for (const scenario of ['approve', 'deny', 'repeat', 'text', 'no-consent', 'cancel']) {
  test('锁定 Harness 接收模型工具调用并返回原会话：' + scenario, { timeout: 12_000 }, async () => {
    const requests = [];
    let dispatched = 0;
    const abort = new AbortController();
    const startReads = consentReads;
    consentAvailable = scenario !== 'no-consent';
    const server = createServer(async (req, res) => {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      const body = JSON.parse(Buffer.concat(chunks));
      requests.push({ body, path: req.url, key: req.headers['x-api-key'] });
      if (scenario !== 'text' && (requests.length === 1 || scenario === 'repeat')) {
        stream(res, [{ type: 'tool_use', id: 'toolu_owned_' + requests.length,
          name: toolName, input: { command: 'printf owned' } }], 'tool_use');
      } else {
        stream(res, [{ type: 'text', text: 'owned follow-up' }], 'end_turn');
      }
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    try {
      const run = runModelTurn(load, {
        id: randomUUID(), directory: '/owned-appforge-job', prompt: 'owned prompt', model: 'owned-local',
        baseURL: 'http://127.0.0.1:' + server.address().port, apiKey: 'owned-fixture',
        signal: AbortSignal.any([abort.signal, AbortSignal.timeout(8_000)]),
        tool: {
          name: toolName,
          description: 'Request one approved isolated command.',
          parameters: { type: 'object', properties: { command: { type: 'string' } }, required: ['command'] },
          output: { schema: { type: 'object' },
            render: (_args, value) => [{ type: 'text', text: JSON.stringify(value) }] },
          async execute(args, { signal }) {
            dispatched++;
            assert.deepEqual({ ...args }, { command: 'printf owned' });
            if (scenario === 'cancel') {
              abort.abort();
              assert.ok(signal.aborted);
              signal.throwIfAborted();
            }
            if (scenario === 'deny') throw Error('APPFORGE_COMMAND_DENIED');
            return { exit: 0, output: 'owned tool result' };
          },
        },
      });
      if (scenario === 'repeat') await assert.rejects(run, /APPFORGE_MODEL_INCOMPLETE/);
      else if (scenario === 'cancel') await assert.rejects(run, { name: 'AbortError' });
      else {
        const result = await run;
        assert.equal(result.answer, 'owned follow-up');
        assert.equal(result.toolResults.length, scenario === 'text' ? 0 : 1);
        if (scenario === 'approve') {
          assert.equal(result.toolResults[0].isError, false);
          assert.deepEqual(JSON.parse(result.toolResults[0].content[0].text), {
            exit: 0, output: 'owned tool result',
          });
        }
      }
      assert.equal(dispatched, ['text', 'no-consent'].includes(scenario) ? 0 : 1);
      assert.equal(consentReads > startReads, scenario !== 'text');
      assert.equal(requests.length, ['text', 'cancel'].includes(scenario) ? 1 : 2);
      assert.deepEqual(requests[0].body.tools.map(tool => tool.name), [toolName]);
      assert.equal(requests[0].path, '/v1/messages');
      assert.equal(requests[0].key, 'owned-fixture');
      if (requests.length === 2) {
        const response = requests[1].body.messages.flatMap(message => message.content).find(block => block.type === 'tool_result');
        assert.equal(response.tool_use_id, 'toolu_owned_1');
        assert.equal(Boolean(response.is_error), ['deny', 'no-consent'].includes(scenario));
        assert.match(JSON.stringify(response.content), scenario === 'deny' ? /APPFORGE_COMMAND_DENIED/
          : scenario === 'no-consent' ? /DSHA_NATIVE_CONSENT_UNAVAILABLE/ : /owned tool result/);
      }
    } finally {
      server.closeAllConnections();
      await new Promise(resolve => server.close(resolve));
    }
  });
}

for (const scenario of ['valid', 'unsupported', 'extra-field', 'wrong-resource', 'tool-attempt', 'output-limit',
  'repair-once', 'repair-twice', 'exhausted', 'cancel', 'transport-error', 'invalid-budget',
  'build-retry', 'invalid-build-failure']) {
  test('APK 模型计划只接收受管资源操作：' + scenario, { timeout: 12_000 }, async () => {
    const requests = [];
    const resource = 'fixture_ad_enabled';
    const request = 'Hide the fixture banner';
    const change = { resource, before: true, after: false };
    const buildFailure = 'APPFORGE_HARNESS_BUILD_REBUILD_FAILED';
    const abort = new AbortController();
    const reply = {
      valid: change, 'build-retry': change, unsupported: { unsupported: true },
      'extra-field': { ...change, command: 'printf owned' },
      'wrong-resource': { ...change, resource: 'unknown' },
    };
    const server = createServer(async (req, res) => {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      requests.push({ path: req.url, body: JSON.parse(Buffer.concat(chunks)) });
      assert.equal(requests.at(-1).body.max_tokens, 1024);
      if (scenario === 'transport-error') {
        res.writeHead(503, { 'content-type': 'application/json' });
        res.end(JSON.stringify({ error: { message: 'owned transient failure' } }));
        return;
      }
      if (scenario === 'tool-attempt') {
        stream(res, [{ type: 'tool_use', id: 'toolu_owned_patch', name: toolName,
          input: { command: 'printf owned' } }], 'tool_use');
        return;
      }
      const repaired = (scenario === 'repair-once' && requests.length === 2)
        || (scenario === 'repair-twice' && requests.length === 3);
      if (scenario === 'cancel') abort.abort();
      stream(res, [{ type: 'text', text: repaired ? JSON.stringify(change)
        : JSON.stringify(reply[scenario] ?? { unexpected: 'discard-this-model-content' }) }],
      scenario === 'output-limit' ? 'max_tokens' : 'end_turn');
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    try {
      const pending = proposeFixturePatch(load, {
        id: randomUUID(), directory: '/owned-appforge-job', request, resource, model: 'owned-local',
        baseURL: 'http://127.0.0.1:' + server.address().port, apiKey: 'owned-fixture',
        maxReplans: scenario === 'invalid-budget' ? 3 : scenario === 'repair-once' ? 1
          : scenario === 'extra-field' || scenario === 'wrong-resource' ? 0 : 2,
        buildFailure: scenario === 'build-retry' ? buildFailure
          : scenario === 'invalid-build-failure' ? 'arbitrary text' : undefined,
        signal: AbortSignal.any([abort.signal, AbortSignal.timeout(8_000)]),
      });
      if (['valid', 'repair-once', 'repair-twice', 'build-retry'].includes(scenario))
        assert.deepEqual(await pending, { change, replansUsed: { 'repair-once': 1, 'repair-twice': 2 }[scenario] ?? 0 });
      else if (['invalid-budget', 'invalid-build-failure'].includes(scenario))
        await assert.rejects(pending, /APPFORGE_MODEL_PLAN_INPUT/);
      else if (scenario === 'cancel') await assert.rejects(pending, { name: 'AbortError' });
      else await assert.rejects(pending, scenario === 'unsupported' ? /APPFORGE_MODEL_PLAN_UNSUPPORTED/
        : scenario === 'output-limit' ? /APPFORGE_MODEL_OUTPUT_LIMIT/
        : scenario === 'transport-error' ? /APPFORGE_MODEL_SERVER/
          : scenario === 'tool-attempt' ? /APPFORGE_MODEL_INCOMPLETE/
          : /APPFORGE_MODEL_PLAN_INVALID/);
      const count = { 'invalid-budget': 0, 'invalid-build-failure': 0, 'repair-once': 2, 'repair-twice': 3, exhausted: 3 };
      assert.equal(requests.length, count[scenario] ?? 1);
      for (const [index, entry] of requests.entries()) {
        assert.equal(entry.path, '/v1/messages');
        assert.equal(entry.body.tools?.length ?? 0, 0);
        const messages = JSON.stringify(entry.body.messages);
        assert.ok(messages.includes(request) && messages.includes(resource));
        assert.equal(messages.includes('The previous response failed'), index > 0);
        assert.equal(messages.includes(buildFailure), scenario === 'build-retry');
        const body = JSON.stringify(entry.body);
        assert.ok(!body.includes('/owned-appforge-job') && !body.includes('input.apk')
          && !body.includes('discard-this-model-content'));
      }
    } finally {
      server.closeAllConnections();
      await new Promise(resolve => server.close(resolve));
    }
  });
}
