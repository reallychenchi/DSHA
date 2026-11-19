// 规范 Recipe 只选择本次只读扫描的候选；字段不会作为路径、命令或脚本执行。
const invalid = () => { throw Error('APPFORGE_RECIPE_FORMAT'); };
const keys = (value, fields) => value && typeof value === 'object' && !Array.isArray(value)
  && Object.keys(value).length === fields.length && fields.every(field => Object.hasOwn(value, field));
const whitespace = '[\\x09-\\x0d\\x1c-\\x20\\x85\\xa0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000]';
const edgeWhitespace = new RegExp('^' + whitespace + '|' + whitespace + '$');
const anyWhitespace = new RegExp(whitespace);
const javaBlank = /^[\x09-\x0d\x1c-\x20\u1680\u2000-\u2006\u2008-\u200a\u2028\u2029\u205f\u3000]*$/;
const hex = /^[a-f0-9]{64}$/;
const wellFormed = value => !/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/u.test(value);
export const plainRecipeString = value => typeof value === 'string' && wellFormed(value)
  && Buffer.byteLength(value) <= 2048 && !edgeWhitespace.test(value) && !/[\\"'%\x00-\x1f]/.test(value)
  && !value.startsWith('@') && !value.startsWith('?');

export function validateStructuredRecipe(value) {
  try { if (Buffer.byteLength(JSON.stringify(value)) > 16 * 1024) invalid(); } catch { invalid(); }
  const required = ['schemaVersion', 'executor', 'id', 'title', 'target', 'operations'];
  const allowed = new Set([...required, 'requiredTools', 'toolVersions', 'validation']);
  if (!value || typeof value !== 'object' || Array.isArray(value) || !required.every(k => Object.hasOwn(value, k))
      || !Object.keys(value).every(k => allowed.has(k)) || value.schemaVersion !== 2 || value.executor !== 'appforge-structured-v2'
      || typeof value.id !== 'string' || !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(value.id) || value.id.length > 64
      || typeof value.title !== 'string' || javaBlank.test(value.title) || value.title.length > 128
      || /[\x00-\x1f\x7f-\x9f]/.test(value.title)) invalid();
  const target = value.target;
  if (!keys(target, ['packageName', 'versionCodes', 'originalSignerSha256', 'apkSha256', 'apkStructure'])
      || typeof target.packageName !== 'string' || !/^[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+$/.test(target.packageName)
      || target.packageName.length + '.appforge'.length > 255 || typeof target.originalSignerSha256 !== 'string'
      || !hex.test(target.originalSignerSha256) || typeof target.apkSha256 !== 'string'
      || !hex.test(target.apkSha256) || target.apkStructure !== 'single-apk'
      || !Array.isArray(target.versionCodes) || !target.versionCodes.length || target.versionCodes.length > 32
      || !target.versionCodes.every(v => Number.isSafeInteger(v) && v >= 0)
      || new Set(target.versionCodes).size !== target.versionCodes.length) invalid();
  validateRecipeOperations(value.operations);
  return value;
}

export function validateRecipeOperations(operations) {
  if (!Array.isArray(operations) || !operations.length || operations.length > 8) invalid();
  const seen = new Set();
  for (const op of operations) {
    if (!keys(op, ['type', 'selector', 'from', 'to']) || op.from === op.to) invalid();
    if (op.type === 'boolean-method') {
      if (!keys(op.selector, ['classDescriptor', 'method']) || typeof op.from !== 'boolean' || typeof op.to !== 'boolean') invalid();
      const cls = op.selector.classDescriptor, method = op.selector.method;
      if (typeof cls !== 'string' || cls.length < 3 || cls.length > 4096 || !cls.startsWith('L') || !cls.endsWith(';')
          || cls.slice(1, -1).includes(';') || anyWhitespace.test(cls) || !wellFormed(cls)
          || typeof method !== 'string' || method.length <= 3 || method.length > 4096 || !method.endsWith('()Z')
          || /[<>()]/.test(method.slice(0, -3)) || anyWhitespace.test(method) || !wellFormed(method)) invalid();
    } else if (op.type === 'resource-bool' || op.type === 'resource-string') {
      if (!keys(op.selector, ['name', 'qualifier']) || typeof op.selector.name !== 'string' || op.selector.name.length > 2048
          || !/^[A-Za-z_][A-Za-z0-9_]*$/.test(op.selector.name) || typeof op.selector.qualifier !== 'string'
          || op.selector.qualifier.length > 2048 || !/^values(?:-[A-Za-z0-9_+.-]+)?$/.test(op.selector.qualifier)) invalid();
      if (op.type === 'resource-bool' ? !['true', 'false'].includes(op.from) || !['true', 'false'].includes(op.to)
        : !plainRecipeString(op.from) || !plainRecipeString(op.to)) invalid();
    } else invalid();
    const identity = JSON.stringify([op.type, Object.entries(op.selector).sort(([a], [b]) => a.localeCompare(b))]);
    if (seen.has(identity)) invalid();
    seen.add(identity);
  }
  return operations;
}

export function recipeSelections(value, analysis, source) {
  const recipe = validateStructuredRecipe(value), target = recipe.target;
  if (target.packageName !== source.packageName || target.apkSha256 !== source.sha256
      || !target.versionCodes.includes(source.versionCode)
      || JSON.stringify(source.signers) !== JSON.stringify([target.originalSignerSha256])
      || analysis?.schema !== 1 || analysis.inputSha256 !== source.sha256
      || analysis.manifest?.packageName !== source.packageName || !Array.isArray(analysis.candidates))
    throw Error('APPFORGE_RECIPE_INPUT_CHANGED');
  return recipe.operations.map(op => {
    const rows = analysis.candidates.filter(row => row.kind === op.type
      && Object.entries(op.selector).every(([key, expected]) => row[key] === expected));
    if (rows.length !== 1 || rows[0].supported !== true || rows[0].value !== op.from || !hex.test(rows[0].id ?? ''))
      throw Error('APPFORGE_RECIPE_CANDIDATE_MISMATCH');
    return { candidateId: rows[0].id, after: op.to };
  });
}
