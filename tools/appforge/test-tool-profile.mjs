// 锁定 JADX 真实类验证 HOME 与 user.home 不同的旧场景，以及外部插件目录隔离。
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { mkdtemp, mkdir, writeFile, rename, symlink, realpath, readFile, rm } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { promisify } from 'node:util';
import { taskToolProfile } from '../../app/src/appforge/assets/appforge-tool-profile.mjs';

const exec = promisify(execFile);
const javaHome = process.env.JAVA_HOME;
assert.ok(javaHome, 'JAVA_HOME must select JDK 17');
const jar = resolve('build/appforge/bundled-toolchain/upstream-jadx.jar');
const work = await realpath(await mkdtemp(resolve('build/appforge/tool-profile-')));
const source = `import jadx.commons.app.JadxCommonFiles;
import jadx.plugins.tools.JadxPluginsTools;
import jadx.plugins.tools.utils.PluginFiles;
public class ToolProfileProbe {
  public static void main(String[] args) {
    System.out.println("PROFILE_home=" + System.getProperty("user.home"));
    System.out.println("PROFILE_tmp=" + System.getProperty("java.io.tmpdir"));
    System.out.println("PROFILE_config=" + JadxCommonFiles.getConfigDir());
    System.out.println("PROFILE_cache=" + JadxCommonFiles.getCacheDir());
    System.out.println("PROFILE_dropins=" + PluginFiles.DROPINS_DIR);
    System.out.println("PROFILE_plugins=" + JadxPluginsTools.getInstance().getEnabledPluginPaths());
  }
}`;
await writeFile(join(work, 'ToolProfileProbe.java'), source);
await exec(join(javaHome, 'bin/javac'), ['-cp', jar, join(work, 'ToolProfileProbe.java')], { timeout: 30_000 });
const basic = { PATH: '/usr/bin:/bin', JAVA_HOME: javaHome, LANG: 'C.UTF-8' };
const oldHome = join(work, 'old-user-home');
await mkdir(oldHome);
const legacyEnv = { ...basic, HOME: join(work, 'intended-task-home') };
async function probe(args, env) {
  const { stdout } = await exec(join(javaHome, 'bin/java'), ['-Dos.name=Linux', '-Duser.home=' + oldHome,
    ...args, '-cp', jar + ':' + work, 'ToolProfileProbe'], { env, timeout: 30_000 });
  return Object.fromEntries(stdout.split('\n').filter(line => line.startsWith('PROFILE_'))
    .map(line => { const at = line.indexOf('='); return [line.slice(8, at), line.slice(at + 1)]; }));
}
const old = await probe([], legacyEnv);
assert.equal(old.home, oldHome);
assert.ok(old.config.startsWith(oldHome + '/'), 'HOME alone must reproduce unscoped Java config');
await mkdir(old.dropins, { recursive: true });
const marker = join(old.dropins, 'owned-profile-probe.jar');
await writeFile(marker, 'inert self-owned marker; never loaded as executable code');
assert.ok((await probe([], legacyEnv)).plugins.includes(marker));
const profile = await taskToolProfile(work, 'analyze', javaHome);
const current = await probe(profile.javaArgs, profile.env);
for (const key of ['home', 'tmp', 'config', 'cache', 'dropins'])
  assert.ok(current[key].startsWith(work + '/tool-profile-analyze/'), key);
assert.equal(current.plugins, '[]');
assert.equal(await readFile(marker, 'utf8'), 'inert self-owned marker; never loaded as executable code');
assert.equal(profile.env.JAVA_TOOL_OPTIONS, undefined);
assert.equal(profile.env.APPFORGE_PATCH_MODEL_KEY, undefined);
await assert.rejects(taskToolProfile(work, 'analyze', javaHome), { code: 'EEXIST' });
const second = await taskToolProfile(work, 'build', javaHome);
assert.notEqual(second.env.JADX_CONFIG_DIR, profile.env.JADX_CONFIG_DIR);
await symlink(work, work + '-link');
await assert.rejects(taskToolProfile(work + '-link', 'build', javaHome), /WORKSPACE_CHANGED/);
await rename(profile.env.TMPDIR, profile.env.TMPDIR + '-original');
await mkdir(profile.env.TMPDIR);
await assert.rejects(profile.verify(), /WORKSPACE_CHANGED/);
await rm(work + '-link');
console.log(JSON.stringify({ status: 'PASS', work, legacyExternalPluginVisible: true,
  taskExternalPluginPaths: current.plugins, checks: 8 }));
