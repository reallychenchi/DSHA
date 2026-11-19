// 宿主真实工具验算；不安装、不启动设备，也不宣称 Android 工作台已接入。
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { copyFile, mkdir, mkdtemp, readFile, realpath, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { promisify } from 'node:util';
import { taskToolProfile } from '../../app/src/appforge/assets/appforge-tool-profile.mjs';

const exec = promisify(execFile);
const repo = await realpath(resolve('.'));
const apk = process.argv[2];
assert.ok(apk && process.env.JAVA_HOME && process.env.ANDROID_HOME,
  'Usage: JAVA_HOME=<JDK17> ANDROID_HOME=<SDK> node tools/appforge/verify-reader-patch.mjs <owned-reader.apk>');
const javaHome = await realpath(process.env.JAVA_HOME);
const java = join(javaHome, 'bin/java');
const tools = join(process.env.ANDROID_HOME, 'build-tools/37.0.0');
const apktool = join(repo, 'build/appforge/toolchain-inputs/apktool_3.0.3.jar');
const jadx = join(repo, 'build/appforge/bundled-toolchain/upstream-jadx.jar');
const assets = join(repo, 'app/src/appforge/assets');
const work = await realpath(await mkdtemp(join(repo, 'build/appforge/reader-patch-')));
const sha = data => createHash('sha256').update(data).digest('hex');
const input = join(work, 'input.apk');
await copyFile(apk, input);
const inputHash = sha(await readFile(input));
const receipts = [];
async function run(name, file, args, profile) {
  await profile.verify();
  const startedAt = new Date().toISOString();
  let result;
  try {
    result = await exec(file, args, { cwd: work, env: profile.env, timeout: 90_000,
      maxBuffer: 17 * 1024 * 1024, encoding: 'utf8' });
  } catch (error) {
    receipts.push({ name, startedAt, finishedAt: new Date().toISOString(),
      exitCode: typeof error.code === 'number' ? error.code : null,
      signal: error.signal ?? null, status: error.killed ? 'TERMINATED' : 'FAILED' });
    await writeFile(join(work, 'tool-receipts.json'), JSON.stringify(receipts, null, 2));
    await writeFile(join(work, name + '.failed.txt'), (error.stdout ?? '') + '\n' + (error.stderr ?? ''));
    throw error;
  }
  await writeFile(join(work, name + '.stdout.txt'), result.stdout);
  await writeFile(join(work, name + '.stderr.txt'), result.stderr);
  receipts.push({ name, startedAt, finishedAt: new Date().toISOString(), exitCode: 0,
    stdoutSha256: sha(result.stdout), stderrSha256: sha(result.stderr), status: 'COMPLETED' });
  await writeFile(join(work, 'tool-receipts.json'), JSON.stringify(receipts, null, 2));
  return result.stdout;
}
const analysis = await taskToolProfile(work, 'analyze', javaHome);
const build = await taskToolProfile(work, 'build', javaHome);
const javaArgs = profile => ['-Xmx384m', ...profile.javaArgs];
const apktoolArgs = (profile, ...args) => [...javaArgs(profile), '-jar', apktool, ...args];
const jadxArgs = (profile, ...args) => [...javaArgs(profile), '-cp', jadx, 'jadx.cli.JadxCLI', ...args];
const versions = {
  apktool: (await run('apktool-version', java, apktoolArgs(analysis, '--version'), analysis)).trim(),
  jadx: (await run('jadx-version', java, jadxArgs(analysis, '--version'), analysis)).trim(),
};
assert.equal(versions.apktool, '3.0.3');
assert.equal(versions.jadx, '1.5.6');
const framework = join(work, 'framework');
await mkdir(framework);
const decoded = join(work, 'decoded');
await run('decode', java, apktoolArgs(analysis, 'd', '-j', '1', '-p', framework, '-o', decoded, input), analysis);
const readable = join(work, 'jadx');
await run('jadx', java, jadxArgs(analysis, '--threads-count', '1', '--no-res', '--output-dir', readable, input), analysis);
const reportBytes = await run('scan', '/usr/bin/python3', [join(assets, 'appforge_apk_analysis.py'),
  '--apk', input, '--decoded', decoded, '--jadx', readable, '--sha256', inputHash], analysis);
const report = JSON.parse(reportBytes);
await writeFile(join(work, 'analysis.json'), reportBytes);
assert.equal(report.manifest.packageName, 'org.appforge.samples.reader');
assert.ok(report.dex[0].classCount > 0);
const method = report.candidates.find(row => row.method === 'showSponsoredCard()Z');
const title = report.candidates.find(row => row.name === 'reader_title');
assert.ok(method?.supported && title?.supported);
await writeFile(join(work, 'selections.json'), JSON.stringify([
  { candidateId: method.id, after: false }, { candidateId: title.id, after: 'AppForge Reader Updated' },
]));
const contract = join(assets, 'appforge_apk_patch.py');
const plan = await run('bind', '/usr/bin/python3', [contract, 'bind', '--analysis', join(work, 'analysis.json'),
  '--selections', join(work, 'selections.json')], analysis);
// CLI 的结尾换行不是规范计划内容的一部分。
const planBytes = plan.trimEnd();
await writeFile(join(work, 'plan.json'), planBytes);
const approval = sha(planBytes);
const patched = join(work, 'patched');
const receipt = JSON.parse(await run('patch', '/usr/bin/python3', [contract, 'apply',
  '--analysis', join(work, 'analysis.json'), '--plan', join(work, 'plan.json'), '--approval', approval,
  '--apk', input, '--decoded', decoded, '--output', patched], build));
assert.equal(receipt.status, 'PATCH_VERIFIED');
assert.equal(receipt.files.filter(row => row.changed).length, 3);
const rebuilt = join(work, 'rebuilt.apk');
await run('rebuild', java, apktoolArgs(build, 'b', '-j', '1', '--aapt', join(tools, 'aapt2'),
  '-p', framework, '-o', rebuilt, patched), build);
const aligned = join(work, 'aligned.apk');
await run('align', join(tools, 'zipalign'), ['-P', '16', '4', rebuilt, aligned], build);
await run('alignment-check', join(tools, 'zipalign'), ['-c', '-P', '16', '4', aligned], build);
const badging = await run('output-identity', join(tools, 'aapt2'), ['dump', 'badging', aligned], build);
assert.ok(badging.includes("package: name='org.appforge.samples.reader.appforge' versionCode='7'"));
assert.ok(badging.includes("application-label:'AppForge Reader Updated'"));
const afterDecoded = join(work, 'output-decoded');
await run('output-decode', java, apktoolArgs(build, 'd', '-j', '1', '-p', framework,
  '-o', afterDecoded, aligned), build);
const afterJadx = join(work, 'output-jadx');
await run('output-jadx', java, jadxArgs(build, '--threads-count', '1', '--no-res', '--output-dir', afterJadx, aligned), build);
const outputHash = sha(await readFile(aligned));
const after = JSON.parse(await run('output-scan', '/usr/bin/python3', [join(assets, 'appforge_apk_analysis.py'),
  '--apk', aligned, '--decoded', afterDecoded, '--jadx', afterJadx, '--sha256', outputHash], build));
assert.equal(after.candidates.find(row => row.method === 'showSponsoredCard()Z').value, false);
assert.equal(after.candidates.find(row => row.name === 'reader_content_visible').value, 'true');
assert.equal(after.candidates.find(row => row.name === 'reader_body').value, 'Reader article stays available');
assert.equal(after.candidates.find(row => row.name === 'reader_title').value, 'AppForge Reader Updated');
const owner = 'assets/fixture-owner.txt';
assert.deepEqual(await readFile(join(decoded, owner)), await readFile(join(afterDecoded, owner)));
for (const row of receipt.files) assert.equal(sha(await readFile(join(decoded, row.file))), row.beforeSha256);
assert.equal(sha(await readFile(apk)), inputHash);
assert.equal(sha(await readFile(input)), inputHash);
const evidence = { status: 'PASS', scope: 'host bounded scan/patch/rebuild; unsigned; no device install',
  inputSha256: inputHash, planSha256: approval, outputSha256: outputHash, versions,
  toolInputs: { apktoolSha256: sha(await readFile(apktool)), jadxSha256: sha(await readFile(jadx)) },
  changedFiles: receipt.files.filter(row => row.changed).map(row => row.file),
  unchangedFiles: receipt.files.filter(row => !row.changed).length, checks: 9 };
await writeFile(join(work, 'evidence.json'), JSON.stringify(evidence, null, 2));
console.log(JSON.stringify({ work, ...evidence }, null, 2));
