package com.deepseekharness.app.appforge;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgeToolReceipt;
import com.deepseekharness.app.util.BoundedProcessRunner;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** guest 退出后将核验过的回执保存在原生任务内；导出不依赖临时 Linux 目录。 */
@RequiresApi(30)
final class AppForgeToolReceipts {
  static final String DIRECTORY = "tool-receipts";
  static final String IDENTITIES = "appforge-tool-identities.json";
  private static final int ENVELOPE_LIMIT = AppForgeToolReceipt.LIMIT + 32 * 1024;
  private final BackupFileSystem fs;
  private final java.util.function.Consumer<String> warning;
  private final java.util.function.Consumer<String> error;
  AppForgeToolReceipts(BackupFileSystem fs) { this(fs, code -> {}, code -> {}); }
  private AppForgeToolReceipts(BackupFileSystem fs, java.util.function.Consumer<String> warning, java.util.function.Consumer<String> error) {
    this.fs = fs; this.warning = warning; this.error = error;
  }
  static AppForgeToolReceipts recording() {
    return new AppForgeToolReceipts(new com.deepseekharness.app.backup.AndroidBackupFileSystem(),
        code -> android.util.Log.w("AppForge", code), code -> android.util.Log.e("AppForge", code));
  }

  record Ticket(File directory, File work, String name, Map<String, Object> envelope,
      AppForgeToolReceipt.Binding binding, byte[] identities) {}

  Ticket begin(File taskDirectory, UUID task, File work, UUID run, String phase, String inputSha, String runner) throws IOException {
    if (fs.stat(fs.child(work, "appforge-tool-receipts.mjs")).type.equals("MISSING")) return null;
    byte[] identities = fs.small(fs.child(work, IDENTITIES), 16 * 1024);
    var manifest = BackupJson.read(identities, 16 * 1024);
    String chain = BackupJson.string(manifest, "toolchainSha256");
    AppForgeToolReceipt.identities(identities, chain);
    var scripts = new TreeMap<String, String>();
    for (String script : List.of("appforge_apk_analysis.py", "appforge_apk_patch.py")) {
      File file = fs.child(work, script);
      if (!fs.stat(file).type.equals("MISSING")) scripts.put(script, AppForgeFixturePatch.digest(fs.small(file, 1024 * 1024)));
    }
    var binding = AppForgeToolReceipt.Binding.read(new AppForgeToolReceipt.Binding(run, phase, inputSha,
        AppForgeFixturePatch.digest(fs.small(fs.child(work, runner), 1024 * 1024)), AppForgeFixturePatch.digest(identities), chain, scripts).fields());
    File directory = fs.child(taskDirectory, DIRECTORY);
    if (fs.stat(directory).type.equals("MISSING")) fs.directory(directory);
    var existing = primaryFiles(directory);
    for (String name : existing) {
      var previous = BackupJson.read(envelope(directory, name), ENVELOPE_LIMIT);
      if (!task.toString().equals(previous.get("task")) || !run.toString().equals(previous.get("run"))
          || !inputSha.equals(previous.get("inputSha256"))) throw invalid();
    }
    String name = run + "-" + phase + ".json";
    if (existing.contains(name)) throw invalid();
    var envelope = new TreeMap<String, Object>(Map.of("schema", 1, "task", task.toString(), "run", run.toString(),
        "phase", phase, "inputSha256", inputSha, "binding", binding.fields(), "identityDocument", new String(identities, StandardCharsets.UTF_8),
        "startedMs", System.currentTimeMillis(), "status", "pending"));
    fs.atomic(directory, name, BackupJson.write(envelope, ENVELOPE_LIMIT));
    return new Ticket(directory, work, name, envelope, binding, identities);
  }

  void capture(Ticket ticket, BoundedProcessRunner.Result collector) throws IOException {
    if (ticket == null) return;
    var envelope = new TreeMap<>(ticket.envelope);
    envelope.put("capturedMs", System.currentTimeMillis());
    if (collector != null) envelope.put("collector", new TreeMap<>(Map.of("exitCode", collector.exitCode,
        "timedOut", collector.timedOut, "outputTruncated", collector.truncated)));
    File raw = fs.child(ticket.work, "tool-receipts-" + ticket.binding.phase() + ".json");
    if (fs.stat(raw).type.equals("MISSING")) {
      envelope.put("status", "missing"); envelope.put("errorCode", "APPFORGE_TOOL_RECEIPT_MISSING");
    } else {
      try {
        byte[] bytes = fs.small(raw, AppForgeToolReceipt.LIMIT);
        envelope.put("rawSha256", AppForgeFixturePatch.digest(bytes));
        var projected = AppForgeToolReceipt.project(bytes, ticket.binding, ticket.identities);
        byte[] normalized = BackupJson.write(projected, AppForgeToolReceipt.LIMIT);
        envelope.put("journal", projected); envelope.put("journalSha256", AppForgeFixturePatch.digest(normalized));
        envelope.put("status", Boolean.TRUE.equals(projected.get("closed")) ? "captured" : "unfinished");
      } catch (IOException unverifiable) {
        envelope.put("status", "unverified"); envelope.put("errorCode", "APPFORGE_TOOL_RECEIPT_INVALID");
      }
    }
    fs.atomic(ticket.directory, ticket.name, BackupJson.write(envelope, ENVELOPE_LIMIT));
    if (!"captured".equals(envelope.get("status"))) {
      String code = envelope.get("errorCode") instanceof String value ? value : "APPFORGE_TOOL_RECEIPT_INCOMPLETE";
      error.accept(code); throw new IOException(code);
    }
    if (envelope.get("journal") instanceof Map<?, ?> journal && journal.get("executions") instanceof List<?> rows)
      for (Object row : rows) if (row instanceof Map<?, ?> fields && fields.containsKey("warningCode")) {
        if ("SUCCEEDED".equals(fields.get("outcome"))) {
          error.accept("APPFORGE_TOOL_VERSION_UNAVAILABLE"); throw new IOException("APPFORGE_TOOL_VERSION_UNAVAILABLE");
        }
        warning.accept("APPFORGE_TOOL_VERSION_UNAVAILABLE");
      }
  }

  void capture(Ticket ticket, BoundedProcessRunner.Result collector, Exception primary) throws IOException {
    try { capture(ticket, collector); }
    catch (IOException problem) {
      var failure = problem.getMessage() != null && problem.getMessage().matches("APPFORGE_TOOL_(?:RECEIPT_[A-Z_]+|VERSION_UNAVAILABLE)")
          ? problem : new IOException("APPFORGE_TOOL_RECEIPT_CAPTURE_FAILED", problem);
      if (primary == null) throw failure;
      primary.addSuppressed(failure);
    }
  }

  /** 工具已失败/取消时保留业务原因；只有业务结果通过后才抛独立的持久化失败。 */
  static <T> T complete(IOException persistenceFailure, java.util.concurrent.Callable<T> business) throws Exception {
    T value;
    try { value = business.call(); }
    catch (Exception failure) {
      if (persistenceFailure != null) failure.addSuppressed(persistenceFailure);
      throw failure;
    }
    if (persistenceFailure != null) throw persistenceFailure;
    return value;
  }

  Map<String, Object> read(File taskDirectory, UUID task, String inputSha) throws IOException {
    File directory = fs.child(taskDirectory, DIRECTORY);
    if (fs.stat(directory).type.equals("MISSING")) return Map.of("status", "unavailable", "phases", List.of());
    var phases = new ArrayList<Map<String, Object>>();
    String run = null;
    for (String name : primaryFiles(directory)) {
      try {
        var value = BackupJson.read(envelope(directory, name), ENVELOPE_LIMIT);
        if (!value.keySet().containsAll(java.util.Set.of("schema", "task", "run", "phase", "inputSha256", "binding", "identityDocument", "startedMs", "status"))
            || value.keySet().stream().anyMatch(key -> !java.util.Set.of("schema", "task", "run", "phase", "inputSha256", "binding", "identityDocument", "startedMs", "status",
                "capturedMs", "collector", "rawSha256", "journal", "journalSha256", "errorCode").contains(key))
            || BackupJson.number(value, "schema") != 1 || !task.toString().equals(value.get("task"))
            || !inputSha.equals(value.get("inputSha256")) || !(value.get("run") + "-" + value.get("phase") + ".json").equals(name)) throw invalid();
        var binding = AppForgeToolReceipt.Binding.read(AppForgeToolReceipt.object(value.get("binding")));
        if (!inputSha.equals(binding.inputSha()) || !binding.phase().equals(value.get("phase")) || !binding.run().toString().equals(value.get("run"))) throw invalid();
        if (run != null && !run.equals(binding.run().toString())) throw invalid();
        run = binding.run().toString();
        var row = new TreeMap<String, Object>(Map.of("run", run, "phase", binding.phase(), "status", BackupJson.string(value, "status"),
            "runnerSha256", binding.runnerSha(), "toolIdentitiesSha256", binding.identitiesSha(), "toolchainSha256", binding.toolchainSha()));
        String status = BackupJson.string(value, "status");
        if (!List.of("pending", "captured", "unfinished", "missing", "unverified").contains(status)) throw invalid();
        if (value.containsKey("collector")) {
          var collector = AppForgeToolReceipt.object(value.get("collector"));
          if (!collector.keySet().equals(java.util.Set.of("exitCode", "timedOut", "outputTruncated"))
              || BackupJson.number(collector, "exitCode") < Integer.MIN_VALUE || BackupJson.number(collector, "exitCode") > Integer.MAX_VALUE
              || !(collector.get("timedOut") instanceof Boolean) || !(collector.get("outputTruncated") instanceof Boolean)) throw invalid();
          row.put("collector", collector);
        }
        if (value.containsKey("journal")) {
          byte[] journal = BackupJson.write(AppForgeToolReceipt.object(value.get("journal")), AppForgeToolReceipt.LIMIT);
          if (!AppForgeFixturePatch.digest(journal).equals(value.get("journalSha256"))
              || !BackupJson.string(value, "rawSha256").matches("[a-f0-9]{64}")) throw invalid();
          var proof = AppForgeToolReceipt.project(journal, binding,
              BackupJson.string(value, "identityDocument").getBytes(StandardCharsets.UTF_8));
          if (!(Boolean.TRUE.equals(proof.get("closed")) ? "captured" : "unfinished").equals(status)) throw invalid();
          row.put("rawSha256", value.get("rawSha256")); row.put("executions", proof.get("executions"));
        } else if (!List.of("pending", "missing", "unverified").contains(status)) throw invalid();
        if (value.containsKey("errorCode")) {
          String error = BackupJson.string(value, "errorCode");
          if (!List.of("APPFORGE_TOOL_RECEIPT_MISSING", "APPFORGE_TOOL_RECEIPT_INVALID").contains(error)) throw invalid();
          row.put("errorCode", error);
        }
        phases.add(row);
      } catch (IOException invalid) {
        phases.add(new TreeMap<>(Map.of("status", "unverified", "errorCode", "APPFORGE_TOOL_RECEIPT_INVALID")));
      }
    }
    return new TreeMap<>(Map.of("status", phases.isEmpty() ? "unavailable"
        : phases.stream().allMatch(row -> "captured".equals(row.get("status"))) ? "captured" : "incomplete", "phases", phases));
  }

  private List<String> primaryFiles(File directory) throws IOException {
    var names = fs.list(directory).stream().map(name -> name.endsWith(".previous") ? name.substring(0, name.length() - ".previous".length()) : name)
        .filter(name -> name.matches("[a-f0-9-]{36}-(?:scan|analyze|plan|build)\\.json")).distinct().sorted().toList();
    if (names.size() > 4) throw invalid();
    return names;
  }
  private byte[] envelope(File directory, String name) throws IOException {
    File file = fs.child(directory, name);
    if (fs.stat(file).type.equals("MISSING")) file = fs.child(directory, name + ".previous");
    return fs.small(file, ENVELOPE_LIMIT);
  }
  private static IOException invalid() { return new IOException(AppForgeToolReceipt.INVALID); }
}
