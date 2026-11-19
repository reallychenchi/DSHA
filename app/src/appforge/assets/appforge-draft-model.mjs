import { runModelTurn } from './appforge-model-turn.mjs';
import { validateRecipeOperations } from './appforge-general-recipe.mjs';

const privateText = /(?:\/(?:data|root|home|Users|storage|sdcard)\/|[A-Z]:\\|\b(?:Bearer|Cookie|Authorization)\s*[: ]|sk-[A-Za-z0-9_-]{8,}|```)/i;
const INPUT_ERROR = 'APPFORGE_DRAFT_MODEL_INPUT';
const INVALID = 'APPFORGE_DRAFT_MODEL_INVALID';
const keys = (value, expected) => value && typeof value === 'object' && !Array.isArray(value)
  && Object.keys(value).length === expected.length && expected.every(key => Object.hasOwn(value, key));

// 固定事实白名单；调用者的笔记和原始任务日志不能进入提示。
export function validDraftFacts(facts) {
  if (facts?.schemaVersion === 2) return validStructuredFacts(facts);
  if (!keys(facts, ['sourcePackage', 'versionCodes', 'resource', 'before', 'after', 'recipeToolVersions', 'validation'])
      || facts.sourcePackage !== 'cn.appforge.sprint1.adfixture'
      || JSON.stringify(facts.versionCodes) !== '[1]') return false;
  const label = facts.resource === 'android:label';
  if (label ? facts.before !== 'AppForge Ad Fixture' || facts.after !== 'AppForge Renamed Fixture'
    : facts.resource !== 'fixture_ad_enabled' || facts.before !== true || facts.after !== false) return false;
  const tools = facts.recipeToolVersions;
  if (!keys(tools, ['jadx', 'apktool', 'aapt2'])
      || !Object.values(tools).every(value => typeof value === 'string' && /^[a-z0-9 ._-]{1,64}$/i.test(value)))
    return false;
  const v = facts.validation;
  const effect = label ? 'labelVerified' : 'adGoneVerified';
  if (!v || typeof v !== 'object') return false;
  const fields = ['buildSigned', 'testedDevices', effect, ...(Object.hasOwn(v, 'manualObservation') ? ['manualObservation'] : [])];
  if (!keys(v, fields) || v.buildSigned !== true || ![0, 1].includes(v.testedDevices)
      || typeof v[effect] !== 'boolean') return false;
  if (!Object.hasOwn(v, 'manualObservation')) return v.testedDevices === 0 && !v[effect];
  return v.testedDevices === 1 && ['START_FAILED', 'STARTED', 'EFFECT_PASSED', 'EFFECT_FAILED'].includes(v.manualObservation)
    && v[effect] === (v.manualObservation === 'EFFECT_PASSED');
}

function validStructuredFacts(facts) {
  if (!keys(facts, ['schemaVersion', 'sourcePackage', 'versionCodes', 'operations', 'recipeToolVersions', 'validation'])
      || typeof facts.sourcePackage !== 'string' || !/^[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+$/.test(facts.sourcePackage)
      || facts.sourcePackage.length + '.appforge'.length > 255 || !Array.isArray(facts.versionCodes)
      || !facts.versionCodes.length || facts.versionCodes.length > 32
      || !facts.versionCodes.every(code => Number.isSafeInteger(code) && code >= 0)
      || new Set(facts.versionCodes).size !== facts.versionCodes.length || privateText.test(JSON.stringify(facts))) return false;
  try { validateRecipeOperations(facts.operations); } catch { return false; }
  const tools = facts.recipeToolVersions, v = facts.validation;
  if (!keys(tools, ['jadx', 'apktool', 'aapt2'])
      || !Object.values(tools).every(value => typeof value === 'string' && /^[a-z0-9 ._-]{1,64}$/i.test(value))
      || !v || typeof v !== 'object') return false;
  const fields = ['buildSigned', 'testedDevices', 'effectVerified', ...(Object.hasOwn(v, 'manualObservation') ? ['manualObservation'] : [])];
  if (!keys(v, fields) || v.buildSigned !== true || ![0, 1].includes(v.testedDevices) || typeof v.effectVerified !== 'boolean') return false;
  if (!Object.hasOwn(v, 'manualObservation')) return v.testedDevices === 0 && !v.effectVerified;
  return v.testedDevices === 1 && ['START_FAILED', 'STARTED', 'EFFECT_PASSED', 'EFFECT_FAILED'].includes(v.manualObservation)
    && v.effectVerified === (v.manualObservation === 'EFFECT_PASSED');
}

export async function proposeDraftNotes(load, { facts, ...options }) {
  if (!validDraftFacts(facts)) throw Error(INPUT_ERROR);
  const prompt = [
    'Write reusable Chinese Skill documentation for the verified, authorized APK workflow below.',
    'Return exactly one JSON object with two string fields: {"title":"short Recipe title","notes":"workflow documentation"}.',
    'Keep title within 128 UTF-16 units and notes concise, around 150–250 Chinese characters, within 3000 UTF-8 bytes. Do not call tools.',
    'Explain scope, preconditions, analysis, explicit plan approval, rebuilding, signing, Android installation confirmation,',
    'keeping the original app, validation steps and limitations. Do not add patch operations, commands or code blocks.',
    'recipeToolVersions are the Recipe version requirements, not independent historical execution receipts.',
    'Only claim the verification levels present in validation. Unverified installation/effect stays unverified.',
    'Do not include private paths, credentials, account data or assertions about arbitrary apps or versions.',
    'This response supplies draft documentation only. Recipe identity, operations and verification facts remain host controlled.',
    'Facts: ' + JSON.stringify(facts),
  ].join('\n');
  // 远端预算包含 SDK 默认推理；文档提炼留足推理余量，实际返回正文仍严格限长。
  const { answer, toolResults } = await runModelTurn(load, { ...options, prompt, maxTokens: 4096 });
  if (toolResults.length || Buffer.byteLength(answer) > 8192) throw Error(INVALID);
  let result;
  try { result = JSON.parse(answer); } catch { throw Error(INVALID); }
  if (!keys(result, ['title', 'notes']) || typeof result.title !== 'string' || typeof result.notes !== 'string')
    throw Error(INVALID);
  const title = result.title.trim(), notes = result.notes.trim();
  if (!title || title.length > 128 || !notes || Buffer.byteLength(notes) > 3000
      || /[\x00-\x1f\x7f]/.test(title) || /[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]/.test(notes)
      || privateText.test(title) || privateText.test(notes)) throw Error(INVALID);
  return { title, notes };
}
