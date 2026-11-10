package com.deepseekharness.app.appforge;

import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeText;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Recipe v1 兼容性与当前执行器支持的操作。 */
public record AppForgeRecipe(String id, String title, String packageName, List<Long> versions,
    String signer, String apkSha, String operation) {
  static final String AD_FLAG = "fixture-ad-flag-off";
  private static final long FIXTURE_VERSION = 1;
  static final int MAX_BYTES = 16 * 1024;

  public enum Match { EXACT, VERSION_REVIEW, SIGNER_MISMATCH, INPUT_MISMATCH, UNSUPPORTED }

  static AppForgeRecipe parse(byte[] bytes) throws IOException {
    var json = BackupJson.read(bytes, MAX_BYTES);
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
    if (AD_FLAG.equals(type) && (!op.keySet().equals(java.util.Set.of("type", "resource", "from", "to"))
        || !"fixture_ad_enabled".equals(op.get("resource"))
        || !Boolean.TRUE.equals(op.get("from")) || !Boolean.FALSE.equals(op.get("to")))) throw invalid();
    return new AppForgeRecipe(id, title, pkg, List.copyOf(versions), signer, apkSha, type);
  }

  Match match(String installedPackage, long version, List<String> signers, String digest) {
    if (!packageName.equals(installedPackage) || !AD_FLAG.equals(operation)
        || !AppForgeHarnessJob.SOURCE.equals(installedPackage)) return Match.UNSUPPORTED;
    if (!signers.equals(List.of(signer))) return Match.SIGNER_MISMATCH;
    if (version != FIXTURE_VERSION || !versions.contains(version)) return Match.VERSION_REVIEW;
    return apkSha.equals(digest) ? Match.EXACT : Match.INPUT_MISMATCH;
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
