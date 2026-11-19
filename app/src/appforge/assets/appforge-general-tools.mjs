import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { constants, createReadStream } from 'node:fs';
import { lstat, readFile } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { promisify } from 'node:util';
import { taskToolProfile } from './appforge-tool-profile.mjs';
import { toolReceipts } from './appforge-tool-receipts.mjs';
import { generalRebuildFailureCode } from './appforge-build-error.mjs';

const exec = promisify(execFile);
const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const required = ['jre/bin/java', 'bin/aapt2', 'lib/apktool.jar', 'lib/jadx.jar'];
const scripts = new Set(['appforge_apk_analysis.py', 'appforge_apk_patch.py']);

/** 从 APK 的精确索引验证工具，不使用用户 HOME 中的工具或插件。 */
export async function generalTools(directory, toolchain, phase, verify, binding) {
  if (!/^\/opt\/appforge-toolchains\/[a-f0-9]{64}$/.test(toolchain ?? '') || !['scan', 'plan', 'build'].includes(phase))
    throw Error('APPFORGE_HARNESS_TOOLCHAIN_PATH');
  const index = await readFile(join(directory, 'toolchain.index'));
  if (index.length > 64 * 1024 || digest(index) !== basename(toolchain)) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
  const rows = new Map();
  for (const line of index.toString().trimEnd().split('\n')) {
    const row = /^(\d{1,9}) ([a-f0-9]{64}) ([01]) ([A-Za-z0-9_./+-]+)$/.exec(line);
    if (!row || rows.has(row[4]) || row[4].split('/').some(part => !part || part === '.' || part === '..'))
      throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
    rows.set(row[4], { bytes: Number(row[1]), sha256: row[2], executable: row[3] === '1' });
  }
  for (const name of required) {
    const row = rows.get(name), path = join(toolchain, name);
    const info = await lstat(path);
    if (!row || !info.isFile() || info.isSymbolicLink() || info.size !== row.bytes
        || Boolean(info.mode & 0o100) !== row.executable) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
    const hash = createHash('sha256');
    for await (const block of createReadStream(path, { flags: constants.O_RDONLY | constants.O_NOFOLLOW })) hash.update(block);
    if (hash.digest('hex') !== row.sha256) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
  }
  const javaHome = join(toolchain, 'jre');
  const profile = await taskToolProfile(directory, phase === 'scan' ? 'analyze' : phase, javaHome);
  const identityBytes = await readFile(join(directory, 'appforge-tool-identities.json'));
  if (digest(identityBytes) !== binding.identitiesSha) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
  const receipts = await toolReceipts(directory, phase, binding.inputSha, 'appforge-general-harness.mjs', identityBytes);
  if (receipts.identities.toolchainSha256 !== basename(toolchain)) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
  async function run(tool, file, args, artifact, signal, rebuilding = false) {
    await verify();
    await profile.verify();
    try {
      return (await receipts.run({ tool, executable: file, artifact, args, signal },
        () => exec(file, args, { cwd: directory, env: { ...profile.env, APPFORGE_TOOL_RECEIPTS: '1' }, signal,
          timeout: 90_000, maxBuffer: 17 * 1024 * 1024 }))).stdout;
    } catch (error) {
      signal.throwIfAborted();
      if (/^APPFORGE_(?:TOOL_RECEIPT_[A-Z_]+|HARNESS_TOOLCHAIN_MISMATCH)$/.test(error.message ?? '')) throw error;
      if (rebuilding) {
        const code = generalRebuildFailureCode(error, args.at(-1));
        if (code) throw Error(code);
      }
      const code = error.stderr?.split('\n').filter(line => !/^APPFORGE_PYTHON_RUNTIME [0-9]+\.[0-9]+\.[0-9]+$/.test(line)).join('\n').trim();
      throw Error(/^APPFORGE_[A-Z0-9_]+$/.test(code ?? '') ? code : 'APPFORGE_HARNESS_TOOL_FAILED');
    }
  }
  const javaArgs = ['-Xmx384m', ...profile.javaArgs];
  return {
    apktool: (args, signal) => run('apktool', join(javaHome, 'bin/java'), [...javaArgs, '-jar', join(toolchain, 'lib/apktool.jar'), ...args], join(toolchain, 'lib/apktool.jar'), signal),
    rebuild: (args, signal) => run('apktool', join(javaHome, 'bin/java'), [...javaArgs, '-jar', join(toolchain, 'lib/apktool.jar'), ...args], join(toolchain, 'lib/apktool.jar'), signal, true),
    jadx: (args, signal) => run('jadx', join(javaHome, 'bin/java'), [...javaArgs, '-cp', join(toolchain, 'lib/jadx.jar'), 'jadx.cli.JadxCLI', ...args], join(toolchain, 'lib/jadx.jar'), signal),
    aapt: (args, signal) => run('aapt2', join(toolchain, 'bin/aapt2'), args, join(toolchain, 'bin/aapt2'), signal),
    python: (script, args, signal) => {
      if (!scripts.has(script)) throw Error('APPFORGE_HARNESS_TOOL_BLOCKED');
      return run('python3', '/usr/bin/python3', ['-B', join(directory, script), ...args], join(directory, script), signal);
    },
    aaptPath: join(toolchain, 'bin/aapt2'),
    close: () => receipts.close(),
  };
}
