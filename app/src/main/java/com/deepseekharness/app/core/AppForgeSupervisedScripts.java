package com.deepseekharness.app.core;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.skills.SkillZipInbox;
import com.deepseekharness.app.skills.SkillZipProjection;
import com.deepseekharness.app.util.AppForgeApproval;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgeScriptText;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** 审批对象只从当前启用并经过完整校验的归档生成。 */
@RequiresApi(30)
public final class AppForgeSupervisedScripts {
  private final Context context;
  private final AndroidBackupFileSystem fs = new AndroidBackupFileSystem();
  private final SkillZipInbox inbox;
  private final SkillZipProjection projection;

  public AppForgeSupervisedScripts(Context context) throws IOException {
    this.context = context.getApplicationContext();
    inbox = new SkillZipInbox(context.getNoBackupFilesDir().getCanonicalFile().toPath());
    projection = new SkillZipProjection(fs, context.getFilesDir().getCanonicalFile(), inbox);
  }

  public List<SkillZipInbox.Version> enabledVersions() throws IOException {
    AppForgeAccess.requireSupervision();
    var versions = new java.util.ArrayList<SkillZipInbox.Version>();
    for (var version : inbox.list(fs)) if (projection.enabled(version)) versions.add(version);
    return List.copyOf(versions);
  }

  public List<String> scriptPaths(SkillZipInbox.Version version) throws IOException {
    AppForgeAccess.requireSupervision();
    return List.copyOf(projection.snapshot(version).keySet().stream()
        .filter(AppForgeSupervisedScripts::shellScript).sorted().collect(java.util.stream.Collectors.toList()));
  }

  private static boolean shellScript(String path) {
    return path.startsWith("scripts/") && path.endsWith(".sh");
  }

  public static final class Preview {
    private final AppForgeApproval.Request request;
    private final SkillZipInbox.Version version;
    private final String path, source, sha;

    private Preview(AppForgeApproval.Request request, SkillZipInbox.Version version,
        String path, String source, String sha) {
      this.request = request;
      this.version = version;
      this.path = path;
      this.source = source;
      this.sha = sha;
    }

    public UUID id() { return request.task(); }
    public SkillZipInbox.Version version() { return version; }
    public String path() { return path; }
    public String source() { return source; }
    public String sha() { return sha; }
  }

  public record Result(int exit, String output) {}

  public Preview prepare(SkillZipInbox.Version version, String path) throws IOException {
    AppForgeAccess.requireSupervision();
    if (!shellScript(path)) throw new IOException("APPFORGE_SCRIPT_PATH");
    byte[] bytes = projection.snapshot(version).get(path);
    String source = AppForgeScriptText.decode(bytes);
    String sha = AppForgeFixturePatch.digest(bytes);
    var request = AppForgeAccess.prepareApproval(UUID.randomUUID(), path);
    return new Preview(request, version, path, source, sha);
  }

  public CompletableFuture<Result> execute(Preview preview) throws IOException {
    synchronized (MaintenanceCoordinator.archiveLock()) {
      AppForgeAccess.requireSupervision();
      if (MaintenanceCoordinator.pending(context.getFilesDir()))
        throw new IOException("APPFORGE_SCRIPT_MAINTENANCE");
      byte[] current = projection.snapshot(preview.version).get(preview.path);
      if (current == null || !preview.sha.equals(AppForgeFixturePatch.digest(current)))
        throw new IOException("APPFORGE_SCRIPT_CHANGED");
      return AppForgeAccess.startScript(context, preview.request, preview.source, "skill-script")
          .thenApply(result -> new Result(result.exit(), result.output()));
    }
  }

  public void cancel(Preview preview) {
    AppForgeAccess.cancelScript(preview.request);
  }
}
