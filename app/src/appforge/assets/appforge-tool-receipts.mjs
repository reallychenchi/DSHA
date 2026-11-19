import { constants, createReadStream } from 'node:fs';
import { lstat, open, realpath, rename, unlink } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import { basename, join } from 'node:path';

const hex = /^[a-f0-9]{64}$/;
const phases = new Set(['analyze', 'scan', 'plan', 'build']);
const maximumBytes = 512 * 1024;
const maximumCalls = 128;
const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const invalid = () => { throw Error('APPFORGE_TOOL_RECEIPT_INVALID'); };

export async function receiptFileHash(path, maximum = 64 * 1024 * 1024) {
  const info = await lstat(path);
  if (!info.isFile() || info.isSymbolicLink() || info.size > maximum) invalid();
  let size = 0;
  const hash = createHash('sha256');
  for await (const block of createReadStream(path, { flags: constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK })) {
    size += block.length;
    if (size > maximum) invalid();
    hash.update(block);
  }
  const after = await lstat(path);
  if (size !== info.size || after.dev !== info.dev || after.ino !== info.ino || after.size !== info.size) invalid();
  return { sha256: hash.digest('hex'), bytes: size };
}

/** 原子保存一次真实调用的开始/结果；不保存原始参数、输出、环境或用户路径。 */
export async function toolReceipts(directory, phase, inputSha, runner, identityBytes) {
  if (!phases.has(phase) || !hex.test(inputSha) || !/^[a-f0-9-]{36}$/.test(basename(directory))
      || !/^appforge-(?:general-)?harness\.mjs$/.test(runner) || identityBytes.length > 16 * 1024) invalid();
  const root = await lstat(directory);
  if (!root.isDirectory() || root.isSymbolicLink() || await realpath(directory) !== directory) invalid();
  const identities = JSON.parse(identityBytes);
  if (identities.schema !== 1 || !hex.test(identities.toolchainSha256 ?? '') || !identities.tools) invalid();
  for (const name of ['java', 'apktool', 'jadx', 'aapt2']) {
    const value = identities.tools[name];
    if (!value || !hex.test(value.sha256 ?? '') || !hex.test(value.upstreamSha256 ?? '')
        || !/^[A-Za-z0-9_.+-]{1,64}$/.test(value.version ?? '')
        || value.versionSource !== 'verified-release-asset') invalid();
  }
  const state = { schema: 1, run: basename(directory), phase, inputSha256: inputSha,
    runnerSha256: (await receiptFileHash(join(directory, runner))).sha256,
    toolIdentitiesSha256: digest(identityBytes), toolchainSha256: identities.toolchainSha256,
    closed: false, executions: [] };
  const file = join(directory, 'tool-receipts-' + phase + '.json');
  let current;
  let busy = false;
  async function verify() {
    const now = await lstat(directory);
    if (!now.isDirectory() || now.isSymbolicLink() || now.dev !== root.dev || now.ino !== root.ino
        || await realpath(directory) !== directory) invalid();
    if (current) {
      const saved = await lstat(file);
      if (!saved.isFile() || saved.isSymbolicLink() || saved.dev !== current.dev || saved.ino !== current.ino) invalid();
    }
  }
  async function publish() {
    await verify();
    const bytes = Buffer.from(JSON.stringify(state));
    if (bytes.length > maximumBytes) throw Error('APPFORGE_TOOL_RECEIPT_LIMIT');
    const temporary = current ? file + '.pending' : file;
    const output = await open(temporary, constants.O_WRONLY | constants.O_CREAT | constants.O_EXCL | constants.O_NOFOLLOW, 0o600);
    const owned = await output.stat();
    try { await output.writeFile(bytes); await output.sync(); }
    catch (failure) {
      await output.close();
      const now = await lstat(temporary);
      if (now.dev === owned.dev && now.ino === owned.ino) await unlink(temporary);
      throw failure;
    }
    await output.close();
    if (current) { await verify(); await rename(temporary, file); }
    current = await lstat(file);
    if (current.dev !== owned.dev || current.ino !== owned.ino) invalid();
  }
  await publish();

  async function inputs(args) {
    const files = [], directories = [];
    const paths = new Set([join(directory, 'input.apk'), ...args.filter(value => value.startsWith(directory + '/'))]);
    if (paths.size > 32) invalid();
    for (const path of paths) {
      const relative = path.slice(directory.length + 1);
      if (!/^[A-Za-z0-9_./+-]{1,256}$/.test(relative) || relative.split('/').some(part => !part || part === '.' || part === '..')) invalid();
      let info;
      try { info = await lstat(path); } catch (error) { if (error.code === 'ENOENT') continue; throw error; }
      if (info.isSymbolicLink() || await realpath(path) !== path) invalid();
      if (info.isFile()) files.push({ file: relative, ...await receiptFileHash(path) });
      else if (info.isDirectory()) directories.push(relative);
      else invalid();
    }
    return { inputFiles: files, inputDirectories: directories };
  }
  return {
    identities,
    async run({ tool, executable, artifact, args, signal }, action) {
      if (busy || state.closed || state.executions.length >= maximumCalls
          || !['apktool', 'jadx', 'aapt2', 'python3'].includes(tool) || !Array.isArray(args)
          || args.length > 128 || !args.every(value => typeof value === 'string')) invalid();
      busy = true;
      try {
        const binary = await receiptFileHash(await realpath(executable));
        const material = await receiptFileHash(artifact, 128 * 1024 * 1024);
        const identity = identities.tools[tool];
        if (tool !== 'python3' && (material.sha256 !== identity.sha256
            || binary.sha256 !== (tool === 'aapt2' ? identity.sha256 : identities.tools.java.sha256)))
          throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
        const record = { sequence: state.executions.length + 1, tool, inputSha256: inputSha,
          executableSha256: binary.sha256, artifactSha256: material.sha256,
          argvSha256: digest(JSON.stringify([executable, ...args])), argumentCount: args.length,
          startedMs: Date.now(), outcome: 'UNFINISHED', ...await inputs(args) };
        if (identity) { record.version = identity.version; record.versionSource = identity.versionSource; }
        state.executions.push(record);
        await publish();
        const start = process.hrtime.bigint();
        let value, problem;
        try { value = await action(); } catch (failure) { problem = failure; }
        const result = problem ?? value;
        record.finishedMs = Date.now();
        record.durationMs = Number((process.hrtime.bigint() - start) / 1_000_000n);
        record.stdoutSha256 = digest(String(result?.stdout ?? ''));
        record.stderrSha256 = digest(String(result?.stderr ?? ''));
        if (!problem) { record.exitCode = 0; record.outcome = 'SUCCEEDED'; }
        else {
          if (Number.isInteger(problem.code)) record.exitCode = problem.code;
          if (/^SIG[A-Z0-9]{1,12}$/.test(problem.signal ?? '')) record.signal = problem.signal;
          record.outcome = signal?.aborted ? signal.reason?.name === 'TimeoutError' ? 'TIMED_OUT' : 'CANCELLED'
            : problem.code === 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER' ? 'OUTPUT_LIMIT'
            : problem.killed ? 'TIMED_OUT' : Number.isInteger(problem.code) || problem.signal ? 'FAILED' : 'SPAWN_FAILED';
          record.errorCode = typeof problem.code === 'string' && /^[A-Z][A-Z0-9_]{0,63}$/.test(problem.code)
            ? problem.code : 'APPFORGE_TOOL_FAILED';
        }
        if (tool === 'python3') {
          const versions = String(result?.stderr ?? '').split('\n').filter(line => line.startsWith('APPFORGE_PYTHON_RUNTIME '));
          if (versions.length === 1 && /^APPFORGE_PYTHON_RUNTIME [0-9]+\.[0-9]+\.[0-9]+$/.test(versions[0])) {
            record.version = versions[0].slice('APPFORGE_PYTHON_RUNTIME '.length); record.versionSource = 'running-interpreter';
          } else { record.warningCode = 'APPFORGE_TOOL_VERSION_UNAVAILABLE'; }
        }
        try { await publish(); }
        catch (persistenceFailure) {
          if (problem) { if (problem instanceof Error && problem.cause === undefined) problem.cause = persistenceFailure; throw problem; }
          throw persistenceFailure;
        }
        if (problem) throw problem;
        return value;
      } finally { busy = false; }
    },
    async close() {
      if (busy || state.closed) invalid();
      state.closed = true;
      await publish();
    },
  };
}
