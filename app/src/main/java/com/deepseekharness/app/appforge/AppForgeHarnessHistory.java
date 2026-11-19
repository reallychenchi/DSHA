package com.deepseekharness.app.appforge;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** 私有任务记录只保存固定字段，不记录命令输出或绝对路径。 */
@RequiresApi(30)
final class AppForgeHarnessHistory {
  private static final int LIMIT = 16 * 1024;
  private static final String RECORD = "harness-history.json";
  static final String SKILL_VERSION = "skillVersion";
  static final String OUTPUT = "output";
  private static final String DOCUMENT_VERSION = "skill-md-sha256:";
  private static final String ARCHIVE_VERSION = "zip-sha256:";
  private final BackupFileSystem fs;
  private final File tasks;

  enum Phase {
    CREATED, EXTRACTED, ANALYZING, ANALYSIS_READY, PLANNING, PLAN_READY, APPROVED, PATCHING, BUILDING, SIGNING,
    VERIFIED, REVIEW, READY_TO_INSTALL, CANCELLED, FAILED, INTERRUPTED;

    boolean review() { return this == REVIEW || this == PLAN_READY; }

    boolean active() {
      return this != ANALYSIS_READY && this != READY_TO_INSTALL && this != CANCELLED && this != FAILED && this != INTERRUPTED;
    }

    boolean follows(Phase previous) {
      return switch (this) {
        case CREATED -> previous == null;
        case EXTRACTED -> previous == CREATED;
        case ANALYZING -> previous == null || previous == EXTRACTED;
        case ANALYSIS_READY -> previous == ANALYZING;
        case PLANNING -> previous == ANALYSIS_READY;
        case PLAN_READY -> previous == ANALYZING || previous == PLANNING;
        case APPROVED -> previous == PLAN_READY;
        case PATCHING -> previous == APPROVED;
        case SIGNING -> previous == BUILDING;
        case VERIFIED -> previous == SIGNING;
        case REVIEW -> previous == ANALYZING;
        case BUILDING -> previous == REVIEW || previous == PATCHING;
        case READY_TO_INSTALL -> previous == BUILDING || previous == VERIFIED;
        case CANCELLED, FAILED, INTERRUPTED -> previous != null && (previous.active() || previous == ANALYSIS_READY);
      };
    }
  }

  record Event(Phase phase, long time, String code, String sha) {}
  record Output(String packageName, String signerSha256) {
    Map<String, String> fields() {
      return Map.of("packageName", packageName, "signerSha256", signerSha256);
    }

    boolean valid() {
      return (AppForgeHarnessJob.supportedTarget(packageName)
          || com.deepseekharness.app.util.AppForgePackageIdentity.valid(packageName)
              && packageName.endsWith(com.deepseekharness.app.util.AppForgePackageIdentity.SUFFIX))
          && validSha(signerSha256);
    }
  }

  record Task(UUID id, String inputSha, String skill, String skillVersion, List<Event> events, Output output) {
    Event latest() { return events.get(events.size() - 1); }
  }

  AppForgeHarnessHistory(BackupFileSystem fs, File tasks) {
    this.fs = fs;
    this.tasks = tasks;
  }

  static String documentVersion(String sha) { return DOCUMENT_VERSION + sha; }
  static String archiveVersion(String sha) { return ARCHIVE_VERSION + sha; }

  void begin(UUID id, String inputSha, String skill, String skillVersion) throws IOException {
    begin(id, inputSha, skill, skillVersion, List.of(event(Phase.ANALYZING, "", "")));
  }

  /** 提取仍是原子事务；只有已校验的快照发布后，才提交其实际创建/提取记录。 */
  void beginDetailed(UUID id, String inputSha, String skill, String skillVersion, long createdAt) throws IOException {
    if (createdAt < 0) throw new IOException("APPFORGE_HARNESS_HISTORY");
    begin(id, inputSha, skill, skillVersion, List.of(new Event(Phase.CREATED, createdAt, "", ""),
        event(Phase.EXTRACTED, "", ""), event(Phase.ANALYZING, "", "")));
  }

  private void begin(UUID id, String inputSha, String skill, String skillVersion, List<Event> events) throws IOException {
    if (read(id) != null || !validSha(inputSha) || !skill.matches("[a-z0-9][a-z0-9-]{0,63}")
        || !validVersion(skillVersion))
      throw new IOException("APPFORGE_HARNESS_HISTORY");
    write(new Task(id, inputSha, skill, skillVersion, events, null));
  }

  void advance(UUID id, Phase phase, String code, String sha) throws IOException {
    advance(id, phase, code, sha, null);
  }

  void signed(UUID id, String sha, Output output) throws IOException {
    advance(id, Phase.READY_TO_INSTALL, "", sha, output);
  }

  private void advance(UUID id, Phase phase, String code, String sha, Output output) throws IOException {
    Task current = read(id);
    if (current == null || !transition(phase, current.latest().phase(), current.events().get(0).phase() == Phase.CREATED)
        || (phase == Phase.READY_TO_INSTALL && (output == null || !output.valid())))
      throw new IOException("APPFORGE_HARNESS_HISTORY");
    var events = new ArrayList<>(current.events());
    events.add(event(phase, code, sha));
    write(new Task(id, current.inputSha(), current.skill(), current.skillVersion(), events, output));
  }

  Task read(UUID id) throws IOException {
    File dir = fs.child(tasks, id.toString());
    if (fs.stat(dir).type.equals("MISSING")) return null;
    File file = fs.child(dir, RECORD);
    if (fs.stat(file).type.equals("MISSING")) file = fs.child(dir, RECORD + ".previous");
    if (fs.stat(file).type.equals("MISSING")) return null;
    var json = BackupJson.read(fs.small(file, LIMIT), LIMIT);
    String sha = BackupJson.string(json, "inputSha");
    String skill = BackupJson.string(json, "skill");
    if (!id.toString().equals(json.get("task")) || !validSha(sha)
        || !skill.matches("[a-z0-9][a-z0-9-]{0,63}"))
      throw new IOException("APPFORGE_HARNESS_HISTORY");
    String version = "";
    if (json.containsKey(SKILL_VERSION)) {
      version = BackupJson.string(json, SKILL_VERSION);
      if (!validVersion(version)) throw new IOException("APPFORGE_HARNESS_HISTORY");
    }
    var events = new ArrayList<Event>();
    Phase previous = null;
    boolean detailed = false;
    if (!(json.get("events") instanceof List<?> rows)) throw new IOException("APPFORGE_HARNESS_HISTORY");
    for (Object value : rows) {
      if (!(value instanceof Map<?, ?> fields)) throw new IOException("APPFORGE_HARNESS_HISTORY");
      @SuppressWarnings("unchecked")
      var row = (Map<String, ?>) fields;
      Phase phase;
      try {
        phase = Phase.valueOf(BackupJson.string(row, "phase"));
      } catch (IllegalArgumentException bad) {
        throw new IOException("APPFORGE_HARNESS_HISTORY", bad);
      }
      String code = BackupJson.string(row, "code");
      String digest = BackupJson.string(row, "sha");
      if (previous == null) detailed = phase == Phase.CREATED;
      if (!transition(phase, previous, detailed) || !validEvent(phase, code, digest))
        throw new IOException("APPFORGE_HARNESS_HISTORY");
      events.add(new Event(phase, BackupJson.number(row, "time"), code, digest));
      previous = phase;
    }
    if (events.isEmpty()) throw new IOException("APPFORGE_HARNESS_HISTORY");
    Output output = null;
    if (json.containsKey(OUTPUT)) {
      if (previous != Phase.READY_TO_INSTALL || !(json.get(OUTPUT) instanceof Map<?, ?> fields)
          || !(fields.get("packageName") instanceof String packageName)
          || !(fields.get("signerSha256") instanceof String signerSha))
        throw new IOException("APPFORGE_HARNESS_HISTORY");
      output = new Output(packageName, signerSha);
      if (!output.valid()) throw new IOException("APPFORGE_HARNESS_HISTORY");
    }
    return new Task(id, sha, skill, version, List.copyOf(events), output);
  }

  private void write(Task task) throws IOException {
    var events = task.events().stream().map(e -> Map.of(
        "phase", e.phase().name(), "time", e.time(), "code", e.code(), "sha", e.sha()))
        .collect(Collectors.toList());
    var fields = new java.util.TreeMap<String, Object>(Map.of(
        "task", task.id().toString(), "inputSha", task.inputSha(), "skill", task.skill(), "events", events));
    if (!task.skillVersion().isEmpty()) fields.put(SKILL_VERSION, task.skillVersion());
    if (task.output() != null) fields.put(OUTPUT, task.output().fields());
    fs.atomic(fs.child(tasks, task.id().toString()), RECORD, BackupJson.write(fields, LIMIT));
  }

  private static Event event(Phase phase, String code, String sha) throws IOException {
    if (!validEvent(phase, code, sha)) throw new IOException("APPFORGE_HARNESS_HISTORY");
    return new Event(phase, System.currentTimeMillis(), code, sha);
  }

  private static boolean validEvent(Phase phase, String code, String sha) {
    return (phase == Phase.FAILED ? code.matches("APPFORGE_[A-Z0-9_]{1,80}") : code.isEmpty())
        && (phase == Phase.READY_TO_INSTALL || phase == Phase.ANALYSIS_READY || phase.review() ? validSha(sha) : sha.isEmpty());
  }

  private static boolean transition(Phase next, Phase previous, boolean detailed) {
    if (!next.follows(previous)) return false;
    if (detailed) return next != Phase.REVIEW
        && !(next == Phase.READY_TO_INSTALL && previous == Phase.BUILDING);
    return switch (next) {
      case CREATED, EXTRACTED, ANALYSIS_READY, PLANNING, PLAN_READY, APPROVED, PATCHING, SIGNING, VERIFIED -> false;
      case FAILED -> previous == Phase.ANALYZING || previous == Phase.BUILDING;
      default -> true;
    };
  }

  private static boolean validSha(String sha) {
    return sha.matches("[a-f0-9]{64}");
  }

  private static boolean validVersion(String version) {
    if (version.startsWith(DOCUMENT_VERSION)) return validSha(version.substring(DOCUMENT_VERSION.length()));
    return version.startsWith(ARCHIVE_VERSION) && validSha(version.substring(ARCHIVE_VERSION.length()));
  }
}
