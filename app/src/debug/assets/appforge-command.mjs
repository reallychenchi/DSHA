import { createHash } from 'node:crypto';
import { readFile, rename, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { setTimeout } from 'node:timers/promises';

const root = '/usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai';
const load = name => import(pathToFileURL(join(root, name, 'lib/index.js')));
const directory = process.argv[2];
if (!/^\/root\/\.appforge-command-jobs\/[a-f0-9-]{36}$/.test(directory))
  throw Error('APPFORGE_COMMAND_DIRECTORY');
const id = directory.split('/').pop();
const tool = 'appforge_shell';
const input = JSON.parse(await readFile(join(directory, 'input.json'), 'utf8'));
if (input.id !== id || typeof input.command !== 'string' || !input.command.trim()
    || Buffer.byteLength(input.command) > 16 * 1024)
  throw Error('APPFORGE_COMMAND_INPUT');
const sha = value => createHash('sha256').update(value).digest('hex');
const commandSha = sha(input.command);
const { Context } = await load('cordis');
const { ToolRuntime } = await load('dsh-tools');
const context = new Context();
context.provide('systemPrompt', { tools() {}, context() {}, getContextOrder() { return 10; } });
const runtime = new ToolRuntime(context, { mode: 'native' });
let decision, decisionSha;
try {
  runtime.register({
    name: tool,
    description: 'Request one Android-approved command in an isolated shell.',
    parameters: { command: { type: 'string' } },
    output: {
      schema: { type: 'object' },
      render: (_args, value) => [{ type: 'text', text: JSON.stringify(value) }],
    },
    async execute(args, { signal }) {
      if (Object.keys(args).length !== 1 || args.command !== input.command)
        throw Error('APPFORGE_COMMAND_BINDING');
      const request = { id, tool, commandSha, command: args.command };
      await writeFile(join(directory, 'request.part'), JSON.stringify(request), { flag: 'wx' });
      await rename(join(directory, 'request.part'), join(directory, 'request.json'));
      while (!signal.aborted) {
        let bytes;
        try {
          bytes = await readFile(join(directory, 'decision.json'));
        } catch (error) {
          if (error.code !== 'ENOENT') throw error;
          await setTimeout(100, undefined, { signal });
          continue;
        }
        const value = JSON.parse(bytes);
        if (value.id !== id || value.commandSha !== commandSha
            || !['completed', 'denied', 'failed'].includes(value.state))
          throw Error('APPFORGE_COMMAND_BINDING');
        decision = value;
        decisionSha = sha(bytes);
        if (value.state !== 'completed') throw Error(value.code);
        return { exit: value.exit, output: value.output };
      }
      throw Error('APPFORGE_COMMAND_EXPIRED');
    },
  });
  const result = await runtime.execute({
    name: tool, arguments: { command: input.command }, callId: id,
    signal: AbortSignal.timeout(65_000),
  });
  if (!decision) {
    const code = result.error?.info?.code;
    throw Error(/^DSHA_NATIVE_CONSENT_[A-Z_]+$/.test(code ?? '') ? code : 'APPFORGE_COMMAND_NOT_DISPATCHED');
  }
  if (result.isError !== (decision.state !== 'completed'))
    throw Error('APPFORGE_COMMAND_RESULT_MISMATCH');
  if (!result.isError) {
    const returned = JSON.parse(result.content[0].text);
    if (returned.exit !== decision.exit || returned.output !== decision.output)
      throw Error('APPFORGE_COMMAND_RESULT_MISMATCH');
  }
  console.log('APPFORGE_COMMAND ' + JSON.stringify({
    id, tool, commandSha, decisionSha, state: decision.state, toolError: result.isError,
  }));
} finally {
  await context.fiber.dispose();
}
