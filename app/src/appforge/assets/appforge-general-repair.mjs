import { createHash } from 'node:crypto';

const failureCode = 'APPFORGE_GENERAL_BUILD_REBUILD_FAILED';
const hex = /^[a-f0-9]{64}$/;
const invalid = () => { throw Error('APPFORGE_GENERAL_REPLAN_INVALID'); };
const sha = bytes => createHash('sha256').update(bytes).digest('hex');

export function buildRepairContext(metadata, fromRecipe) {
  if (Object.hasOwn(metadata, 'buildReplanAllowed') && typeof metadata.buildReplanAllowed !== 'boolean') invalid();
  if (fromRecipe && metadata.buildReplanAllowed === true) invalid();
  const repair = metadata.repair;
  if (repair === undefined) return undefined;
  if (metadata.buildReplanAllowed !== true || fromRecipe || !repair
      || Object.keys(repair).sort().join(',') !== 'failureCode,previousPlanSha256,previousTask'
      || repair.failureCode !== failureCode || !hex.test(repair.previousPlanSha256 ?? '')
      || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(repair.previousTask ?? '')) invalid();
  return repair;
}

/** 只加上已批准的选择和固定错误码；父任务身份、路径、诊断正文留在本机。 */
export function repairModelPayload(data, previousBytes, repair, metadata, analysisSha) {
  if (previousBytes.length > 128 * 1024 || sha(previousBytes) !== repair.previousPlanSha256) invalid();
  const previous = JSON.parse(previousBytes);
  if (previous.schema !== 2 || previous.recipe !== 'appforge-structured-v2' || previous.planner !== 'deepseek'
      || previous.inputSha !== metadata.inputSha || previous.sourcePackage !== metadata.sourcePackage
      || previous.targetPackage !== metadata.targetPackage || previous.versionCode !== metadata.versionCode
      || previous.analysisSha !== analysisSha || !Array.isArray(previous.selections)
      || previous.selections.length < 1 || previous.selections.length > 8) invalid();
  const candidates = new Map(data.analysis.candidates.map(row => [row.id, row]));
  const seen = new Set();
  for (const change of previous.selections) {
    if (!change || Object.keys(change).sort().join(',') !== 'after,candidateId'
        || !hex.test(change.candidateId ?? '') || seen.has(change.candidateId) || !candidates.has(change.candidateId)
        || typeof change.after !== typeof candidates.get(change.candidateId).value
        || typeof change.after === 'string' && Buffer.byteLength(change.after) > 2048) invalid();
    seen.add(change.candidateId);
  }
  return { ...data, repair: { failureCode, previousChanges: previous.selections } };
}
