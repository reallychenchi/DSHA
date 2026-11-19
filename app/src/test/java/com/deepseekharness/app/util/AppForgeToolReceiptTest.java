package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.Test;

public class AppForgeToolReceiptTest {
  public static final String INPUT = "1".repeat(64), RUNNER = "2".repeat(64), CHAIN = "3".repeat(64), PYTHON = "f".repeat(64);
  public static byte[] identities() throws Exception {
    var tools = new TreeMap<String, Object>();
    var paths = Map.of("java", "jre/bin/java", "apktool", "lib/apktool.jar", "jadx", "lib/jadx.jar", "aapt2", "bin/aapt2");
    var hashes = Map.of("java", "d", "apktool", "b", "jadx", "e", "aapt2", "a");
    for (String tool : paths.keySet()) tools.put(tool, Map.of("file", paths.get(tool), "sha256", hashes.get(tool).repeat(64),
        "version", "1.2.3", "upstreamSha256", "c".repeat(64), "versionSource", "verified-release-asset"));
    return BackupJson.write(Map.of("schema", 1, "toolchainSha256", CHAIN, "tools", tools), 16384);
  }
  public static AppForgeToolReceipt.Binding binding(UUID run) throws Exception {
    return new AppForgeToolReceipt.Binding(run, "scan", INPUT, RUNNER, AppForgeFixturePatch.digest(identities()), CHAIN,
        Map.of("appforge_apk_analysis.py", PYTHON));
  }
  public static Map<String, Object> execution() {
    var row = new TreeMap<String, Object>();
    row.putAll(Map.of("sequence", 1, "tool", "apktool", "inputSha256", INPUT, "executableSha256", "d".repeat(64),
        "artifactSha256", "b".repeat(64), "argvSha256", "6".repeat(64), "argumentCount", 8, "startedMs", 10, "outcome", "SUCCEEDED"));
    row.putAll(Map.of("inputFiles", List.of(Map.of("file", "input.apk", "sha256", INPUT, "bytes", 123)),
        "inputDirectories", List.of("decoded"), "version", "1.2.3", "versionSource", "verified-release-asset"));
    row.putAll(Map.of("finishedMs", 20, "durationMs", 10, "stdoutSha256", "4".repeat(64), "stderrSha256", "5".repeat(64), "exitCode", 0));
    return row;
  }
  public static byte[] journal(AppForgeToolReceipt.Binding binding, List<Map<String, Object>> rows, boolean closed) throws Exception {
    var root = new TreeMap<>(binding.fields()); root.remove("pythonArtifacts");
    root.put("schema", 1); root.put("closed", closed); root.put("executions", rows);
    return BackupJson.write(root, AppForgeToolReceipt.LIMIT);
  }
  private Map<String, Object> project(AppForgeToolReceipt.Binding binding, Map<String, Object> row, boolean closed) throws Exception {
    return AppForgeToolReceipt.project(journal(binding, List.of(row), closed), binding, identities());
  }

  @Test public void successBindsArtifactsAndSourceWithoutRawArgumentsOrOutput() throws Exception {
    var binding = binding(UUID.randomUUID());
    var value = project(binding, execution(), true);
    String json = new String(BackupJson.write(value, AppForgeToolReceipt.LIMIT), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(json.contains("SUCCEEDED")); assertFalse(json.contains("/root/") || json.contains("command") || json.contains("stdout\""));
    var changed = execution(); changed.put("artifactSha256", "a".repeat(64));
    assertThrows(IOException.class, () -> project(binding, changed, true));
    changed.put("artifactSha256", "b".repeat(64)); changed.put("version", "9.9.9");
    assertThrows(IOException.class, () -> project(binding, changed, true));
  }
  @Test public void unfinishedNeverAcquiresAnExitCodeOrAClosedPhase() throws Exception {
    var binding = binding(UUID.randomUUID()); var row = execution(); row.put("outcome", "UNFINISHED");
    for (String key : List.of("finishedMs", "durationMs", "stdoutSha256", "stderrSha256", "exitCode")) row.remove(key);
    project(binding, row, false);
    assertThrows(IOException.class, () -> project(binding, row, true));
    row.put("exitCode", 0); assertThrows(IOException.class, () -> project(binding, row, false));
  }
  @Test public void failureAndSignalDoNotInventSuccessfulExitCodes() throws Exception {
    var binding = binding(UUID.randomUUID()); var row = execution(); row.put("outcome", "FAILED"); row.put("exitCode", 7); row.put("errorCode", "APPFORGE_TOOL_FAILED");
    project(binding, row, true);
    row.put("exitCode", 0); assertThrows(IOException.class, () -> project(binding, row, true));
    row.remove("exitCode"); row.put("signal", "SIGTERM"); project(binding, row, true);
    row.put("signal", "/Users/secret"); assertThrows(IOException.class, () -> project(binding, row, true));
  }
  @Test public void wrongTaskSourceRunnerPhaseOrManifestIsRejected() throws Exception {
    var binding = binding(UUID.randomUUID()); var json = journal(binding, List.of(execution()), true);
    for (String field : List.of("run", "phase", "inputSha256", "runnerSha256", "toolIdentitiesSha256", "toolchainSha256")) {
      var root = BackupJson.read(json, AppForgeToolReceipt.LIMIT); root.put(field, field.equals("phase") ? "build" : "a".repeat(64));
      assertThrows(IOException.class, () -> AppForgeToolReceipt.project(BackupJson.write(root, AppForgeToolReceipt.LIMIT), binding, identities()));
    }
    assertThrows(IOException.class, () -> AppForgeToolReceipt.project(json, binding, "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }
  @Test public void pythonVersionMustComeFromItsBoundScriptOrRemainExplicitlyUnavailable() throws Exception {
    var binding = binding(UUID.randomUUID()); var row = execution(); row.put("tool", "python3"); row.put("artifactSha256", PYTHON);
    row.put("version", "3.12.3"); row.put("versionSource", "running-interpreter"); project(binding, row, true);
    row.remove("version"); row.remove("versionSource"); row.put("warningCode", "APPFORGE_TOOL_VERSION_UNAVAILABLE"); project(binding, row, true);
    row.remove("warningCode"); assertThrows(IOException.class, () -> project(binding, row, true));
    row.put("warningCode", "APPFORGE_TOOL_VERSION_UNAVAILABLE"); row.put("artifactSha256", "a".repeat(64));
    assertThrows(IOException.class, () -> project(binding, row, true));
  }
  @Test public void pathsCredentialsUnknownFieldsAndUnboundedListsCannotEnterTheProjection() throws Exception {
    var binding = binding(UUID.randomUUID());
    for (String key : List.of("command", "argv", "stdout", "stderr", "apiKey")) {
      var row = execution(); row.put(key, "sk-synthetic-/Users/private");
      assertThrows(IOException.class, () -> project(binding, row, true));
    }
    var row = execution(); row.put("inputFiles", List.of(Map.of("file", "../.ssh/id_rsa", "sha256", INPUT, "bytes", 1)));
    assertThrows(IOException.class, () -> project(binding, row, true));
    row.put("inputFiles", List.of(Map.of("file", "input.apk", "sha256", "a".repeat(64), "bytes", 1)));
    assertThrows(IOException.class, () -> project(binding, row, true));
    var rows = new ArrayList<Map<String, Object>>(); for (int i = 0; i < 129; i++) rows.add(execution());
    assertThrows(IOException.class, () -> AppForgeToolReceipt.project(journal(binding, rows, true), binding, identities()));
  }
}
