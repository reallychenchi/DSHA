package com.deepseekharness.app.core;

import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** 只识别原生记录器的 AppForge/Skill 来源代码，任意诊断正文不参与导出。 */
public final class AppForgeOperationLog {
  private static final Pattern ENTRY = Pattern.compile(
      "^(\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}) \\["
          + "((?:APPFORGE_|SKILL_(?:ZIP|REGISTRY|GITHUB)_)[A-Z0-9_]{1,80}"
          + "|SKILL_(?:BUSY|ENCODING|FILENAME|FRONTMATTER|INVOCATION|NAME|REQUIRED_FIELDS|SIZE))\\] "
          + "([^\\r\\n]*)(?:\\n|\\z)", Pattern.MULTILINE | Pattern.UNIX_LINES);
  private static final Set<String> MODES = Set.of("RESTRICTED", "SUPERVISED", "FULL");
  private static final Set<String> OPERATIONS = Set.of(
      "operation=uid-probe", "operation=harness-command", "operation=skill-script");

  private AppForgeOperationLog() {}

  public record Report(byte[] bytes, String sha, int entries) {}
  record Cleared(String remaining, int entries) {}

  static Report report(String history) throws IOException {
    var matches = ENTRY.matcher(history);
    var entries = new ArrayList<Map<String, String>>();
    while (matches.find()) {
      String code = matches.group(2), detail = matches.group(3);
      var entry = new TreeMap<String, String>();
      entry.put("localTime", matches.group(1));
      entry.put("code", code);
      if ("APPFORGE_ACCESS_MODE".equals(code) && MODES.contains(detail))
        entry.put("mode", detail);
      else if (("APPFORGE_APPROVAL_EXECUTED".equals(code) || "APPFORGE_SCRIPT_APPROVED".equals(code))
          && OPERATIONS.contains(detail))
        entry.put("operation", detail.substring("operation=".length()));
      entries.add(entry);
    }
    var fields = new TreeMap<String, Object>();
    fields.put("schemaVersion", 1);
    fields.put("operations", entries);
    byte[] bytes = BackupJson.write(fields, 128 * 1024);
    return new Report(bytes, AppForgeFixturePatch.digest(bytes), entries.size());
  }

  static Cleared clear(String history) {
    var matches = ENTRY.matcher(history);
    var remaining = new StringBuilder(history.length());
    int start = 0, count = 0;
    while (matches.find()) {
      remaining.append(history, start, matches.start());
      start = matches.end();
      count++;
    }
    remaining.append(history, start, history.length());
    return new Cleared(remaining.toString(), count);
  }
}
