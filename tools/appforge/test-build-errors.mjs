import assert from 'node:assert/strict';
import { buildFailureCode } from '../../app/src/appforge/assets/appforge-build-error.mjs';

const rebuild = 'REBUILD_FAILED';
const lowSpace = 'STORAGE_INSUFFICIENT';
const diagnostic = 'Caused by: java.io.IOException: No space left on device\n';
assert.equal(buildFailureCode('PATCH_WRITE_FAILED', { code: 'ENOSPC' }), lowSpace);
assert.equal(buildFailureCode(rebuild, { code: 1, stderr: diagnostic }), lowSpace);
assert.equal(buildFailureCode('DECODE_FAILED', {
  code: 1,
  stderr: 'Exception in thread "main" java.nio.file.FileSystemException: /private/scratch: No space left on device\r\n',
}), lowSpace);
assert.equal(buildFailureCode(rebuild, { code: 1, stderr: 'No space left on device (resource value)\n' }), rebuild);
assert.equal(buildFailureCode(rebuild, { code: 1, stderr: diagnostic, killed: true }), rebuild);
assert.equal(buildFailureCode(rebuild, { code: 1, stderr: diagnostic, signal: 'SIGTERM' }), rebuild);
assert.equal(buildFailureCode(rebuild, { code: 'ERR_CHILD_PROCESS_STDIO_MAXBUFFER', stderr: diagnostic }), rebuild);
assert.equal(buildFailureCode(rebuild, { code: 'EACCES' }), rebuild);
console.log('AppForge build error classification passed');
