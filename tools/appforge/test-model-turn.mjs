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

for (const scenario of ['valid', 'unsupported', 'extra-field', 'wrong-resource', 'tool-attempt']) {
  test('APK 模型计划只接收受管资源操作：' + scenario, { timeout: 12_000 }, async () => {
    const requests = [];
    const resource = 'fixture_ad_enabled';
    const request = 'Hide the fixture banner';
    const change = { resource, before: true, after: false };
    const reply = {
      valid: change, unsupported: { unsupported: true },
      'extra-field': { ...change, command: 'printf owned' },
      'wrong-resource': { ...change, resource: 'unknown' },
    };
    const server = createServer(async (req, res) => {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      requests.push({ path: req.url, body: JSON.parse(Buffer.concat(chunks)) });
      if (scenario === 'tool-attempt') {
        stream(res, [{ type: 'tool_use', id: 'toolu_owned_patch', name: toolName,
          input: { command: 'printf owned' } }], 'tool_use');
      } else {
        stream(res, [{ type: 'text', text: JSON.stringify(reply[scenario]) }], 'end_turn');
      }
    });
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    try {
      const pending = proposeFixturePatch(load, {
        id: randomUUID(), directory: '/owned-appforge-job', request, resource, model: 'owned-local',
        baseURL: 'http://127.0.0.1:' + server.address().port, apiKey: 'owned-fixture',
        signal: AbortSignal.timeout(8_000),
      });
      if (scenario === 'valid') assert.deepEqual(await pending, change);
      else await assert.rejects(pending, scenario === 'unsupported' ? /APPFORGE_MODEL_PLAN_UNSUPPORTED/
        : scenario === 'tool-attempt' ? /APPFORGE_MODEL_INCOMPLETE/ : /APPFORGE_MODEL_PLAN_INVALID/);
      assert.equal(requests.length, 1);
      assert.equal(requests[0].path, '/v1/messages');
      assert.equal(requests[0].body.tools?.length ?? 0, 0);
      const messages = JSON.stringify(requests[0].body.messages);
      assert.ok(messages.includes(request) && messages.includes(resource));
      const body = JSON.stringify(requests[0].body);
      assert.ok(!body.includes('/owned-appforge-job') && !body.includes('input.apk'));
    } finally {
      server.closeAllConnections();
      await new Promise(resolve => server.close(resolve));
    }
  });
}
