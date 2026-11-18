import { lstat, realpath } from 'node:fs/promises';
import { dirname } from 'node:path';

/** 这是受管入口的目录/工具护栏，不把同 UID 的 Node 进程描述为内核沙箱。 */
export async function managedTools(ctx, ToolRuntime, directory, phase, skillName) {
  const names = new Set(['skill', phase === 'analyze' ? 'appforge_analyze_apk' : 'appforge_build_apk']);
  if (!['analyze', 'build'].includes(phase)) throw Error('APPFORGE_HARNESS_ARGUMENTS');
  const identity = await lstat(directory);
  async function verify() {
    // 规范路径必须在检查前后保持同一实体；祖先链接也会导致 realpath 不一致。
    const current = await lstat(directory);
    if (!identity.isDirectory() || identity.isSymbolicLink() || !current.isDirectory()
        || current.isSymbolicLink() || current.dev !== identity.dev || current.ino !== identity.ino
        || await realpath(directory) !== directory || await realpath(dirname(directory)) !== dirname(directory))
      throw Error('APPFORGE_HARNESS_WORKSPACE_CHANGED');
  }
  await verify();
  const runtime = new ToolRuntime(ctx, { mode: 'native' });
  return {
    runtime, verify,
    register(name, description, execute) {
      if (!names.has(name) || name === 'skill') throw Error('APPFORGE_HARNESS_TOOL_BLOCKED');
      runtime.register({ name, description, parameters: {},
        output: { schema: { type: 'object' },
          render: (_args, result) => [{ type: 'text', text: JSON.stringify(result) }] },
        execute: async (args, execution) => { await verify(); return execute(args, execution); },
      });
    },
    async invoke(name, args) {
      if (!names.has(name)) throw Error('APPFORGE_HARNESS_TOOL_BLOCKED');
      if (!args || Object.getPrototypeOf(args) !== Object.prototype
          || (name === 'skill' ? Object.keys(args).length !== 1 || args.name !== skillName
              : Object.keys(args).length !== 0)) throw Error('APPFORGE_HARNESS_ARGUMENTS');
      await verify();
      return runtime.execute({ name, arguments: args, callId: name,
        signal: AbortSignal.timeout(name === 'skill' ? 5000 : 100_000) });
    },
  };
}
