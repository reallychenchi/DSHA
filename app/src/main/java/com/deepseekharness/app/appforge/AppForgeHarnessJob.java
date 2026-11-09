package com.deepseekharness.app.appforge;

import android.content.Context;
import android.content.pm.PackageManager;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.GuestCommandOutcome;
import com.deepseekharness.app.util.ShellQuote;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import org.json.JSONObject;

/** Android 持有审批和签名权，Harness 只处理当前的临时 APK 工作区。 */
@RequiresApi(30)
public final class AppForgeHarnessJob {
  public static final String SOURCE = "cn.appforge.sprint1.adfixture";
  public static final String TARGET = "cn.appforge.sprint1.adpatched";
  private static final String RECIPE = "appforge-fixture-ad-v1";
  private static final String SKILL = "apk-ad-removal";
  private static final String RUNNER = "appforge-harness.mjs";
  private static final String MARKER = "APPFORGE_HARNESS ";
  private static final String JOBS = ".appforge-jobs";
  private static final String DECISION = "harness-decision";
  private static final int MAX_APK_BYTES = 8 * 1024 * 1024;
  private static boolean running;
  private final Context context;

  public record Plan(UUID taskId, UUID runId, String inputSha, String digest) {}
  public record Artifact(UUID taskId, String inputSha, String sha) {}

  public AppForgeHarnessJob(Context context) {
    this.context = context.getApplicationContext();
  }

  public static synchronized boolean exitIfIdle(Context context) {
    if (running) return false;
    AppForgeAccess.restrict(context);
    return true;
  }

  private static synchronized void begin() throws IOException {
    if (!AppForgeAccess.enabled() || !AppForgeAccess.allowsWorkbench())
      throw new IOException("APPFORGE_HARNESS_FULL_ACCESS_REQUIRED");
    if (running) throw new IOException("APPFORGE_HARNESS_BUSY");
    running = true;
  }

  private static synchronized void finish() {
    running = false;
  }

  public Plan analyze() throws Exception {
    begin();
    try (RuntimeTasks ignored = RuntimeTasks.begin("分析 APK")) {
      requireHarness();
      var inventory = new AppForgeAppInventory(context);
      var fixture = inventory.list().stream().filter(entry -> SOURCE.equals(entry.packageName()))
          .findFirst().orElseThrow(() -> new IOException("APPFORGE_HARNESS_FIXTURE_MISSING"));
      var receipt = new AppForgeApkStore(context).extract(inventory, fixture);
      UUID run = UUID.randomUUID();
      Path work = work(run);
      Files.createDirectories(work.getParent());
      Files.createDirectory(work);
      Files.copy(task(receipt.taskId()).resolve("input/base.apk"), work.resolve("input.apk"));
      copyAsset(RUNNER, work.resolve(RUNNER));
      Path skills = work.resolve("skill-home/skills").resolve(SKILL);
      Files.createDirectories(skills);
      copyAsset("appforge-apk-ad-removal.SKILL.md", skills.resolve("SKILL.md"));
      JSONObject result = invoke("analyze", run, receipt.sha256(), null);
      String digest = result.getString("digest");
      var plan = new Plan(receipt.taskId(), run, receipt.sha256(), digest);
      verifyPlan(plan);
      return plan;
    } finally {
      finish();
    }
  }

  public void cancel(Plan plan) throws IOException {
    decide(plan, "CANCELLED");
  }

  public Artifact approveAndBuild(Plan plan) throws Exception {
    begin();
    try (RuntimeTasks ignored = RuntimeTasks.begin("按已批准计划重建 APK")) {
      verifyPlan(plan);
      requireHarness();
      requireOriginal(plan.inputSha());
      decide(plan, "APPROVED");
      JSONObject result = invoke("build", plan.runId(), plan.inputSha(), plan.digest());
      Path unsigned = work(plan.runId()).resolve("rebuilt.apk");
      if (!plan.digest().equals(result.getString("approval"))
          || !hash(unsigned).equals(result.getString("unsignedSha")))
        throw new IOException("APPFORGE_HARNESS_ARTIFACT_MISMATCH");
      Path dir = task(plan.taskId()).resolve("harness-output");
      Files.createDirectory(dir);
      Path staged = dir.resolve("unsigned.apk");
      Files.copy(unsigned, staged);
      if (!hash(staged).equals(result.getString("unsignedSha")))
        throw new IOException("APPFORGE_HARNESS_ARTIFACT_MISMATCH");
      Path signed = dir.resolve("signed.apk");
      String sha = AppForgeSigning.signHarnessVariant(staged, signed, TARGET);
      if (!hash(task(plan.taskId()).resolve("input/base.apk")).equals(plan.inputSha()))
        throw new IOException("APPFORGE_HARNESS_INPUT_CHANGED");
      requireOriginal(plan.inputSha());
      Files.write(dir.resolve("signed.sha256"), sha.getBytes(StandardCharsets.UTF_8),
          StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
      return new Artifact(plan.taskId(), plan.inputSha(), sha);
    } finally {
      finish();
    }
  }

  private void decide(Plan plan, String decision) throws IOException {
    Files.write(task(plan.taskId()).resolve(DECISION),
        (decision + "\n" + plan.digest()).getBytes(StandardCharsets.UTF_8),
        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
  }

  private void requireHarness() throws IOException {
    if (!HarnessController.get(context).isWebRunning())
      throw new IOException("APPFORGE_HARNESS_START_REQUIRED");
  }

  public Path stageInstall(Artifact artifact) throws Exception {
    begin();
    try {
      requireOriginal(artifact.inputSha());
      try {
        context.getPackageManager().getPackageInfo(TARGET, 0);
        throw new IOException("APPFORGE_HARNESS_TARGET_ALREADY_INSTALLED");
      } catch (PackageManager.NameNotFoundException expected) {
        // 独立包名必须尚未安装。
      }
      Path apk = task(artifact.taskId()).resolve("harness-output/signed.apk");
      if (!hash(apk).equals(artifact.sha())) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
      Path cache = context.getCacheDir().toPath().resolve("appforge-install");
      Files.createDirectories(cache);
      Path copy = Files.createTempFile(cache, "harness-", ".apk");
      try {
        Files.copy(apk, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if (!hash(copy).equals(artifact.sha())) throw new IOException("APPFORGE_HARNESS_SIGNED_MISMATCH");
        return copy;
      } catch (Exception error) {
        Files.deleteIfExists(copy);
        throw error;
      }
    } finally {
      finish();
    }
  }

  private void requireOriginal(String expected) throws Exception {
    var info = context.getPackageManager().getApplicationInfo(SOURCE, 0);
    if (!hash(Paths.get(info.sourceDir)).equals(expected))
      throw new IOException("APPFORGE_HARNESS_ORIGINAL_CHANGED");
  }

  private void verifyPlan(Plan plan) throws Exception {
    Path file = work(plan.runId()).resolve("plan.json");
    byte[] bytes = Files.readAllBytes(file);
    var decoded = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    if (!AppForgeFixturePatch.digest(bytes).equals(plan.digest())
        || !RECIPE.equals(decoded.optString("recipe")) || !SKILL.equals(decoded.optString("skill"))
        || !SOURCE.equals(decoded.optString("sourcePackage")) || !TARGET.equals(decoded.optString("targetPackage"))
        || !plan.inputSha().equals(decoded.optString("inputSha"))
        || !"fixture_ad_enabled".equals(decoded.optString("resource"))
        || !Boolean.TRUE.equals(decoded.opt("before")) || !Boolean.FALSE.equals(decoded.opt("after")))
      throw new IOException("APPFORGE_HARNESS_APPROVAL_MISMATCH");
  }

  private JSONObject invoke(String phase, UUID id, String inputSha, String digest) throws Exception {
    String directory = "/root/" + JOBS + "/" + id;
    String command = "node " + ShellQuote.arg(directory + "/" + RUNNER) + " " + ShellQuote.arg(phase)
        + " " + ShellQuote.arg(directory) + " " + ShellQuote.arg(inputSha)
        + (digest == null ? "" : " " + ShellQuote.arg(digest));
    var process = HarnessController.get(context).proot().execAndReadWithProotResult(command, 150_000);
    String output = GuestCommandOutcome.requireCompleted(process, "APPFORGE_HARNESS");
    var lines = output.lines().filter(line -> line.startsWith(MARKER)).toArray(String[]::new);
    if (lines.length != 1) throw new IOException("APPFORGE_HARNESS_RECEIPT_MISSING");
    var json = new JSONObject(lines[0].substring(MARKER.length()));
    if (!phase.equals(json.optString("phase"))) throw new IOException("APPFORGE_HARNESS_RECEIPT_MISMATCH");
    return json;
  }

  private void copyAsset(String asset, Path to) throws IOException {
    try (var input = context.getAssets().open(asset)) {
      Files.copy(input, to);
    }
  }

  private Path task(UUID id) {
    return AppForgeApkStore.taskDirectory(context).resolve(id.toString());
  }

  private Path work(UUID id) {
    return HarnessController.get(context).proot().getRootfsDir().toPath()
        .resolve("root").resolve(JOBS).resolve(id.toString());
  }

  private static String hash(Path file) throws IOException {
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_APK_BYTES)
      throw new IOException("APPFORGE_HARNESS_APK_INVALID");
    return AppForgeFixturePatch.digest(Files.readAllBytes(file));
  }
}
