// 只保留 SDK 的稳定分类；服务端 message/cause 可能包含凭据，不写入任务或日志。
const providerFailures = new Set(['AUTH', 'QUOTA', 'RATE_LIMIT', 'SERVER', 'INVALID_REQUEST',
  'CONTEXT_WINDOW_EXCEEDED', 'TIMEOUT', 'NETWORK']);

// 独立的 Harness 模型会话，只挂载调用者提供的一个受管工具。
export async function runModelTurn(load, { id, directory, prompt, model, baseURL, apiKey, tool, signal, maxTokens = 1024 }) {
  const { Context } = await load('cordis');
  const { createUserMessage } = await load('dsh-llm');
  const { DeepSeekAdapter, resolveAdapterOptions } = await load('dsh-llm-deepseek');
  const context = new Context();
  try {
    for (const name of ['dsh-session', 'dsh-agent', 'dsh-session-projection', 'dsh-llm',
      'dsh-system-prompt', 'dsh-tools', 'dsh-agent-loop']) {
      const { default: plugin } = await load(name);
      await context.plugin(plugin, name === 'dsh-tools' ? { mode: 'native' }
        : name === 'dsh-agent-loop' ? { agents: [], maxParallelToolCalls: 1 } : {});
    }
    const options = resolveAdapterOptions({
      baseURL, models: [{ id: model, inputModalities: ['text'] }], streamIdleTimeoutMs: 15_000,
      // 规划的次数由原生确认值约束，传输层不再额外重发。
      ...(tool ? {} : { retryPolicy: { mode: 'normal', maxRetries: 0 } }),
    });
    let modelRequests = 0;
    class AppForgeAdapter extends DeepSeekAdapter {
      generate(request, connection) {
        // 一个模型回合最多发送原请求和携带工具结果的后续请求。
        if (++modelRequests > (tool ? 2 : 1)) throw Error('APPFORGE_MODEL_REQUEST_LIMIT');
        return super.generate(request, connection);
      }
    }
    context.llm.registerAdapter(['deepseek'], new AppForgeAdapter({
      options: () => options,
      resolveAuth: async () => ({ headers: { 'x-api-key': apiKey } }),
      resolveUserId: () => id,
      prepareExtensions: async () => ({ fields: {}, accept: async () => {} }),
    }));
    // 签名版 ToolRuntime 核验 Agent 的固定工作目录身份。工具本身不接收文件路径。
    context.provide('workingDirectory', { get: () => directory, ensure: async () => directory });
    let dispatched = false;
    if (tool) context.tools.register({
      ...tool,
      async execute(args, execution) {
        if (dispatched || modelRequests !== 1) throw Error('APPFORGE_MODEL_TOOL_LIMIT');
        dispatched = true;
        return tool.execute(args, execution);
      },
    });
    const handle = await context.agents.create({
      sessionId: id, meta: { cwd: directory }, agentOptions: { provider: 'deepseek', model, maxTokens }, signal,
    });
    const { agent } = handle;
    const cancel = () => agent.cancel({ kind: 'user' });
    signal.addEventListener('abort', cancel, { once: true });
    try {
      signal.throwIfAborted();
      agent.followup(createUserMessage({ source: { kind: 'user' }, content: [{ type: 'text', text: prompt }] }));
      await agent.whenIdle();
      signal.throwIfAborted();
      const events = agent.session.snapshotEvents();
      const lastTurn = events.findLast(event => event.type === 'turn/end');
      if (lastTurn?.data.reason.kind !== 'completed') {
        const reason = lastTurn?.data.reason;
        if (reason?.kind === 'max-tokens') throw Error('APPFORGE_MODEL_OUTPUT_LIMIT');
        const code = reason?.kind === 'error' ? reason.error?.code : undefined;
        throw Error(providerFailures.has(code) ? 'APPFORGE_MODEL_' + code : 'APPFORGE_MODEL_INCOMPLETE');
      }
      const messages = events.filter(event => event.type === 'assistant/message');
      const answer = messages.at(-1)?.data.message.content
        .filter(block => block.type === 'text').map(block => block.text).join('') ?? '';
      return { answer, toolResults: events.filter(event => event.type === 'tool/result').map(event => event.data.message) };
    } finally {
      signal.removeEventListener('abort', cancel);
      await handle.dispose();
    }
  } finally {
    await context.fiber.dispose();
  }
}
