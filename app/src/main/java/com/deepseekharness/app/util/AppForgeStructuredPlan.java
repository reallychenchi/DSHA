package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 结构化计划的宿主合同；审批摘要覆盖原始字节，身份来自原生 APK 快照。 */
public record AppForgeStructuredPlan(String sourcePackage, String targetPackage, long versionCode,
    String inputSha, String skillSha, String payloadSha, String analysisSha, String digest,
    int replansUsed, List<Change> changes, Provenance provenance, AppForgeBuildReplan.Context repair) {
  public static final String RECIPE = "appforge-structured-v2";
  public static final String SKILL = "apk-ad-removal";
  public static final int LIMIT = 128 * 1024;
  private static final String INVALID = "APPFORGE_HARNESS_APPROVAL_MISMATCH";
  public record Change(String candidateId, String kind, String subject, Object before, Object after) {}
  public record Provenance(String planner, String skillName, String archiveSha, String recipeSha) {
    public boolean fromRecipe() { return planner.equals("recipe"); }
    public static Provenance model() { return new Provenance("deepseek", SKILL, "", ""); }
  }

  public AppForgeStructuredPlan(String sourcePackage, String targetPackage, long versionCode,
      String inputSha, String skillSha, String payloadSha, String analysisSha, String digest,
      int replansUsed, List<Change> changes) {
    this(sourcePackage, targetPackage, versionCode, inputSha, skillSha, payloadSha, analysisSha, digest,
        replansUsed, changes, Provenance.model(), null);
  }

  public AppForgeStructuredPlan(String sourcePackage, String targetPackage, long versionCode,
      String inputSha, String skillSha, String payloadSha, String analysisSha, String digest,
      int replansUsed, List<Change> changes, Provenance provenance) {
    this(sourcePackage, targetPackage, versionCode, inputSha, skillSha, payloadSha, analysisSha, digest,
        replansUsed, changes, provenance, null);
  }

  public static AppForgeStructuredPlan read(byte[] bytes, Map<String, ?> snapshot) throws IOException {
    var plan = BackupJson.read(bytes, LIMIT);
    String source = BackupJson.string(snapshot, "packageName");
    String target = AppForgePackageIdentity.coexist(source);
    long version = BackupJson.number(snapshot, "versionCode");
    String input = BackupJson.string(snapshot, "sha256");
    var provenance = provenance(plan);
    AppForgeBuildReplan.Context repair = null;
    if (plan.containsKey("repair")) {
      if (provenance.fromRecipe() || !(plan.get("repair") instanceof Map<?, ?> raw)) throw new IOException(INVALID);
      @SuppressWarnings("unchecked") var fields = (Map<String, ?>) raw;
      repair = AppForgeBuildReplan.Context.read(fields);
    }
    if (BackupJson.number(plan, "schema") != 2 || !RECIPE.equals(plan.get("recipe"))
        || !source.equals(plan.get("sourcePackage")) || !target.equals(plan.get("targetPackage"))
        || !validSha(input) || version < 0 || version > 9_007_199_254_740_991L
        || version != BackupJson.number(plan, "versionCode") || !input.equals(plan.get("inputSha")))
      throw new IOException(INVALID);
    String skillSha = sha(plan, "skillSha"), payloadSha = sha(plan, "payloadSha"), analysisSha = sha(plan, "analysisSha");
    long used = BackupJson.number(plan, "replansUsed");
    if (used < 0 || used > 2 || provenance.fromRecipe() && used != 0
        || !(plan.get("patch") instanceof Map<?, ?> rawPatch)) throw new IOException(INVALID);
    @SuppressWarnings("unchecked") var patch = (Map<String, ?>) rawPatch;
    if (BackupJson.number(patch, "schema") != 2 || !input.equals(patch.get("inputSha256"))
        || !source.equals(patch.get("sourcePackage")) || !analysisSha.equals(patch.get("analysisSha256"))
        || !(patch.get("identity") instanceof Map<?, ?> identity)
        || !source.equals(identity.get("sourcePackage")) || !target.equals(identity.get("targetPackage"))
        || !(identity.get("manifestSha256") instanceof String manifestSha) || !validSha(manifestSha)
        || !(patch.get("changes") instanceof List<?> rows) || rows.isEmpty() || rows.size() > 8
        || !(plan.get("selections") instanceof List<?> selections) || rows.size() != selections.size())
      throw new IOException(INVALID);
    var result = new ArrayList<Change>();
    var ids = new java.util.HashSet<String>();
    for (int i = 0; i < rows.size(); i++) {
      if (!(rows.get(i) instanceof Map<?, ?> raw) || !(selections.get(i) instanceof Map<?, ?> selected))
        throw new IOException(INVALID);
      @SuppressWarnings("unchecked") var row = (Map<String, ?>) raw;
      String id = sha(row, "candidateId");
      if (!ids.add(id) || !id.equals(selected.get("candidateId"))
          || !Objects.equals(row.get("after"), selected.get("after"))
          || selected.size() != 2 || !(row.get("precondition") instanceof Map<?, ?> facts)
          || !Objects.equals(row.get("before"), facts.get("value")) || !Boolean.TRUE.equals(facts.get("supported")))
        throw new IOException(INVALID);
      if (!(facts.get("fileSha256") instanceof String fileSha) || !validSha(fileSha)) throw new IOException(INVALID);
      Object before = row.get("before"), after = row.get("after");
      String kind = facts.get("kind") instanceof String value ? value : "";
      String subject;
      switch (kind) {
        case "boolean-method" -> {
          if (!(before instanceof Boolean) || !(after instanceof Boolean)
              || !(facts.get("methodSha256") instanceof String methodSha) || !validSha(methodSha)
              || !(facts.get("classDescriptor") instanceof String cls)
              || !(facts.get("method") instanceof String method)) throw new IOException(INVALID);
          subject = cls + "→" + method;
        }
        case "resource-bool", "resource-string" -> {
          if (!(before instanceof String) || !(after instanceof String)
              || !(facts.get("name") instanceof String name) || !(facts.get("qualifier") instanceof String qualifier))
            throw new IOException(INVALID);
          if (kind.equals("resource-bool") && !(after.equals("true") || after.equals("false"))) throw new IOException(INVALID);
          subject = qualifier + " / " + name;
        }
        default -> throw new IOException(INVALID);
      }
      if (Objects.equals(before, after) || subject.length() > 4096
          || before.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 2048
          || after.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 2048)
        throw new IOException(INVALID);
      result.add(new Change(id, kind, subject, before, after));
    }
    return new AppForgeStructuredPlan(source, target, version, input, skillSha, payloadSha, analysisSha,
        AppForgeFixturePatch.digest(bytes), (int) used, List.copyOf(result), provenance, repair);
  }

  private static Provenance provenance(Map<String, ?> plan) throws IOException {
    String planner = BackupJson.string(plan, "planner"), skill = BackupJson.string(plan, "skill");
    if (planner.equals("deepseek") && skill.equals(SKILL) && !plan.containsKey("archiveSha") && !plan.containsKey("recipeSha"))
      return Provenance.model();
    if (!planner.equals("recipe") || !skill.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || skill.length() > 64)
      throw new IOException(INVALID);
    return new Provenance(planner, skill, sha(plan, "archiveSha"), sha(plan, "recipeSha"));
  }

  private static String sha(Map<String, ?> fields, String key) throws IOException {
    String value = BackupJson.string(fields, key);
    if (!validSha(value)) throw new IOException(INVALID);
    return value;
  }
  private static boolean validSha(String value) { return value.matches("[a-f0-9]{64}"); }
}
