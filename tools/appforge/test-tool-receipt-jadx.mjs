import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { mkdtemp, mkdir, readFile, realpath, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { randomUUID, createHash } from 'node:crypto';
import { promisify } from 'node:util';
import { toolReceipts, receiptFileHash } from '../../app/src/appforge/assets/appforge-tool-receipts.mjs';
const exec = promisify(execFile);
assert.ok(process.env.JAVA_HOME, 'Select JDK 17 with JAVA_HOME');
const java = await realpath(join(process.env.JAVA_HOME, 'bin/java'));
const jar = await realpath(resolve('build/appforge/bundled-toolchain/upstream-jadx.jar'));
const artifact = await receiptFileHash(jar, 128 * 1024 * 1024);
assert.ok(artifact.bytes > 64 * 1024 * 1024, 'Use the real large locked JADX artifact');
const manifest = JSON.parse(await readFile('app/build/generated/appforgeToolchain/appforge-tool-identities.json'));
assert.equal(artifact.sha256, manifest.tools.jadx.sha256);
// 仅测试宿主 JVM 的运行；Android JRE 不在 Mac 上执行，也不以此证明手机版本。
manifest.tools.java.sha256 = (await receiptFileHash(java)).sha256;
manifest.tools.java.version = 'host-JDK17-test-fixture';
const base = await realpath(await mkdtemp(resolve('build/appforge/tool-receipt-jadx-')));
const directory = join(base, randomUUID()); await mkdir(directory);
await writeFile(join(directory, 'appforge-general-harness.mjs'), 'owned host-only command receipt fixture');
const input = Buffer.from('owned host-only input fixture'); await writeFile(join(directory, 'input.apk'), input);
const receipts = await toolReceipts(directory, 'scan', createHash('sha256').update(input).digest('hex'),
  'appforge-general-harness.mjs', Buffer.from(JSON.stringify(manifest)));
const args = ['-Xmx256m', '-Duser.home=' + directory, '-cp', jar, 'jadx.cli.JadxCLI', '--version'];
const result = await receipts.run({ tool: 'jadx', executable: java, artifact: jar, args },
  () => exec(java, args, { timeout: 30000, maxBuffer: 65536,
    env: { PATH: '/usr/bin:/bin', HOME: directory, JAVA_HOME: process.env.JAVA_HOME } }));
assert.equal(result.stdout.trim(), manifest.tools.jadx.version);
await receipts.close();
const recorded = JSON.parse(await readFile(join(directory, 'tool-receipts-scan.json'))).executions[0];
assert.equal(recorded.exitCode, 0); assert.equal(recorded.version, '1.5.6');
assert.equal(recorded.artifactSha256, artifact.sha256);
console.log(JSON.stringify({ status: 'PASS', artifactBytes: artifact.bytes, artifactSha256: artifact.sha256,
  actualJadxVersion: result.stdout.trim(), scope: 'real locked JADX on host JDK; host JVM identity is a test fixture, no Android runtime claim' }));
