import { constants } from 'node:fs';
import { open } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import { join } from 'node:path';
import { proposeDraftNotes } from './appforge-draft-model.mjs';

const key = process.env.APPFORGE_DRAFT_MODEL_KEY;
delete process.env.APPFORGE_DRAFT_MODEL_KEY;
try {
  const [directory] = process.argv.slice(2);
  if (process.argv.length !== 3 || !/^\/root\/\.appforge-draft-jobs\/[a-f0-9-]{36}$/.test(directory)
      || !key) throw Error('APPFORGE_DRAFT_MODEL_INPUT');
  const file = await open(join(directory, 'facts.json'), constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  let facts;
  try {
    const info = await file.stat();
    if (!info.isFile() || info.size > 16384) throw Error('APPFORGE_DRAFT_MODEL_INPUT');
    facts = JSON.parse(await file.readFile('utf8'));
  } finally { await file.close(); }
  const modules = '/usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai';
  const load = name => import(pathToFileURL(join(modules, name, 'lib/index.js')));
  const { PUBLIC_BASE_URL } = await load('dsh-llm-deepseek');
  const result = await proposeDraftNotes(load, {
    facts, id: directory.split('/').pop(), directory, apiKey: key,
    model: 'deepseek-flash', baseURL: PUBLIC_BASE_URL, signal: AbortSignal.timeout(45_000),
  });
  console.log('APPFORGE_DRAFT_MODEL ' + JSON.stringify(result));
} catch (error) {
  const code = /^(?:APPFORGE_MODEL_[A-Z_]+|APPFORGE_DRAFT_MODEL_(?:INPUT|INVALID))$/.test(error?.message ?? '')
    ? error.message : 'APPFORGE_DRAFT_MODEL_FAILED';
  console.log('APPFORGE_DRAFT_MODEL_ERROR ' + code);
  process.exitCode = 1;
}
