package com.deepseekharness.app.appforge;

import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeText;
import com.deepseekharness.app.util.AppForgeStructuredRecipe;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 保留 Recipe v1 合同，并在显式 v2 分支匹配可移植的结构化操作。 */
public record AppForgeRecipe(String id, String title, String packageName, List<Long> versions,
    String signer, String apkSha, String operation, AppForgeStructuredRecipe structured) {
  public AppForgeRecipe(String id, String title, String packageName, List<Long> versions,
      String signer, String apkSha, String operation) {
    this(id, title, packageName, versions, signer, apkSha, operation, null);
  }
  static final String AD_FLAG = "fixture-ad-flag-off";
  static final String LABEL = "fixture-app-label";
  static final int MAX_BYTES = 16 * 1024;

  public enum Match { EXACT, VERSION_REVIEW, SIGNER_MISMATCH, INPUT_MISMATCH, VERSION_UNSUPPORTED, UNSUPPORTED }

  static AppForgeRecipe parse(byte[] bytes) throws IOException {
    var json = BackupJson.read(bytes, MAX_BYTES);
    if (Long.valueOf(2).equals(json.get("schemaVersion"))) {
      var recipe = AppForgeStructuredRecipe.read(bytes);
      return new AppForgeRecipe(recipe.id(), recipe.title(), recipe.packageName(), recipe.versions(),
          recipe.signer(), recipe.apkSha(), AppForgeStructuredRecipe.EXECUTOR, recipe);
    }
    if (!Long.valueOf(1).equals(json.get("schemaVersion"))) throw invalid();
    var target = object(json.get("target"));
    String id = BackupJson.string(json, "id"), title = BackupJson.string(json, "title");
    String pkg = BackupJson.string(target, "packageName");
    String signer = BackupJson.string(target, "originalSignerSha256");
    String apkSha = BackupJson.string(target, "apkSha256");
    if (!id.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || id.length() > 64 || AppForgeText.isBlank(title)
        || title.length() > 128 || !pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")
        || !signer.matches("[a-f0-9]{64}") || !apkSha.matches("[a-f0-9]{64}")
        || !"single-apk".equals(target.get("apkStructure"))) throw invalid();
    if (!(target.get("versionCodes") instanceof List<?> codes) || codes.isEmpty() || codes.size() > 32
        || !(json.get("operations") instanceof List<?> ops) || ops.size() != 1) throw invalid();
    List<Long> versions = new ArrayList<>();
    for (Object code : codes) {
      if (!(code instanceof Long number) || number <= 0) throw invalid();
      versions.add(number);
    }
    var op = object(ops.get(0));
    String type = BackupJson.string(op, "type");
    var change = change(type);
    if (change != null && (!op.keySet().equals(java.util.Set.of("type", "resource", "from", "to"))
        || !change.resource.equals(op.get("resource"))
        || !change.before.equals(op.get("from")) || !change.after.equals(op.get("to")))) throw invalid();
    return new AppForgeRecipe(id, title, pkg, List.copyOf(versions), signer, apkSha, type);
  }

  Match match(String installedPackage, long version, List<String> signers, String digest) {
    if (structured != null) {
      if (!packageName.equals(installedPackage)) return Match.UNSUPPORTED;
      if (!signers.equals(List.of(signer))) return Match.SIGNER_MISMATCH;
      if (!versions.contains(version)) return Match.VERSION_REVIEW;
      return apkSha.equals(digest) ? Match.EXACT : Match.INPUT_MISMATCH;
    }
    if (!packageName.equals(installedPackage) || change() == null
        || !AppForgeHarnessJob.SOURCE.equals(installedPackage)) return Match.UNSUPPORTED;
    if (!signers.equals(List.of(signer))) return Match.SIGNER_MISMATCH;
    if (version != AppForgeHarnessJob.FIXTURE_VERSION) return Match.VERSION_UNSUPPORTED;
    if (!versions.contains(version)) return Match.VERSION_REVIEW;
    return apkSha.equals(digest) ? Match.EXACT : Match.INPUT_MISMATCH;
  }

  public AppForgeHarnessJob.Change change() {
    return change(operation);
  }

  private static AppForgeHarnessJob.Change change(String operation) {
    return switch (operation) {
      case AD_FLAG -> AppForgeHarnessJob.Change.AD;
      case LABEL -> AppForgeHarnessJob.Change.LABEL;
      default -> null;
    };
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> object(Object value) throws IOException {
    if (!(value instanceof Map<?, ?>)) throw invalid();
    return (Map<String, Object>) value;
  }

  private static IOException invalid() {
    return new IOException("APPFORGE_RECIPE_FORMAT");
  }
}
