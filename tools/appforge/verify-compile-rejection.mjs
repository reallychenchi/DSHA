// 宿主真实控制/负向编译。负向任务仍然失败；本脚本不证明 Android 编排或修复成功。
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, realpath, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { promisify } from 'node:util';
import { taskToolProfile } from '../../app/src/appforge/assets/appforge-tool-profile.mjs';
import { generalRebuildFailureCode } from '../../app/src/appforge/assets/appforge-build-error.mjs';

const exec = promisify(execFile);
const repo = await realpath(resolve('.'));
assert.ok(process.argv[2] && process.env.JAVA_HOME && process.env.ANDROID_HOME,
  'Usage: JAVA_HOME=<JDK17> ANDROID_HOME=<SDK> node tools/appforge/verify-compile-rejection.mjs <fixture-directory>');
const fixture = await realpath(process.argv[2]);
const proof = JSON.parse(await readFile(join(fixture, 'fixture-proof.json')));
assert.equal(proof.package, 'org.appforge.samples.replanprobe');
assert.equal(proof.mutation.changedBytes, 1);
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const input = Object.fromEntries(await Promise.all(['control', 'rejection'].map(async kind => {
  assert.equal(proof.artifacts[kind].file, kind + '.apk');
  const path = join(fixture, proof.artifacts[kind].file);
  assert.equal(sha(await readFile(path)), proof.artifacts[kind].sha256);
  return [kind, path];
})));
const work = await realpath(await mkdtemp(join(repo, 'build/appforge/compile-rejection-check.')));
const javaHome = await realpath(process.env.JAVA_HOME);
const java = join(javaHome, 'bin/java');
const apktool = join(repo, 'build/appforge/toolchain-inputs/apktool_3.0.3.jar');
const jadx = join(repo, 'build/appforge/bundled-toolchain/upstream-jadx.jar');
const lock = JSON.parse(await readFile(join(repo, 'tools/appforge/toolchain.lock.json')));
assert.equal(sha(await readFile(apktool)), lock.apktool.sha256);
const aapt = join(process.env.ANDROID_HOME, 'build-tools/37.0.0/aapt2');
const assets = join(repo, 'app/src/appforge/assets');
const receipts = [];
async function run(name, file, args, profile, expectedFailure = false) {
  await profile.verify();
  const started = Date.now();
  let result;
  try {
    const value = await exec(file, args, {
      cwd: work, env: profile.env, timeout: 90_000, maxBuffer: 17 * 1024 * 1024, encoding: 'utf8',
    });
    result = { ...value, code: 0 };
  } catch (error) {
    await writeFile(join(work, name + '.stdout.txt'), error.stdout ?? '');
    await writeFile(join(work, name + '.stderr.txt'), error.stderr ?? '');
    receipts.push({ name, started, finished: Date.now(), exitCode: error.code, expectedFailure });
    await writeFile(join(work, 'tool-runs.json'), JSON.stringify(receipts, null, 2) + '\n');
    if (!expectedFailure) throw error;
    return error;
  }
  await writeFile(join(work, name + '.stdout.txt'), result.stdout);
  await writeFile(join(work, name + '.stderr.txt'), result.stderr);
  receipts.push({ name, started, finished: Date.now(), exitCode: 0, expectedFailure });
  await writeFile(join(work, 'tool-runs.json'), JSON.stringify(receipts, null, 2) + '\n');
  assert.equal(expectedFailure, false, 'Negative input unexpectedly compiled; do not admit it to device tests');
  return result.stdout;
}
const analyze = await taskToolProfile(work, 'analyze', javaHome);
const build = await taskToolProfile(work, 'build', javaHome);
const args = (profile, ...values) => ['-Xmx384m', ...profile.javaArgs, ...values];
assert.equal((await run('apktool-version', java, args(analyze, '-jar', apktool, '--version'), analyze)).trim(), '3.0.3');
assert.equal((await run('jadx-version', java, args(analyze, '-cp', jadx, 'jadx.cli.JadxCLI', '--version'), analyze)).trim(), '1.5.6');
const controlTree = join(work, 'control-decoded'), negativeTree = join(work, 'negative-decoded');
const framework = join(work, 'framework');
await mkdir(framework);
await run('control-decode', java, args(analyze, '-jar', apktool, 'd', '-j', '1',
  '-p', framework, '-o', controlTree, input.control), analyze);
await run('control-rebuild', java, args(build, '-jar', apktool, 'b', '-j', '1',
  '--aapt', aapt, '-p', framework, '-o', join(work, 'control-rebuilt.apk'), controlTree), build);
await run('negative-decode', java, args(analyze, '-jar', apktool, 'd', '-j', '1',
  '-p', framework, '-o', negativeTree, input.rejection), analyze);
const readable = join(work, 'jadx');
await run('negative-jadx', java, args(analyze, '-cp', jadx, 'jadx.cli.JadxCLI',
  '--threads-count', '1', '--no-res', '--output-dir', readable, input.rejection), analyze);
const reportBytes = await run('negative-scan', '/usr/bin/python3', [
  join(assets, 'appforge_apk_analysis.py'), '--apk', input.rejection, '--decoded', negativeTree,
  '--jadx', readable, '--sha256', proof.artifacts.rejection.sha256,
], analyze);
const report = JSON.parse(reportBytes);
assert.equal(report.manifest.packageName, proof.package);
const method = report.candidates.find(row => row.method === 'showSponsoredCard()Z');
const title = report.candidates.find(row => row.name === 'reader_title');
assert.ok(method?.supported && title?.supported);
assert.ok(report.modelSummary.candidates.some(row => row.id === method.id),
  'Do not admit a fixture when the model cannot see the supported ad method');
assert.ok(report.modelSummary.candidates.some(row => row.id === title.id));
const reportPath = join(work, 'analysis.json'), selections = join(work, 'selections.json');
await writeFile(reportPath, reportBytes);
await writeFile(selections, JSON.stringify([
  { candidateId: method.id, after: false }, { candidateId: title.id, after: 'Replan Reader A' },
]));
const contract = join(assets, 'appforge_apk_patch.py');
const planOutput = await run('negative-bind', '/usr/bin/python3', [
  contract, 'bind', '--analysis', reportPath, '--selections', selections,
], analyze);
// CLI 结尾换行不属于规范计划，审批继续核对产品原有规范摘要。
const planBytes = planOutput.trimEnd();
const plan = join(work, 'approved-plan.json'), approval = sha(Buffer.from(planBytes));
await writeFile(plan, planBytes);
const patched = join(work, 'patched');
const receipt = JSON.parse(await run('negative-apply', '/usr/bin/python3', [
  contract, 'apply', '--analysis', reportPath, '--plan', plan, '--approval', approval,
  '--apk', input.rejection, '--decoded', negativeTree, '--output', patched,
], build));
assert.equal(receipt.status, 'PATCH_VERIFIED');
const plurals = 'res/values/plurals.xml';
assert.deepEqual(await readFile(join(patched, plurals)), await readFile(join(negativeTree, plurals)));
const error = await run('negative-real-rebuild', java, args(build, '-jar', apktool, 'b', '-j', '1',
  '--aapt', aapt, '-p', framework, '-o', join(work, 'negative-rebuilt.apk'), patched), build, true);
assert.equal(error.code, 1);
assert.ok(error.stderr.includes("duplicate quantity 'one'"));
assert.equal(generalRebuildFailureCode(error, patched), 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED');
for (const kind of ['control', 'rejection'])
  assert.equal(sha(await readFile(input[kind])), proof.artifacts[kind].sha256);
const result = {
  status: 'PASS',
  scope: 'host preflight only; control rebuilt, negative compiler really failed after supported patch; no device/model/install claim',
  package: proof.package, inputs: proof.artifacts, certificateSha256: proof.certificateSha256,
  controlBuildExit: 0, negativeBuildExit: error.code,
  negativeFailureCode: 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED',
  patchStatus: receipt.status, failingUnusedPluralUnchangedByPatch: true,
  modelCanSeeBothSelectedCandidates: true,
  analysisSourceSha256: sha(await readFile(join(assets, 'appforge_apk_analysis.py'))),
  originalInputApksUnchanged: true, toolVersions: { apktool: '3.0.3', jadx: '1.5.6' },
  apktoolSha256: lock.apktool.sha256, jadxPreparedJarSha256: sha(await readFile(jadx)),
  approvedHostPatchSha256: approval,
};
await writeFile(join(work, 'preflight.json'), JSON.stringify(result, null, 2) + '\n');
console.log(join(work, 'preflight.json'));
