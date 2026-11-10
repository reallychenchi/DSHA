// 只接受本机 errno 或固定工具在 C.UTF-8 下的异常行，不转发路径或原始输出。
const spaceDiagnostic = /^(?:Caused by: |Exception in thread "[^"\r\n]+" )?(?:java\.io\.IOException: |java\.nio\.file\.FileSystemException: [^\r\n]+: )No space left on device\r?$/m;

export function buildFailureCode(stage, error) {
  if (error?.code === 'ENOSPC'
      || (Number.isInteger(error?.code) && !error.killed && !error.signal
          && typeof error.stderr === 'string' && spaceDiagnostic.test(error.stderr)))
    return 'STORAGE_INSUFFICIENT';
  return stage;
}
