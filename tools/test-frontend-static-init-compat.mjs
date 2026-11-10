import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { runInNewContext } from 'node:vm';
import { testRuntime } from './test-runtime-fixture.mjs';

const recipe = JSON.parse(readFileSync(
  new URL('../app/src/main/assets/frontend-static-init-compat-patch.json', import.meta.url)));
const original = readFileSync(join(testRuntime('raw'), 'node_modules', recipe.module), 'utf8');
assert.equal(createHash('sha256').update(original).digest('hex'), recipe.sourceSha256);
let patched = original;
for (const { before, after } of recipe.patches) {
  assert.equal(patched.split(before).length, 2);
  patched = patched.replace(before, after);
}
assert.doesNotMatch(patched, /\bstatic\s*\{/);

function observe(field) {
  return runInNewContext(`
    class v7 { ${recipe.patches[0][field]} }
    const logger = () => ({ error: (...args) => args });
    Object.setPrototypeOf(logger, v7.prototype);
    class Ss {
      static is(value) { return !!value?.[Ss.is]; }
      ${recipe.patches[1][field]}
    }
    JSON.stringify({
      logger: logger.error("message", 1),
      loggerMethods: Object.keys(v7.prototype),
      context: Ss.is(new Ss()),
      marker: Symbol.keyFor(Ss.is[Symbol.toPrimitive]()),
      loggerFields: Reflect.ownKeys(v7).map(String),
      contextFields: Reflect.ownKeys(Ss).map(String),
    });
  `);
}
const baseline = observe('before');
assert.deepEqual(JSON.parse(baseline).logger, ['message', 1]);
assert.equal(JSON.parse(baseline).context, true);
assert.equal(observe('after'), baseline);
console.log('Frontend static initializers preserve logger and context behavior');
