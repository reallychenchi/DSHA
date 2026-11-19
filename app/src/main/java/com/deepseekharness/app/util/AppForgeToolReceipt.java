package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** guest 回执只投影有来源绑定的字段；开始记录不等于进程已成功结束。 */
public final class AppForgeToolReceipt {
  public static final int LIMIT = 512 * 1024;
  public static final int MAX_CALLS = 128;
  public static final String INVALID = "APPFORGE_TOOL_RECEIPT_INVALID";
  private static final Set<String> PHASES = Set.of("analyze", "scan", "plan", "build");
  private static final Set<String> TOOLS = Set.of("apktool", "jadx", "aapt2", "python3");
  private static final Set<String> OUTCOMES = Set.of("UNFINISHED", "SUCCEEDED", "FAILED", "SPAWN_FAILED", "TIMED_OUT", "CANCELLED", "OUTPUT_LIMIT");
  private static final Set<String> BASE = Set.of("sequence", "tool", "inputSha256", "executableSha256", "artifactSha256",
      "argvSha256", "argumentCount", "startedMs", "outcome", "inputFiles", "inputDirectories");
  private static final Set<String> OPTIONAL = Set.of("finishedMs", "durationMs", "stdoutSha256", "stderrSha256", "exitCode", "signal", "errorCode",
      "warningCode", "version", "versionSource");

  private AppForgeToolReceipt() {}
  public record Binding(UUID run, String phase, String inputSha, String runnerSha, String identitiesSha,
      String toolchainSha, Map<String, String> pythonArtifacts) {
    public Binding { pythonArtifacts = Map.copyOf(pythonArtifacts); }
    public Map<String, Object> fields() {
      return new TreeMap<>(Map.of("run", run.toString(), "phase", phase, "inputSha256", inputSha,
          "runnerSha256", runnerSha, "toolIdentitiesSha256", identitiesSha, "toolchainSha256", toolchainSha,
          "pythonArtifacts", new TreeMap<>(pythonArtifacts)));
    }
    public static Binding read(Map<String, Object> fields) throws IOException {
      if (!fields.keySet().equals(Set.of("run", "phase", "inputSha256", "runnerSha256", "toolIdentitiesSha256", "toolchainSha256", "pythonArtifacts"))) throw invalid();
      UUID run;
      try { run = UUID.fromString(BackupJson.string(fields, "run")); } catch (IllegalArgumentException error) { throw invalid(); }
      if (!run.toString().equals(fields.get("run"))) throw invalid();
      var scripts = new TreeMap<String, String>();
      for (var entry : object(fields.get("pythonArtifacts")).entrySet()) {
        if (!entry.getKey().matches("appforge_apk_(?:analysis|patch)\\.py") || !(entry.getValue() instanceof String sha) || !hex(sha)) throw invalid();
        scripts.put(entry.getKey(), sha);
      }
      var result = new Binding(run, BackupJson.string(fields, "phase"), BackupJson.string(fields, "inputSha256"),
          BackupJson.string(fields, "runnerSha256"), BackupJson.string(fields, "toolIdentitiesSha256"), BackupJson.string(fields, "toolchainSha256"), scripts);
      if (!PHASES.contains(result.phase) || !hex(result.inputSha) || !hex(result.runnerSha) || !hex(result.identitiesSha) || !hex(result.toolchainSha)) throw invalid();
      return result;
    }
  }

  public static Map<String, Object> project(byte[] bytes, Binding binding, byte[] identityBytes) throws IOException {
    Binding.read(binding.fields());
    if (!binding.identitiesSha.equals(AppForgeFixturePatch.digest(identityBytes))) throw invalid();
    var identities = identities(identityBytes, binding.toolchainSha);
    var json = BackupJson.read(bytes, LIMIT);
    if (!json.keySet().equals(Set.of("schema", "run", "phase", "inputSha256", "runnerSha256", "toolIdentitiesSha256", "toolchainSha256", "closed", "executions"))
        || BackupJson.number(json, "schema") != 1 || !binding.run.toString().equals(json.get("run")) || !binding.phase.equals(json.get("phase"))
        || !binding.inputSha.equals(json.get("inputSha256")) || !binding.runnerSha.equals(json.get("runnerSha256"))
        || !binding.identitiesSha.equals(json.get("toolIdentitiesSha256")) || !binding.toolchainSha.equals(json.get("toolchainSha256"))
        || !(json.get("closed") instanceof Boolean closed) || !(json.get("executions") instanceof List<?> values) || values.size() > MAX_CALLS) throw invalid();
    var executions = new ArrayList<Map<String, Object>>();
    for (Object value : values) executions.add(execution(object(value), executions.size() + 1, binding, identities));
    if (closed && executions.stream().anyMatch(row -> "UNFINISHED".equals(row.get("outcome")))) throw invalid();
    var result = new TreeMap<>(json);
    result.put("executions", executions);
    return result;
  }

  public static Map<String, Object> identities(byte[] bytes, String toolchainSha) throws IOException {
    var root = BackupJson.read(bytes, 16 * 1024);
    if (!root.keySet().equals(Set.of("schema", "toolchainSha256", "tools")) || BackupJson.number(root, "schema") != 1
        || !toolchainSha.equals(root.get("toolchainSha256")) || !hex(toolchainSha)) throw invalid();
    var tools = object(root.get("tools"));
    if (!tools.keySet().equals(Set.of("java", "apktool", "jadx", "aapt2"))) throw invalid();
    var paths = Map.of("java", "jre/bin/java", "apktool", "lib/apktool.jar", "jadx", "lib/jadx.jar", "aapt2", "bin/aapt2");
    for (var entry : tools.entrySet()) {
      var tool = object(entry.getValue());
      if (!tool.keySet().equals(Set.of("file", "sha256", "version", "upstreamSha256", "versionSource"))
          || !paths.get(entry.getKey()).equals(tool.get("file")) || !hex(BackupJson.string(tool, "sha256"))
          || !hex(BackupJson.string(tool, "upstreamSha256")) || !BackupJson.string(tool, "version").matches("[A-Za-z0-9_.+-]{1,64}")
          || !"verified-release-asset".equals(tool.get("versionSource"))) throw invalid();
    }
    return tools;
  }

  private static Map<String, Object> execution(Map<String, Object> row, int sequence, Binding binding,
      Map<String, Object> identities) throws IOException {
    if (!row.keySet().containsAll(BASE) || row.keySet().stream().anyMatch(key -> !BASE.contains(key) && !OPTIONAL.contains(key))
        || number(row, "sequence", 1, MAX_CALLS) != sequence || !binding.inputSha.equals(row.get("inputSha256"))) throw invalid();
    String tool = BackupJson.string(row, "tool"), outcome = BackupJson.string(row, "outcome");
    if (!TOOLS.contains(tool) || !OUTCOMES.contains(outcome)) throw invalid();
    for (String key : List.of("executableSha256", "artifactSha256", "argvSha256")) if (!hex(BackupJson.string(row, key))) throw invalid();
    number(row, "argumentCount", 0, 128); number(row, "startedMs", 0, 9_007_199_254_740_991L);
    if (tool.equals("python3")) {
      if (!binding.pythonArtifacts.containsValue(row.get("artifactSha256"))) throw invalid();
      if (row.containsKey("version") ? !BackupJson.string(row, "version").matches("[0-9]+\\.[0-9]+\\.[0-9]+")
          || !"running-interpreter".equals(row.get("versionSource")) || row.containsKey("warningCode")
          : row.containsKey("versionSource") || !outcome.equals("UNFINISHED") && !"APPFORGE_TOOL_VERSION_UNAVAILABLE".equals(row.get("warningCode"))) throw invalid();
    } else {
      var identity = object(identities.get(tool));
      String executable = BackupJson.string(object(identities.get(tool.equals("aapt2") ? "aapt2" : "java")), "sha256");
      if (!identity.get("sha256").equals(row.get("artifactSha256")) || !executable.equals(row.get("executableSha256"))
          || !identity.get("version").equals(row.get("version")) || !identity.get("versionSource").equals(row.get("versionSource"))
          || row.containsKey("warningCode")) throw invalid();
    }
    if (row.containsKey("warningCode") && !"APPFORGE_TOOL_VERSION_UNAVAILABLE".equals(row.get("warningCode"))) throw invalid();
    boolean unfinished = outcome.equals("UNFINISHED");
    for (String key : List.of("finishedMs", "durationMs", "stdoutSha256", "stderrSha256")) if (row.containsKey(key) == unfinished) throw invalid();
    if (unfinished) {
      if (row.containsKey("exitCode") || row.containsKey("signal") || row.containsKey("errorCode") || row.containsKey("warningCode")) throw invalid();
    } else {
      number(row, "finishedMs", 0, 9_007_199_254_740_991L); number(row, "durationMs", 0, 9_007_199_254_740_991L);
      if (!hex(BackupJson.string(row, "stdoutSha256")) || !hex(BackupJson.string(row, "stderrSha256"))) throw invalid();
      if (row.containsKey("exitCode")) number(row, "exitCode", 0, 255);
      if (row.containsKey("signal") && !BackupJson.string(row, "signal").matches("SIG[A-Z0-9]{1,12}")) throw invalid();
      if (outcome.equals("SUCCEEDED") ? !Long.valueOf(0).equals(row.get("exitCode")) || row.containsKey("signal") || row.containsKey("errorCode")
          : Long.valueOf(0).equals(row.get("exitCode")) || !BackupJson.string(row, "errorCode").matches("[A-Z][A-Z0-9_]{0,63}")) throw invalid();
    }
    if (!(row.get("inputFiles") instanceof List<?> inputs) || inputs.size() > 32 || !(row.get("inputDirectories") instanceof List<?> directories) || directories.size() > 32) throw invalid();
    var names = new HashSet<String>();
    for (Object value : inputs) {
      var file = object(value); String name = BackupJson.string(file, "file");
      if (!file.keySet().equals(Set.of("file", "sha256", "bytes")) || !names.add(name)
          || !name.matches("(?:input\\.apk|rebuilt\\.apk|analysis\\.json|plan\\.json|patch-plan\\.json|approved-selections\\.json|selections-[0-2]\\.json|appforge_apk_(?:analysis|patch)\\.py)")
          || !hex(BackupJson.string(file, "sha256"))) throw invalid();
      number(file, "bytes", 0, 64 * 1024 * 1024);
      if (name.equals("input.apk") && !binding.inputSha.equals(file.get("sha256"))) throw invalid();
    }
    for (Object value : directories) if (!(value instanceof String name) || !names.add(name)
        || !name.matches("(?:(?:analysis|build)/(?:framework|decoded|jadx)|framework|decoded|jadx|patched|output-decoded|output-jadx)")) throw invalid();
    return new TreeMap<>(row);
  }

  private static long number(Map<String, Object> row, String name, long minimum, long maximum) throws IOException {
    long value = BackupJson.number(row, name); if (value < minimum || value > maximum) throw invalid(); return value;
  }
  private static boolean hex(String value) { return value != null && value.matches("[a-f0-9]{64}"); }
  @SuppressWarnings("unchecked") public static Map<String, Object> object(Object value) throws IOException {
    if (!(value instanceof Map<?, ?>)) throw invalid(); return (Map<String, Object>) value;
  }
  private static IOException invalid() { return new IOException(INVALID); }
}
