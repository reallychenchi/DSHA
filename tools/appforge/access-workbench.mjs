import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { constants } from 'node:fs';
import { lstat, open, realpath } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { promisify } from 'node:util';

const exec = promisify(execFile);
const MAX_APK_BYTES = 64 * 1024 * 1024;
const SHELL = 'bash';
const INSPECT = 'appforge_inspect_apk';
const output = {
  schema: { type: 'object' },
  render: (_args, result) => [{ type: 'text', text: JSON.stringify(result) }],
};

/** The owner and the dispatcher are separate handles. Only the native owner may receive owner. */
export async function createAccessWorkbench({ Context, ToolRuntime }, workspace) {
  const root = await realpath(workspace);
  const identity = await lstat(root);
  if (!identity.isDirectory()) throw new Error('APPFORGE_WORKSPACE_INVALID');
  const context = new Context();
  context.provide('systemPrompt', { tools() {}, context() {}, getContextOrder() { return 10; } });
  const runtime = new ToolRuntime(context, { mode: 'native' });

  async function verifyWorkspace() {
    const current = await lstat(root);
    if (!current.isDirectory() || current.dev !== identity.dev || current.ino !== identity.ino) {
      throw new Error('APPFORGE_WORKSPACE_CHANGED');
    }
  }

  let grant;
  let closed = false;
  let calls = 0;
  const stopInspect = runtime.register({
    name: INSPECT,
    description: 'Inspect the SHA-256 and size of an APK staged in this task workspace.',
    parameters: { file: { type: 'string' } },
    output,
    async execute({ file }) {
      if (typeof file !== 'string' || file !== basename(file) || !/^[a-zA-Z0-9._-]+\.apk$/.test(file)) {
        throw new Error('APPFORGE_APK_PATH_REJECTED');
      }
      await verifyWorkspace();
      const apk = await open(join(root, file), constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
      try {
        await verifyWorkspace();
        const before = await apk.stat({ bigint: true });
        if (!before.isFile() || before.size < 4n || before.size > BigInt(MAX_APK_BYTES)) {
          throw new Error('APPFORGE_APK_SIZE_OR_TYPE');
        }
        const magic = Buffer.alloc(4);
        const header = await apk.read(magic, 0, magic.length, 0);
        if (header.bytesRead !== 4 || magic.readUInt32LE() !== 0x04034b50) {
          throw new Error('APPFORGE_APK_HEADER_REJECTED');
        }
        const digest = createHash('sha256');
        let size = 0;
        for await (const chunk of apk.createReadStream({ start: 0, end: Number(before.size) - 1, autoClose: false })) {
          digest.update(chunk);
          size += chunk.length;
        }
        const after = await apk.stat({ bigint: true });
        if (size !== Number(before.size) || after.size !== before.size
            || after.mtimeNs !== before.mtimeNs || after.ctimeNs !== before.ctimeNs) {
          throw new Error('APPFORGE_APK_CHANGED');
        }
        return { file, size, sha256: digest.digest('hex') };
      } finally {
        await apk.close();
      }
    },
  });

  function revoke() {
    const old = grant;
    grant = undefined;
    if (old) {
      old.abort.abort();
      old.unregister();
    }
  }

  return Object.freeze({
    dispatch(name, args, signal) {
      if (closed) throw new Error('APPFORGE_WORKBENCH_CLOSED');
      return runtime.execute({ name, arguments: args, callId: `appforge-${++calls}`, signal });
    },
    owner: Object.freeze({
      enableFullAccess() {
        if (closed) throw new Error('APPFORGE_WORKBENCH_CLOSED');
        if (grant) return;
        const current = { abort: new AbortController() };
        current.unregister = runtime.register({
          name: SHELL,
          description: 'Run a shell command with the current app user privileges.',
          parameters: { command: { type: 'string' } },
          output,
          async execute({ command }, { signal }) {
            await verifyWorkspace();
            if (grant !== current) throw new Error('APPFORGE_FULL_ACCESS_REVOKED');
            const { stdout, stderr } = await exec('/bin/sh', ['-c', command], {
              cwd: root,
              env: { HOME: root, PATH: '/usr/bin:/bin', LANG: 'C' },
              timeout: 5_000,
              maxBuffer: 64 * 1024,
              signal: AbortSignal.any([signal, current.abort.signal]),
            });
            return { stdout, stderr };
          },
        });
        grant = current;
      },
      revokeFullAccess: revoke,
      async close() {
        if (closed) return;
        closed = true;
        revoke();
        stopInspect();
        await context.fiber.dispose();
      },
      mode: () => grant ? 'full' : 'restricted',
    }),
  });
}
