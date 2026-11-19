import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { constants, createReadStream } from 'node:fs';
import { mkdir, open, readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { promisify } from 'node:util';
import { buildFailureCode } from './appforge-build-error.mjs';
import { managedTools } from './appforge-managed-tools.mjs';
import { taskToolProfile } from './appforge-tool-profile.mjs';
import { toolReceipts } from './appforge-tool-receipts.mjs';

const exec = promisify(execFile);
const sourcePackage = 'cn.appforge.sprint1.adfixture';
const legacyTarget = 'cn.appforge.sprint1.adpatched';
const labelTarget = 'cn.appforge.sprint1.labelpatched';
const changeMode = process.env.APPFORGE_FIXTURE_CHANGE ?? 'ad';
const renameLabel = changeMode === 'label';
const targetPackage = process.env.APPFORGE_TARGET_PACKAGE ?? legacyTarget;
if (!['ad', 'label'].includes(changeMode) || (renameLabel
  ? targetPackage !== labelTarget : targetPackage !== legacyTarget && targetPackage !== legacyTarget + '.standard'))
  throw Error('APPFORGE_HARNESS_TARGET_PACKAGE');
const labelPatch = renameLabel ? await import('./appforge-label-change.mjs') : null;
const resource = 'fixture_ad_enabled';
const mismatchReceipt = 'APPFORGE_HARNESS_RECIPE_MISMATCH';
const stageReceipt = 'APPFORGE_HARNESS_STAGE ';
const recipe = renameLabel ? 'appforge-fixture-label-v1' : 'appforge-fixture-ad-v1';
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const hex = /^[a-f0-9]{64}$/;
const [phase, directory, expected, approval, importedSkill, binding] = process.argv.slice(2);
const skillName = importedSkill ?? (renameLabel ? 'apk-label' : 'apk-ad-removal');
if (!['analyze', 'build'].includes(phase)
    || !/^\/root\/\.appforge-jobs\/[a-f0-9-]{36}$/.test(directory) || !hex.test(expected)
    || (phase === 'build' ? !hex.test(approval) : approval !== (importedSkill ? '-' : undefined))
    || (importedSkill ? !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(importedSkill) || importedSkill.length > 64
        || !/^[a-f0-9]{64}:[a-f0-9]{64}:[a-f0-9]{64}$/.test(binding) : binding !== undefined))
  throw Error('APPFORGE_HARNESS_ARGUMENTS');

const bundledTools = process.env.APPFORGE_TOOLCHAIN;
if (bundledTools !== undefined && !/^\/opt\/appforge-toolchains\/[a-f0-9]{64}$/.test(bundledTools))
  throw Error('APPFORGE_HARNESS_TOOLCHAIN_PATH');
const tools = bundledTools ?? '/root/.appforge-toolchain';
const modules = '/usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai';
const load = name => import(pathToFileURL(join(modules, name, 'lib/index.js')));
const { Context } = await load('cordis');
const { ToolRuntime } = await load('dsh-tools');
const { SkillRegistry } = await load('dsh-skill');
const filesystem = await load('dsh-skill-filesystem');
const toolSkill = await load('dsh-tool-skill');
const home = join(directory, 'skill-home');
if (binding && sha(await readFile(join(home, 'skills', skillName, 'SKILL.md'))) !== binding.split(':')[2])
  throw Error('APPFORGE_HARNESS_SKILL_MISMATCH');
const input = join(directory, 'input.apk');
const planFile = join(directory, 'plan.json');
const modelKey = process.env.APPFORGE_PATCH_MODEL_KEY;
const modelRequest = process.env.APPFORGE_PATCH_MODEL_REQUEST;
const modelReplans = process.env.APPFORGE_PATCH_MODEL_REPLANS;
const replanOf = process.env.APPFORGE_REPLAN_OF ?? '';
const previousFailure = 'APPFORGE_HARNESS_BUILD_REBUILD_FAILED';
delete process.env.APPFORGE_PATCH_MODEL_KEY;
delete process.env.APPFORGE_PATCH_MODEL_REQUEST;
delete process.env.APPFORGE_PATCH_MODEL_REPLANS;
delete process.env.APPFORGE_REPLAN_OF;
if ((renameLabel && modelKey) || (replanOf &&
    (renameLabel || importedSkill || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(replanOf)
      || (phase === 'analyze' && !modelKey)))) throw Error('APPFORGE_HARNESS_ARGUMENTS');
const lineage = replanOf ? { replanOf, previousFailure } : {};
const requestedChange = labelPatch?.labelChange ?? { resource, before: true, after: false };
const maxInputBytes = 8 * 1024 * 1024;
const toolDigests = {
  'jre/bin/java': '7ef33df66f5d7cc1f5c9b2984b3d62eecc67e42fd4347066e106b5b3734c5477',
  'bin/aapt2': '7e5ae2e1f62fc24cab14072555ffd0a1a7e1ce27e82cc1008967b835b6d8df5b',
  'lib/apktool.jar': 'dbf930b076c6b9be08d57c449cacefc3bdd6b71ebd59b3066fc0e1f5b14f9423',
  'lib/jadx.jar': tools === bundledTools
    ? 'fe3e12c45acf75f92369685fd02d1d7a7323385dc725680a9b98a0dac0ea554b'
    : '966d314282d95ff7c72f597bb9c744999856666a3b856575e3c035a9c12a0b65',
};
for (const [file, expectedDigest] of Object.entries(toolDigests)) {
  const digest = createHash('sha256');
  for await (const bytes of createReadStream(join(tools, file), { flags: constants.O_RDONLY | constants.O_NOFOLLOW }))
    digest.update(bytes);
  if (digest.digest('hex') !== expectedDigest) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
}

async function inputDigest() {
  const file = await open(input, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const stat = await file.stat();
    if (!stat.isFile() || stat.size < 4 || stat.size > maxInputBytes)
      throw Error('APPFORGE_HARNESS_INPUT_SIZE');
    const digest = sha(await file.readFile());
    if (digest !== expected) throw Error('APPFORGE_HARNESS_INPUT_CHANGED');
    return digest;
  } finally {
    await file.close();
  }
}

async function run(file, args, signal) {
  await managed.verify();
  await toolProfile.verify();
  const action = () => exec(file, args, {
    cwd: directory, timeout: 60_000, maxBuffer: 1024 * 1024, signal,
    env: toolProfile.env,
  });
  const tool = file === join(tools, 'bin/aapt2') ? 'aapt2' : args.includes('-jar') ? 'apktool' : 'jadx';
  const artifact = tool === 'aapt2' ? file : join(tools, 'lib', tool + '.jar');
  return (await (receipts ? receipts.run({ tool, executable: file, artifact, args, signal }, action) : action())).stdout;
}

const java = join(tools, 'jre/bin/java');
const toolProfile = await taskToolProfile(directory, phase, join(tools, 'jre'));
let receipts = null;
if (bundledTools) {
  const identities = await readFile(join(directory, 'appforge-tool-identities.json'));
  if (sha(identities) !== process.env.APPFORGE_TOOL_IDENTITIES_SHA) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
  receipts = await toolReceipts(directory, phase, expected, 'appforge-harness.mjs', identities);
  if (receipts.identities.toolchainSha256 !== bundledTools.split('/').pop()) throw Error('APPFORGE_HARNESS_TOOLCHAIN_MISMATCH');
}
const aapt = join(tools, 'bin/aapt2');
const apktool = (args, signal) => run(java, [...toolProfile.javaArgs, '-jar', join(tools, 'lib/apktool.jar'), ...args], signal);
async function checkIdentity(apk, pkg, signal) {
  const info = await run(aapt, ['dump', 'badging', apk], signal);
  if (!info.includes(`package: name='${pkg}' versionCode='1'`)) throw Error('APPFORGE_HARNESS_APK_IDENTITY');
  return info;
}
async function decode(name, signal) {
  const scratch = join(directory, name);
  await mkdir(scratch);
  const framework = join(scratch, 'framework');
  const tree = join(scratch, 'decoded');
  await mkdir(framework);
  await apktool(['d', '-s', '-p', framework, '-o', tree, input], signal);
  return { tree, framework };
}

let resourceMismatch = false;
let modelFailure;
let buildFailure;
async function buildStep(code, signal, action) {
  try {
    return await action();
  } catch (error) {
    if (!signal.aborted) buildFailure = buildFailureCode(code, error);
    throw error;
  }
}

function rejectResource() {
  resourceMismatch = true;
  throw Error(mismatchReceipt);
}

async function readBools(file) {
  try {
    return await readFile(file, 'utf8');
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
    return '';
  }
}

async function findAdFlag(tree) {
  const res = join(tree, 'res');
  const file = join(res, 'values/bools.xml');
  const xml = await readBools(file);
  const definition = new RegExp(`name="${resource}"`, 'g');
  const original = `<bool name="${resource}">true</bool>`;
  if ([...xml.matchAll(definition)].length !== 1 || !xml.includes(original)) rejectResource();
  for (const entry of await readdir(res, { withFileTypes: true })) {
    if (entry.isDirectory() && entry.name.startsWith('values-')
        && [...(await readBools(join(res, entry.name, 'bools.xml'))).matchAll(definition)].length > 0)
      rejectResource();
  }
  return { file, xml, old: original };
}

const ctx = new Context();
ctx.provide('systemPrompt', { tools() {}, context() {}, getContextOrder() { return 10; } });
const managed = await managedTools(ctx, ToolRuntime, directory, phase, skillName);
const runtime = managed.runtime;
function register(name, description, execute) {
  managed.register(name, description, execute);
}
async function invoke(name, args) {
  const result = await managed.invoke(name, args);
  if (result.isError) throw Error(result.content[0].text);
  return JSON.parse(result.content[0].text);
}

try {
  await ctx.plugin(SkillRegistry);
  await ctx.plugin(filesystem, { dshHome: home, agentsHome: join(home, 'agents'), watch: false });
  toolSkill.apply({ skills: ctx.skills, tools: runtime, on() {} });
  const skillResult = await managed.invoke('skill', { name: skillName });
  const loaded = await ctx.skills.get(skillName, { signal: AbortSignal.timeout(5000) });
  if (skillResult.isError) throw Error(skillResult.error?.message ?? 'APPFORGE_HARNESS_SKILL_FAILED');
  if (loaded?.provider !== 'filesystem'
      || !skillResult.content.some(item => item.text?.includes(recipe)))
    throw Error('APPFORGE_HARNESS_SKILL_MISMATCH');

  if (phase === 'analyze') {
    let replansUsed = 0;
    register('appforge_analyze_apk', 'Analyze the staged APK and return a fixture-bound plan.',
        async (_args, { signal }) => {
          const inputSha = await inputDigest();
          await checkIdentity(input, sourcePackage, signal);
          const { tree } = await decode('analysis', signal);
          await findAdFlag(tree);
          if (labelPatch && labelPatch.updateLabel(await readFile(join(tree, 'AndroidManifest.xml'), 'utf8')) === null)
            rejectResource();
          const jadx = join(directory, 'analysis/jadx');
          await run(java, [...toolProfile.javaArgs, '-cp', join(tools, 'lib/jadx.jar'), 'jadx.cli.JadxCLI',
            '--no-res', '--output-dir', jadx, input], signal);
          const source = await readFile(join(jadx, 'sources/cn/appforge/sprint1/adfixture/FixtureActivity.java'), 'utf8');
          if (!source.includes('Sponsored fixture banner') || !source.includes('AppForge article'))
            throw Error('APPFORGE_HARNESS_FIXTURE_CODE_MISMATCH');
          await inputDigest();
          let change = requestedChange;
          if (modelKey) {
            try {
              if (!modelRequest?.trim() || Buffer.byteLength(modelRequest) > 1024)
                throw Error('APPFORGE_MODEL_PLAN_INVALID');
              if (!/^[0-2]$/.test(modelReplans ?? ''))
                throw Error('APPFORGE_MODEL_PLAN_INPUT');
              const { PUBLIC_BASE_URL } = await load('dsh-llm-deepseek');
              const { proposeFixturePatch } = await import('./appforge-patch-planner.mjs');
              ({ change, replansUsed } = await proposeFixturePatch(load, {
                id: directory.split('/').pop(), directory, request: modelRequest, resource, model: 'deepseek-flash',
                baseURL: PUBLIC_BASE_URL, apiKey: modelKey, maxReplans: Number(modelReplans),
                buildFailure: replanOf ? previousFailure : undefined,
                signal: AbortSignal.any([signal, AbortSignal.timeout(45_000)]),
              }));
            } catch (error) {
              modelFailure = /^APPFORGE_MODEL_[A-Z_]+$/.test(error?.message ?? '')
                ? error.message : 'APPFORGE_MODEL_PLAN_FAILED';
              throw error;
            }
          }
          const plan = { recipe, skill: skillName, sourcePackage, targetPackage, inputSha, ...change,
            ...(modelKey ? { planner: 'deepseek' } : {}), ...lineage, ...(binding ? { binding } : {}) };
          await writeFile(planFile, JSON.stringify(plan), { flag: 'wx' });
          return plan;
        });
    const blocked = await runtime.execute({
      name: 'appforge_build_apk', arguments: {}, callId: 'before-approval', signal: AbortSignal.timeout(5000),
    });
    if (!blocked.isError) throw Error('APPFORGE_HARNESS_APPROVAL_REQUIRED');
    const plan = await invoke('appforge_analyze_apk', {});
    console.log('APPFORGE_HARNESS ' + JSON.stringify({ phase, plan, digest: sha(await readFile(planFile)),
      ...(modelKey ? { replansUsed } : {}) }));
  } else {
    const bytes = await readFile(planFile);
    const modelPlanned = !renameLabel && JSON.parse(bytes).planner === 'deepseek';
    const expectedPlan = { recipe, skill: skillName, sourcePackage, targetPackage, inputSha: expected, ...requestedChange,
      ...(modelPlanned ? { planner: 'deepseek' } : {}), ...lineage, ...(binding ? { binding } : {}) };
    if ((replanOf && !modelPlanned) || sha(bytes) !== approval || bytes.toString() !== JSON.stringify(expectedPlan))
      throw Error('APPFORGE_HARNESS_APPROVAL_MISMATCH');
    register('appforge_build_apk', 'Apply the approved fixture recipe and rebuild a side-by-side APK.',
        async (_args, { signal }) => {
          await inputDigest();
          await buildStep('AAPT2_UNAVAILABLE', signal, () => run(aapt, ['version'], signal));
          const { tree, framework } = await buildStep('DECODE_FAILED', signal, () => decode('build', signal));
          const flag = await findAdFlag(tree);
          console.log(stageReceipt + 'PATCHING');
          const manifest = join(tree, 'AndroidManifest.xml');
          let xml = await readFile(manifest, 'utf8');
          if (labelPatch) {
            xml = labelPatch.updateLabel(xml);
            if (xml === null) rejectResource();
          } else {
            await buildStep('PATCH_WRITE_FAILED', signal,
              () => writeFile(flag.file, flag.xml.replace(flag.old, flag.old.replace('>true<', '>false<'))));
          }
          const old = `package="${sourcePackage}"`;
          if (xml.split(old).length !== 2) throw Error('APPFORGE_HARNESS_MANIFEST_MISMATCH');
          await buildStep('PATCH_WRITE_FAILED', signal,
            () => writeFile(manifest, xml.replace(old, `package="${targetPackage}"`)));
          const apk = join(directory, 'rebuilt.apk');
          console.log(stageReceipt + 'BUILDING');
          await buildStep('REBUILD_FAILED', signal,
            () => apktool(['b', '-p', framework, '--aapt', aapt, '-o', apk, tree], signal));
          await buildStep('OUTPUT_CHECK_FAILED', signal, async () => {
            const info = await checkIdentity(apk, targetPackage, signal);
            const resources = await run(aapt, ['dump', 'resources', apk], signal);
            const flagValue = /bool\/fixture_ad_enabled[^\n]*\n[^\n]*\b(true|false)\b/.exec(resources)?.[1];
            if (flagValue !== (renameLabel ? 'true' : 'false')
                || (renameLabel && !info.split('\n').includes(`application-label:'${requestedChange.after}'`)))
              throw Error('APPFORGE_HARNESS_BUILD_OUTPUT_CHECK_FAILED');
          });
          await inputDigest();
          return { unsignedSha: sha(await readFile(apk)), approval };
        });
    const result = await invoke('appforge_build_apk', {});
    console.log('APPFORGE_HARNESS ' + JSON.stringify({ phase, ...result }));
  }
} catch (error) {
  if (resourceMismatch) console.log(`${mismatchReceipt} ${phase}`);
  else if (modelFailure) console.log('APPFORGE_HARNESS_MODEL_ERROR ' + modelFailure);
  else if (buildFailure) console.log('APPFORGE_HARNESS_BUILD_ERROR ' + buildFailure);
  else throw error;
  process.exitCode = 1;
} finally {
  try { await ctx.fiber.dispose(); } finally { if (receipts) await receipts.close(); }
}
