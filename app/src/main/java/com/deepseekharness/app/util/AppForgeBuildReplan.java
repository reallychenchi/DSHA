package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 格式纠错和重建修复共用预算；不把环境失败或本地 Recipe 转成模型重试。 */
public final class AppForgeBuildReplan {
  public static final int MAXIMUM = 2;
  public static final String FAILURE = "APPFORGE_GENERAL_BUILD_REBUILD_FAILED";
  public static final String INVALID = "APPFORGE_GENERAL_REPLAN_INVALID";
  private AppForgeBuildReplan() {}

  public record Context(UUID previousTask, String previousPlanSha) {
    public Map<String, Object> fields() {
      return Map.of("previousTask", previousTask.toString(), "previousPlanSha256", previousPlanSha, "failureCode", FAILURE);
    }
    public static Context read(Map<String, ?> fields) throws IOException {
      if (!fields.keySet().equals(Set.of("previousTask", "previousPlanSha256", "failureCode"))
          || !FAILURE.equals(fields.get("failureCode"))) throw invalid();
      String id = BackupJson.string(fields, "previousTask"), sha = BackupJson.string(fields, "previousPlanSha256");
      UUID task;
      try { task = UUID.fromString(id); } catch (IllegalArgumentException failure) { throw invalid(); }
      if (!task.toString().equals(id) || !sha.matches("[a-f0-9]{64}")) throw invalid();
      return new Context(task, sha);
    }
  }

  /** 返回下一次规划可用的格式纠错预算；-1 表示本次错误不允许重规划。 */
  public static int nextBudget(boolean allowed, boolean localRecipe, int maximum, int used, String code) throws IOException {
    if (maximum < 0 || maximum > MAXIMUM || used < 0 || used > maximum) throw invalid();
    if (!allowed || localRecipe || !FAILURE.equals(code) || maximum == used) return -1;
    return maximum - used - 1;
  }
  private static IOException invalid() { return new IOException(INVALID); }
}
