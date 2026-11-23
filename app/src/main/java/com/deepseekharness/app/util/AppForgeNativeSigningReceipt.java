package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** 内部签名 API 的执行事实；不添加并不存在的外部命令或退出码。 */
public final class AppForgeNativeSigningReceipt {
  public static final int LIMIT = 32 * 1024;
  public static final String INVALID = "APPFORGE_NATIVE_SIGNING_RECEIPT_INVALID";
  public static final String OPERATION = "apksig-sign-align-verify";
  public static final String GENERAL_ALIGNMENT = "apksig-library-page-16384";
  public static final String DEFAULT_ALIGNMENT = "apksig-default";
  private static final String COORDINATE = "com.android.tools.build:apksig";
  private static final String APK_SIGNING_SOURCE = "apkSigningSourceSha256";
  private AppForgeNativeSigningReceipt() {}

  public record Binding(UUID task, String inputSha, String planSha, String target, long version,
      String unsignedSha, String alignment) {
    public Map<String, Object> fields() {
      return new TreeMap<>(Map.of("task", task.toString(), "inputSha256", inputSha, "planSha256", planSha,
          "targetPackage", target, "versionCode", version, "unsignedSha256", unsignedSha, "alignmentPolicy", alignment));
    }
    public static Binding read(Map<String, Object> fields) throws IOException {
      if (!fields.keySet().equals(Set.of("task", "inputSha256", "planSha256", "targetPackage", "versionCode", "unsignedSha256", "alignmentPolicy"))) throw invalid();
      UUID task;
      try { task = UUID.fromString(BackupJson.string(fields, "task")); } catch (IllegalArgumentException error) { throw invalid(); }
      String input = BackupJson.string(fields, "inputSha256"), plan = BackupJson.string(fields, "planSha256"),
          target = BackupJson.string(fields, "targetPackage"), unsigned = BackupJson.string(fields, "unsignedSha256"), alignment = BackupJson.string(fields, "alignmentPolicy");
      long version = BackupJson.number(fields, "versionCode");
      if (!task.toString().equals(fields.get("task")) || !hex(input) || !hex(plan) || !hex(unsigned) || !AppForgePackageIdentity.valid(target)
          || version < 0 || version > 9_007_199_254_740_991L || !Set.of(GENERAL_ALIGNMENT, DEFAULT_ALIGNMENT).contains(alignment)) throw invalid();
      return new Binding(task, input, plan, target, version, unsigned, alignment);
    }
  }

  public record Identity(String version, String jarSha, String signingSourceSha, String integritySourceSha,
      String apkSigningSourceSha) {
    public Identity(String version, String jarSha, String signingSourceSha, String integritySourceSha) {
      this(version, jarSha, signingSourceSha, integritySourceSha, null);
    }
    public Map<String, Object> fields() {
      var fields = new TreeMap<String, Object>(Map.of("coordinate", COORDINATE, "version", version, "jarSha256", jarSha,
          "source", "verified-build-dependency", "signingSourceSha256", signingSourceSha, "integritySourceSha256", integritySourceSha));
      if (apkSigningSourceSha != null) fields.put(APK_SIGNING_SOURCE, apkSigningSourceSha);
      return fields;
    }
    public static Identity read(Map<String, Object> fields) throws IOException {
      var keys = new java.util.HashSet<>(Set.of("coordinate", "version", "jarSha256", "source", "signingSourceSha256", "integritySourceSha256"));
      if (fields.containsKey(APK_SIGNING_SOURCE)) keys.add(APK_SIGNING_SOURCE);
      if (!fields.keySet().equals(keys)
          || !COORDINATE.equals(fields.get("coordinate")) || !"verified-build-dependency".equals(fields.get("source"))) throw invalid();
      var result = new Identity(BackupJson.string(fields, "version"), BackupJson.string(fields, "jarSha256"),
          BackupJson.string(fields, "signingSourceSha256"), BackupJson.string(fields, "integritySourceSha256"),
          fields.containsKey(APK_SIGNING_SOURCE) ? BackupJson.string(fields, APK_SIGNING_SOURCE) : null);
      if (!result.version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}") || !hex(result.jarSha) || !hex(result.signingSourceSha)
          || !hex(result.integritySourceSha) || result.apkSigningSourceSha != null && !hex(result.apkSigningSourceSha)) throw invalid();
      return result;
    }
  }

  public static Map<String, Object> started(Binding binding, Identity identity, long time) throws IOException {
    Binding.read(binding.fields()); Identity.read(identity.fields()); if (time < 0 || time > 9_007_199_254_740_991L) throw invalid();
    return new TreeMap<>(Map.of("schema", 1, "operation", OPERATION, "binding", binding.fields(), "dependency", identity.fields(),
        "startedMs", time, "state", "UNFINISHED"));
  }
  public static Map<String, Object> succeeded(Map<String, Object> start, long finished, long duration, String output, String signer) throws IOException {
    var result = new TreeMap<>(start);
    result.putAll(Map.of("state", "SUCCEEDED", "finishedMs", finished, "durationMs", duration,
        "outputSha256", output, "signerSha256", signer, "verifiedStoredEntryAlignmentBytes", 4));
    return project(BackupJson.write(result, LIMIT), Binding.read(object(start.get("binding"))), null, null);
  }
  public static Map<String, Object> failed(Map<String, Object> start, long finished, long duration, String error) throws IOException {
    var result = new TreeMap<>(start);
    result.putAll(Map.of("state", "FAILED", "finishedMs", finished, "durationMs", duration, "errorCode", error));
    return project(BackupJson.write(result, LIMIT), Binding.read(object(start.get("binding"))), null, null);
  }

  public static Map<String, Object> project(byte[] bytes, Binding expected, String output, String signer) throws IOException {
    var value = BackupJson.read(bytes, LIMIT);
    String state = BackupJson.string(value, "state");
    var keys = new java.util.HashSet<>(Set.of("schema", "operation", "binding", "dependency", "startedMs", "state"));
    if (!state.equals("UNFINISHED")) keys.addAll(Set.of("finishedMs", "durationMs"));
    if (state.equals("SUCCEEDED")) keys.addAll(Set.of("outputSha256", "signerSha256", "verifiedStoredEntryAlignmentBytes"));
    else if (state.equals("FAILED")) keys.add("errorCode"); else if (!state.equals("UNFINISHED")) throw invalid();
    if (!keys.equals(value.keySet()) || BackupJson.number(value, "schema") != 1 || !OPERATION.equals(value.get("operation"))
        || !Binding.read(expected.fields()).equals(Binding.read(object(value.get("binding"))))) throw invalid();
    Identity.read(object(value.get("dependency"))); number(value, "startedMs");
    if (!state.equals("UNFINISHED")) { number(value, "finishedMs"); number(value, "durationMs"); }
    if (state.equals("SUCCEEDED")) {
      if (!hex(BackupJson.string(value, "outputSha256")) || !hex(BackupJson.string(value, "signerSha256"))
          || BackupJson.number(value, "verifiedStoredEntryAlignmentBytes") != 4
          || output != null && !output.equals(value.get("outputSha256")) || signer != null && !signer.equals(value.get("signerSha256"))) throw invalid();
    } else if (state.equals("FAILED") && !BackupJson.string(value, "errorCode").matches("APPFORGE_[A-Z0-9_]{1,80}")) throw invalid();
    if ((output != null || signer != null) && !state.equals("SUCCEEDED")) throw invalid();
    return new TreeMap<>(value);
  }
  private static void number(Map<String, Object> value, String key) throws IOException {
    long number = BackupJson.number(value, key); if (number < 0 || number > 9_007_199_254_740_991L) throw invalid();
  }
  public static boolean hex(String value) { return value != null && value.matches("[a-f0-9]{64}"); }
  @SuppressWarnings("unchecked") public static Map<String, Object> object(Object value) throws IOException {
    if (!(value instanceof Map<?, ?>)) throw invalid(); return (Map<String, Object>) value;
  }
  private static IOException invalid() { return new IOException(INVALID); }
}
