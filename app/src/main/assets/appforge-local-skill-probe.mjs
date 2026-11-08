import { pathToFileURL } from 'node:url';
import { join } from 'node:path';

const modules = process.env.APPFORGE_DSH_MODULES
  ?? '/usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai';
const dshHome = process.env.APPFORGE_DSH_HOME ?? '/root/.dsh';
const name = 'appforge-s0-local-check';
const marker = 'APPFORGE_S0_SKILL_BODY_20261108';
const load = module => import(pathToFileURL(join(modules, module, 'lib/index.js')));
const { Context } = await load('cordis');
const { SkillRegistry } = await load('dsh-skill');
const filesystem = await load('dsh-skill-filesystem');
const toolSkill = await load('dsh-tool-skill');
const ctx = new Context();
try {
  await ctx.plugin(SkillRegistry);
  await ctx.plugin(filesystem, { dshHome, agentsHome: join(dshHome, '.appforge-probe-agents'), watch: false });
  let skillTool;
  toolSkill.apply({
    skills: ctx.skills,
    tools: { register(tool) { skillTool = tool; } },
    on() {},
  });
  const result = await skillTool.execute({ name }, { signal: AbortSignal.timeout(5_000) });
  if (result.provider !== 'filesystem' || !result.content.includes(marker)) {
    throw new Error('APPFORGE_SKILL_BODY_MISMATCH');
  }
  console.log('APPFORGE_LOCAL_SKILL_LOADED');
} finally {
  await ctx.fiber.dispose();
}
