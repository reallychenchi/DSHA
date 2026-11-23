import { createHash } from 'node:crypto';
import { constants, createReadStream } from 'node:fs';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { managedTools } from './appforge-managed-tools.mjs';
import { generalTools } from './appforge-general-tools.mjs';
import { proposeGeneralPatch } from './appforge-general-planner.mjs';
import { recipeSelections, validateStructuredRecipe } from './appforge-general-recipe.mjs';
import { buildRepairContext, repairModelPayload } from './appforge-general-repair.mjs';
import { managedToolFailureCode } from './appforge-build-error.mjs';

const [phase, directory, expected, approval] = process.argv.slice(2);
const hex = /^[a-f0-9]{64}$/;
const sha = value => createHash('sha256').update(value).digest('hex');
const recipe = 'appforge-structured-v2', builtinSkill = 'apk-ad-removal';
if (!['scan', 'plan', 'build'].includes(phase) || !/^\/root\/\.appforge-jobs\/[a-f0-9-]{36}$/.test(directory ?? '')
    || !hex.test(expected ?? '') || (phase === 'scan' ? approval !== undefined : !hex.test(approval ?? '')))
  throw Error('APPFORGE_HARNESS_ARGUMENTS');
const modelKey = process.env.APPFORGE_PATCH_MODEL_KEY;
delete process.env.APPFORGE_PATCH_MODEL_KEY;
const metadata = JSON.parse(await readFile(join(directory, 'metadata.json'), 'utf8'));
const fromRecipe = Object.hasOwn(metadata, 'recipeSha');
const repair = buildRepairContext(metadata, fromRecipe);
// d357b480 的已保存模型任务没有 skillName；兼容范围只限原固定内置 Skill。
const skill = Object.hasOwn(metadata, 'skillName') ? metadata.skillName : builtinSkill;
if (typeof skill !== 'string' || !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(skill) || skill.length > 64
    || (fromRecipe ? !hex.test(metadata.recipeSha ?? '') || !hex.test(metadata.archiveSha ?? '')
      || !hex.test(metadata.originalSignerSha ?? '') || metadata.maxReplans !== 0 || modelKey !== undefined || metadata.buildReplanAllowed === true
      : skill !== builtinSkill || Object.hasOwn(metadata, 'archiveSha') || Object.hasOwn(metadata, 'originalSignerSha')))
  throw Error('APPFORGE_HARNESS_ARGUMENTS');
if (metadata.inputSha !== expected || !/^[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+$/.test(metadata.sourcePackage)
    || metadata.targetPackage !== metadata.sourcePackage + '.appforge'
    || metadata.targetPackage.length > 255 || !Number.isSafeInteger(metadata.versionCode) || metadata.versionCode < 0
    || !hex.test(metadata.skillSha) || !Number.isInteger(metadata.maxReplans) || metadata.maxReplans < 0 || metadata.maxReplans > 2)
  throw Error('APPFORGE_HARNESS_ARGUMENTS');
const home = join(directory, 'skill-home');
if (sha(await readFile(join(home, 'skills', skill, 'SKILL.md'))) !== metadata.skillSha)
  throw Error('APPFORGE_HARNESS_SKILL_MISMATCH');
const modules = '/usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai';
const load = name => import(pathToFileURL(join(modules, name, 'lib/index.js')));
const { Context } = await load('cordis');
const { ToolRuntime } = await load('dsh-tools');
const { SkillRegistry } = await load('dsh-skill');
const filesystem = await load('dsh-skill-filesystem');
const toolSkill = await load('dsh-tool-skill');
const ctx = new Context();
ctx.provide('systemPrompt', { tools() {}, context() {}, getContextOrder() { return 10; } });
const managed = await managedTools(ctx, ToolRuntime, directory, phase === 'build' ? 'build' : 'analyze', skill);
const tools = await generalTools(directory, process.env.APPFORGE_TOOLCHAIN, phase, managed.verify,
  { inputSha: expected, identitiesSha: metadata.toolIdentitiesSha });
const input = join(directory, 'input.apk');
async function fileSha(path) {
  let size = 0;
  const value = createHash('sha256');
  for await (const block of createReadStream(path, { flags: constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK })) {
    size += block.length;
    if (size > 64 * 1024 * 1024) throw Error('APPFORGE_HARNESS_INPUT_SIZE');
    value.update(block);
  }
  return value.digest('hex');
}
async function checkInput() {
  if (await fileSha(input) !== expected) throw Error('APPFORGE_HARNESS_INPUT_CHANGED');
}
const reportFile = join(directory, 'analysis.json'), payloadFile = join(directory, 'payload.json');
const planFile = join(directory, 'plan.json');
const recipeFile = join(directory, 'recipe.json');
let archivedRecipe;
if (fromRecipe) {
  if (await fileSha(recipeFile) !== metadata.recipeSha) throw Error('APPFORGE_RECIPE_SKILL_CHANGED');
  const bytes = await readFile(recipeFile);
  if (bytes.length > 16 * 1024) throw Error('APPFORGE_RECIPE_FORMAT');
  archivedRecipe = validateStructuredRecipe(JSON.parse(bytes));
}
const decoded = join(directory, 'decoded'), readable = join(directory, 'jadx'), framework = join(directory, 'framework');
async function inspect(apk, tree, java, signal) {
  return JSON.parse(await tools.python('appforge_apk_analysis.py', ['--apk', apk, '--decoded', tree,
    '--jadx', java, '--sha256', await fileSha(apk)], signal));
}
async function identity(apk, pkg, signal) {
  const data = await tools.aapt(['dump', 'badging', apk], signal);
  if (!data.includes(`package: name='${pkg}' versionCode='${metadata.versionCode}'`))
    throw Error('APPFORGE_HARNESS_APK_IDENTITY');
}

try {
  await ctx.plugin(SkillRegistry);
  await ctx.plugin(filesystem, { dshHome: home, agentsHome: join(home, 'agents'), watch: false });
  toolSkill.apply({ skills: ctx.skills, tools: managed.runtime, on() {} });
  const skillResult = await managed.invoke('skill', { name: skill });
  if (skillResult.isError || (await ctx.skills.get(skill))?.provider !== 'filesystem'
      || !skillResult.content.some(item => item.text?.includes(recipe))) throw Error('APPFORGE_HARNESS_SKILL_MISMATCH');
  const name = phase === 'build' ? 'appforge_build_apk' : 'appforge_analyze_apk';
  managed.register(name, 'Controlled single APK ' + phase, async (_args, { signal }) => {
    await checkInput();
    if (phase === 'scan') {
      await identity(input, metadata.sourcePackage, signal);
      await mkdir(framework);
      await tools.apktool(['d', '-j', '1', '-p', framework, '-o', decoded, input], signal);
      await tools.jadx(['--threads-count', '1', '--no-res', '--output-dir', readable, input], signal);
      const report = await inspect(input, decoded, readable, signal);
      if (report.manifest.packageName !== metadata.sourcePackage) throw Error('APPFORGE_ANALYSIS_INPUT_CHANGED');
      await writeFile(reportFile, JSON.stringify(report), { flag: 'wx' });
      await tools.python('appforge_apk_patch.py', ['identity', '--analysis', reportFile], signal);
      const request = await readFile(join(directory, 'request.txt'), 'utf8');
      let data = { request, analysis: report.modelSummary };
      if (repair) {
        const previousBytes = await readFile(join(directory, 'previous-plan.json'));
        data = repairModelPayload(data, previousBytes, repair, metadata, sha(await readFile(reportFile)));
      }
      const payload = JSON.stringify(data);
      if (Buffer.byteLength(payload) > (repair ? 88 : 68) * 1024) throw Error('APPFORGE_MODEL_PLAN_INPUT');
      await writeFile(payloadFile, payload, { flag: 'wx' });
      await checkInput();
      return { phase, payloadSha: sha(payload), analysisSha: sha(await readFile(reportFile)) };
    }
    if (phase === 'plan') {
      const payloadBytes = await readFile(payloadFile);
      if (payloadBytes.length > (repair ? 88 : 68) * 1024 || sha(payloadBytes) !== approval || !fromRecipe && !modelKey)
        throw Error('APPFORGE_MODEL_PLAN_INPUT');
      let proposal;
      if (fromRecipe) {
        const selections = recipeSelections(archivedRecipe, JSON.parse(await readFile(reportFile)), {
          packageName: metadata.sourcePackage, versionCode: metadata.versionCode,
          signers: [metadata.originalSignerSha], sha256: expected,
        });
        const selectedFile = join(directory, 'selections-0.json');
        await writeFile(selectedFile, JSON.stringify(selections), { flag: 'wx' });
        const patch = JSON.parse(await tools.python('appforge_apk_patch.py', ['bind', '--analysis', reportFile, '--selections', selectedFile], signal));
        proposal = { changes: selections, patch, replansUsed: 0 };
      } else {
        const { PUBLIC_BASE_URL } = await load('dsh-llm-deepseek');
        const deadline = AbortSignal.timeout(45_000);
        const planningSignal = AbortSignal.any([signal, deadline]);
        proposal = await proposeGeneralPatch(load, JSON.parse(payloadBytes), {
          id: basename(directory), directory, model: 'deepseek-flash', baseURL: PUBLIC_BASE_URL,
          apiKey: modelKey, maxReplans: metadata.maxReplans, signal: planningSignal,
          validate: async (changes, attempt) => {
            const selections = join(directory, 'selections-' + attempt + '.json');
            await writeFile(selections, JSON.stringify(changes), { flag: 'wx' });
            return JSON.parse(await tools.python('appforge_apk_patch.py', ['bind', '--analysis', reportFile,
              '--selections', selections], planningSignal));
          },
        });
      }
      const plan = { schema: 2, recipe, skill, skillSha: metadata.skillSha, sourcePackage: metadata.sourcePackage,
        targetPackage: metadata.targetPackage, versionCode: metadata.versionCode, inputSha: expected,
        payloadSha: approval, analysisSha: sha(await readFile(reportFile)),
        selections: proposal.changes, patch: proposal.patch, planner: fromRecipe ? 'recipe' : 'deepseek', replansUsed: proposal.replansUsed };
      if (fromRecipe) { plan.archiveSha = metadata.archiveSha; plan.recipeSha = metadata.recipeSha; }
      if (repair) plan.repair = repair;
      const bytes = JSON.stringify(plan);
      await writeFile(planFile, bytes, { flag: 'wx' });
      return { phase, digest: sha(bytes) };
    }
    const planBytes = await readFile(planFile), plan = JSON.parse(planBytes);
    if (sha(planBytes) !== approval || plan.inputSha !== expected || plan.targetPackage !== metadata.targetPackage
        || plan.versionCode !== metadata.versionCode || plan.skillSha !== metadata.skillSha
        || plan.payloadSha !== sha(await readFile(payloadFile)) || plan.analysisSha !== sha(await readFile(reportFile))
        || JSON.stringify(plan.repair) !== JSON.stringify(repair))
      throw Error('APPFORGE_HARNESS_APPROVAL_MISMATCH');
    const selectionsFile = join(directory, 'approved-selections.json');
    await writeFile(selectionsFile, JSON.stringify(plan.selections), { flag: 'wx' });
    const patchPlan = (await tools.python('appforge_apk_patch.py', ['bind', '--analysis', reportFile,
      '--selections', selectionsFile], signal)).trimEnd();
    if (patchPlan !== JSON.stringify(plan.patch)) throw Error('APPFORGE_HARNESS_APPROVAL_MISMATCH');
    const patchFile = join(directory, 'patch-plan.json');
    await writeFile(patchFile, patchPlan, { flag: 'wx' });
    console.log('APPFORGE_HARNESS_STAGE PATCHING');
    const patched = join(directory, 'patched');
    const receipt = await tools.python('appforge_apk_patch.py', ['apply', '--analysis', reportFile,
      '--plan', patchFile, '--approval', sha(patchPlan), '--apk', input, '--decoded', decoded, '--output', patched], signal);
    await writeFile(join(directory, 'patch-receipt.json'), receipt, { flag: 'wx' });
    console.log('APPFORGE_HARNESS_STAGE BUILDING');
    const rebuilt = join(directory, 'rebuilt.apk');
    await tools.rebuild(['b', '-j', '1', '-p', framework, '--aapt', tools.aaptPath, '-o', rebuilt, patched], signal);
    await identity(rebuilt, metadata.targetPackage, signal);
    const afterTree = join(directory, 'output-decoded'), afterJava = join(directory, 'output-jadx');
    await tools.apktool(['d', '-j', '1', '-p', framework, '-o', afterTree, rebuilt], signal);
    await tools.jadx(['--threads-count', '1', '--no-res', '--output-dir', afterJava, rebuilt], signal);
    const after = await inspect(rebuilt, afterTree, afterJava, signal);
    const before = JSON.parse(await readFile(reportFile));
    for (const operation of plan.selections) {
      const source = before.candidates.find(row => row.id === operation.candidateId);
      const keyFields = source.kind.startsWith('resource-') ? ['kind', 'name', 'qualifier'] : ['kind', 'classDescriptor', 'method'];
      const rows = after.candidates.filter(row => keyFields.every(key => row[key] === source[key]));
      if (rows.length !== 1 || rows[0].value !== operation.after) throw Error('APPFORGE_PATCH_POSTCONDITION_FAILED');
    }
    await checkInput();
    return { phase, unsignedSha: await fileSha(rebuilt), approval };
  });
  const result = await managed.invoke(name, {});
  if (result.isError) throw Error(managedToolFailureCode(result));
  console.log('APPFORGE_HARNESS ' + result.content[0].text);
} catch (failure) {
  const message = failure?.message ?? '';
  console.log('APPFORGE_GENERAL_ERROR ' + (/^APPFORGE_[A-Z0-9_]+$/.test(message) ? message : 'APPFORGE_HARNESS_FAILED'));
  process.exitCode = 1;
} finally { try { await ctx.fiber.dispose(); } finally { await tools.close(); } }
