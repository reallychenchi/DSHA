// 只接受本机 errno 或固定工具在 C.UTF-8 下的异常行，不转发路径或原始输出。
const spaceDiagnostic = /^(?:Caused by: |Exception in thread "[^"\r\n]+" )?(?:java\.io\.IOException: |java\.nio\.file\.FileSystemException: [^\r\n]+: )No space left on device\r?$/m;

/** SDK 的 content 用于显示，含 Error: 前缀；只传递结构化结果中的固定业务码。 */
export function managedToolFailureCode(result) {
  const message = result?.error?.message;
  return result?.isError === true && typeof message === 'string'
    && message.match(/^APPFORGE_[A-Z0-9_]+$/)?.[0] === message
    ? message : 'APPFORGE_HARNESS_FAILED';
}

export function buildFailureCode(stage, error) {
  if (error?.code === 'ENOSPC'
      || (Number.isInteger(error?.code) && !error.killed && !error.signal
          && typeof error.stderr === 'string' && spaceDiagnostic.test(error.stderr)))
    return 'STORAGE_INSUFFICIENT';
  return stage;
}

/** 仅把实际非零退出且定位到当前工作副本的编译诊断交给模型；不导出诊断正文。 */
export function generalRebuildFailureCode(error, tree) {
  if (buildFailureCode('', error) === 'STORAGE_INSUFFICIENT') return 'APPFORGE_HARNESS_BUILD_STORAGE_INSUFFICIENT';
  if (!Number.isInteger(error?.code) || error.code <= 0 || error.killed || error.signal || error.cause
      || typeof error.stderr !== 'string' || typeof tree !== 'string' || !tree.startsWith('/')) return null;
  const text = error.stderr.replace(/\r\n/g, '\n');
  if (/(?:OutOfMemoryError|Cannot run program|Permission denied|Exec format error|Cannot allocate memory|No such file or directory|Read-only file system|Too many open files)/.test(text)) return null;
  const path = tree.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const resource = new RegExp('^W: ' + path + '/res/[A-Za-z0-9_./+-]+\\.xml:(?:[0-9]+:){0,2} error: [^\\r\\n]+$', 'm');
  // Smali 诊断可能打印相对路径；实际 Androlib 异常仍须精确指向本次工作目录。
  const smali = /^[^\r\n]+\.smali\[[0-9]+,[0-9]+\] [^\r\n]+$/m;
  const smaliTarget = new RegExp('brut\\.androlib\\.exceptions\\.AndrolibException: Could not smali file: ' + path + '/smali(?:_classes[0-9]+)?/[^\\r\\n]+\\.smali(?:\\r?\\n|$)');
  if (!text.includes('brut.androlib.exceptions.AndrolibException:') || !resource.test(text) && !(smali.test(text) && smaliTarget.test(text))) return null;
  return 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED';
}
