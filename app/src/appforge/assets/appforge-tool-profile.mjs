import { lstat, mkdir, realpath } from 'node:fs/promises';
import { isAbsolute, join } from 'node:path';

/** 固定工具独立使用任务内 Java/JADX 配置，不加载用户安装的外部 JADX 插件。 */
export async function taskToolProfile(directory, phase, javaHome) {
  if (!isAbsolute(directory) || !isAbsolute(javaHome) || !['analyze', 'plan', 'build'].includes(phase))
    throw Error('APPFORGE_HARNESS_ARGUMENTS');
  const root = await lstat(directory);
  if (!root.isDirectory() || root.isSymbolicLink() || await realpath(directory) !== directory)
    throw Error('APPFORGE_HARNESS_WORKSPACE_CHANGED');
  const base = join(directory, 'tool-profile-' + phase);
  // 已存在则失败，不把未知配置/插件目录当作新的受管 Profile。
  await mkdir(base, { mode: 0o700 });
  const names = ['home', 'tmp', 'config', 'cache', 'data', 'jadx-config', 'jadx-cache'];
  const paths = {};
  const identities = [[directory, root], [base, await lstat(base)]];
  for (const name of names) {
    const path = join(base, name);
    await mkdir(path, { mode: 0o700 });
    paths[name] = path;
    identities.push([path, await lstat(path)]);
  }
  async function verify() {
    for (const [path, identity] of identities) {
      const now = await lstat(path);
      if (!now.isDirectory() || now.isSymbolicLink() || now.dev !== identity.dev || now.ino !== identity.ino
          || await realpath(path) !== path) throw Error('APPFORGE_HARNESS_WORKSPACE_CHANGED');
    }
  }
  await verify();
  return {
    verify,
    javaArgs: ['-Duser.home=' + paths.home, '-Djava.io.tmpdir=' + paths.tmp],
    env: { PATH: '/usr/bin:/bin', HOME: paths.home, LANG: 'C.UTF-8', JAVA_HOME: javaHome,
      TMPDIR: paths.tmp, XDG_CONFIG_HOME: paths.config, XDG_CACHE_HOME: paths.cache,
      XDG_DATA_HOME: paths.data, JADX_CONFIG_DIR: paths['jadx-config'], JADX_CACHE_DIR: paths['jadx-cache'] },
  };
}
