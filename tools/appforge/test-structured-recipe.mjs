import assert from 'node:assert/strict';
import { plainRecipeString, recipeSelections, validateStructuredRecipe } from '../../app/src/appforge/assets/appforge-general-recipe.mjs';

const a = 'a'.repeat(64), b = 'b'.repeat(64), c = 'c'.repeat(64);
const selector = { classDescriptor: 'Lorg/appforge/samples/reader/ReaderActivity;', method: 'showSponsoredCard()Z' };
const operation = { type: 'boolean-method', selector, from: true, to: false };
const recipe = { schemaVersion: 2, executor: 'appforge-structured-v2', id: 'reader-ad-off', title: 'Reader ad removal',
  target: { packageName: 'org.appforge.samples.reader', versionCodes: [7], originalSignerSha256: a, apkSha256: b, apkStructure: 'single-apk' },
  operations: [operation] };
const source = { packageName: recipe.target.packageName, versionCode: 7, signers: [a], sha256: b };
const candidate = { id: c, kind: 'boolean-method', ...selector, supported: true, value: true };
const report = { schema: 1, inputSha256: b, manifest: { packageName: source.packageName }, candidates: [candidate] };
const copy = value => JSON.parse(JSON.stringify(value));
const results = [];
function check(name, run) { run(); results.push(name); }
const error = (run, code) => assert.throws(run, e => e.message === code);

check('fresh-id', () => {
  assert.deepEqual(recipeSelections(recipe, report, source), [{ candidateId: c, after: false }]);
  const next = copy(report); next.candidates[0].id = a;
  assert.deepEqual(recipeSelections(recipe, next, source), [{ candidateId: a, after: false }]);
});
for (const field of ['packageName', 'versionCode', 'signers', 'sha256']) check('source-' + field, () => {
  const value = { ...source, [field]: field === 'versionCode' ? 8 : field === 'signers' ? [c] : c };
  error(() => recipeSelections(recipe, report, value), 'APPFORGE_RECIPE_INPUT_CHANGED');
});
for (const change of ['missing', 'duplicate', 'unsupported', 'changed-before', 'bad-id']) check('candidate-' + change, () => {
  const value = copy(report);
  if (change === 'missing') value.candidates = [];
  if (change === 'duplicate') value.candidates.push(copy(candidate));
  if (change === 'unsupported') value.candidates[0].supported = false;
  if (change === 'changed-before') value.candidates[0].value = false;
  if (change === 'bad-id') value.candidates[0].id = '../other';
  error(() => recipeSelections(recipe, value, source), 'APPFORGE_RECIPE_CANDIDATE_MISMATCH');
});
for (const change of ['command', 'candidateId', 'file', 'output-package', 'noop', 'bad-type', 'digest-array', 'duplicate-selector'])
  check('schema-' + change, () => {
    const value = copy(recipe);
    if (change === 'command') value.command = 'echo forbidden';
    if (change === 'candidateId') value.operations[0].candidateId = c;
    if (change === 'file') value.operations[0].selector = { file: 'smali/Reader.smali' };
    if (change === 'output-package') value.target.outputPackage = source.packageName;
    if (change === 'noop') value.operations[0].to = true;
    if (change === 'bad-type') value.operations[0].to = 'false';
    if (change === 'digest-array') value.target.originalSignerSha256 = [a];
    if (change === 'duplicate-selector') value.operations.push(copy(operation));
    error(() => validateStructuredRecipe(value), 'APPFORGE_RECIPE_FORMAT');
  });
check('exact-resource-qualifier', () => {
  const value = copy(recipe); value.operations = [{ type: 'resource-string', selector: { name: 'title', qualifier: 'values-zh' }, from: 'Reader', to: '阅读器' }];
  const scan = copy(report); scan.candidates = ['values', 'values-zh'].map((qualifier, i) => ({ id: i ? c : a,
    kind: 'resource-string', name: 'title', qualifier, value: 'Reader', supported: true }));
  assert.deepEqual(recipeSelections(value, scan, source), [{ candidateId: c, after: '阅读器' }]);
});
check('literal-values-match-scanner', () => {
  for (const value of ['', '正常文字', '\ufefftitle', 'inside\u0085text', '😀']) assert.equal(plainRecipeString(value), true, value);
  for (const value of ['@string/title', '?attr/name', 'two%words', 'line\nnext', ' bad', 'bad\u00a0', '\ud800', '\udc00'])
    assert.equal(plainRecipeString(value), false, value);
});
console.log(JSON.stringify({ result: 'PASS', scenarios: results.length, checks: results }));
