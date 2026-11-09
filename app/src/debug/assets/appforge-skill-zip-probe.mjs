import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const [name, sha, mode] = process.argv.slice(1);
if (!/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(name) || name.length > 64
    || !/^[a-f0-9]{64}$/.test(sha) || !['enabled', 'disabled'].includes(mode))
  throw Error('APPFORGE_SKILL_ZIP_ARGUMENTS');
const home = '/root/.dsh';
const modules = '/usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai';
const load = module => import(pathToFileURL(join(modules, module, 'lib/index.js')));
const { Context } = await load('cordis');
const { SkillRegistry } = await load('dsh-skill');
const filesystem = await load('dsh-skill-filesystem');
const ctx = new Context();
try {
  await ctx.plugin(SkillRegistry);
  await ctx.plugin(filesystem, { dshHome: home, agentsHome: '/root/.agents', watch: false });
  const result = await ctx.skills.get(name, { signal: AbortSignal.timeout(5000) });
  const dir = join(home, 'skills', name);
  if (mode === 'disabled') {
    if (result?.resourceBase?.path === dir) {
      const active = await readFile(join(dir, '.appforge-archive-sha256'), 'utf8').catch(error => {
        if (error.code === 'ENOENT') return '';
        throw error;
      });
      if (active === sha) throw Error('APPFORGE_SKILL_ZIP_STILL_VISIBLE');
    }
    console.log('APPFORGE_SKILL_ZIP_ABSENT');
  } else {
    if (result?.provider !== 'filesystem' || result.source !== 'user-dsh'
        || result.resourceBase?.path !== dir || typeof result.content !== 'string'
        || (await readFile(join(dir, '.appforge-archive-sha256'), 'utf8')) !== sha)
      throw Error('APPFORGE_SKILL_ZIP_MISMATCH');
    console.log('APPFORGE_SKILL_ZIP_LOADED');
  }
} finally {
  await ctx.fiber.dispose();
}
