package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.core.AppForgeAccess;
import com.deepseekharness.app.core.AppForgeCommandConsent;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.RuntimeTasks;
import com.deepseekharness.app.util.AppForgeText;
import com.deepseekharness.app.util.GuestCommandOutcome;
import com.deepseekharness.app.util.ShellQuote;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** 一次无工具的 Harness 文档提炼；只返回候选，保存仍由原生页面单独确认。 */
@RequiresApi(30)
public final class AppForgeSkillSynthesis {
  private static final String JOBS = ".appforge-draft-jobs";
  private static final String RUNNER = "appforge-draft-runner.mjs";
  private static final String KEY = "APPFORGE_DRAFT_MODEL_KEY";
  private static final String RESULT = "APPFORGE_DRAFT_MODEL ";
  private static final String ERROR = "APPFORGE_DRAFT_MODEL_ERROR ";
  private static final int LIMIT = 16384;
  private final Context context;
  private final AppForgeSkillComposer.ModelSeed seed;
  private final AtomicBoolean started = new AtomicBoolean();
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private volatile Thread worker;
  private final AppForgeHarnessJob.Cancellation cancellation = new AppForgeHarnessJob.Cancellation();

  public record Proposal(AppForgeSkillComposer.ModelSeed seed, AppForgeSkillComposer.Draft draft,
      String notes, String title) {}

  public AppForgeSkillSynthesis(Context context, AppForgeSkillComposer.ModelSeed seed) {
    this.context = context.getApplicationContext();
    this.seed = seed;
  }

  public void cancel() {
    cancelled.set(true);
    cancellation.request();
    var current = worker;
    if (current != null) current.interrupt();
  }

  public boolean cancelled() { return cancelled.get() || !cancellation.active(); }

  private void checkActive() throws IOException {
    if (cancelled()) throw new IOException("APPFORGE_DRAFT_MODEL_CANCELLED");
    if (!AppForgeAccess.allowsManagedApkTasks(context)) throw new IOException("APPFORGE_ACCESS_NOT_READY");
  }

  public Proposal generate() throws Exception {
    if (!started.compareAndSet(false, true)) throw new IOException("APPFORGE_DRAFT_MODEL_BUSY");
    worker = Thread.currentThread();
    var fs = new AndroidBackupFileSystem();
    File parent = null;
    boolean owned = false;
    String id = UUID.randomUUID().toString();
    Exception problem = null;
    var coordinator = new AppForgeHarnessJob(context);
    boolean admitted = false;
    try (RuntimeTasks ignored = RuntimeTasks.begin("提炼 Skill 文档")) {
      checkActive();
      coordinator.begin(cancellation);
      admitted = true;
      coordinator.requireToolEnvironment();
      var composer = new AppForgeSkillComposer(context);
      AppForgeSkillComposer.requireSameSeed(seed, composer.prepareModelSeed(seed.task()));
      var controller = HarnessController.get(context);
      var key = new ConfigStore(context).readApiKey();
      if (!key.usable()) throw new IOException("APPFORGE_MODEL_KEY_UNAVAILABLE");
      if (key.requireValue().isEmpty()) throw new IOException("APPFORGE_MODEL_KEY_REQUIRED");
      var proot = controller.proot();
      parent = fs.child(proot.getRootfsDir().getCanonicalFile(), "root/" + JOBS);
      if (fs.stat(parent).type.equals("MISSING")) fs.directory(parent);
      File slot = fs.child(parent, id);
      fs.directory(slot);
      owned = true;
      for (String asset : List.of(RUNNER, "appforge-draft-model.mjs", "appforge-model-turn.mjs",
          "appforge-general-recipe.mjs", "appforge-command-consent.cjs")) {
        try (var input = context.getAssets().open(asset); var output = fs.create(fs.child(slot, asset))) {
          android.os.FileUtils.copy(input, output);
        }
      }
      fs.atomic(slot, "facts.json", seed.factsJson().getBytes(StandardCharsets.UTF_8));
      String directory = "/root/" + JOBS + "/" + id;
      String command = "exec /usr/bin/env -i PATH=/usr/bin:/bin LANG=C.UTF-8 HOME=" + ShellQuote.arg(directory)
          + " DSHA_ANDROID_RUNTIME=1 NARB_DISABLE_NATIVE_CACHE=1 DSHA_DNS_MODE=\"$DSHA_DNS_MODE\" NODE_EXTRA_CA_CERTS=\"$NODE_EXTRA_CA_CERTS\""
          + " APPFORGE_CONSENT_ID=\"$APPFORGE_CONSENT_ID\" APPFORGE_CONSENT_TOKEN=\"$APPFORGE_CONSENT_TOKEN\""
          + " APPFORGE_CONSENT_PACKAGE=\"$APPFORGE_CONSENT_PACKAGE\" APPFORGE_CONSENT_PORT=\"$APPFORGE_CONSENT_PORT\""
          + " " + KEY + "=\"$" + KEY + "\" /usr/local/bin/node"
          + (new File(proot.getRootfsDir(), "usr/local/share/dsha/dns-compat.cjs").isFile()
              ? " --require=/usr/local/share/dsha/dns-compat.cjs" : "")
          + " " + ShellQuote.arg(directory + "/" + RUNNER)
          + " " + ShellQuote.arg(directory);
      checkActive();
      var environment = new java.util.HashMap<String, String>();
      environment.put(KEY, key.requireValue());
      com.deepseekharness.app.util.BoundedProcessRunner.Result process;
      cancellation.enterGuest();
      try (var consent = new AppForgeCommandConsent(context, UUID.fromString(id), cancellation::active)) {
        environment.putAll(consent.environment());
        proot.requireUserRuntime();
        process = proot.collectAppForgeCommand(command, 60_000, fs.child(slot, "appforge-command-consent.cjs"), environment);
      } finally { cancellation.leaveGuest(); }
      checkActive();
      if (process.exitCode == 1 && !process.timedOut && !process.truncated) {
        var errors = AppForgeText.lines(process.output).filter(line -> line.startsWith(ERROR)).toList();
        if (errors.size() == 1) {
          String code = errors.get(0).substring(ERROR.length());
          if (code.matches("(?:APPFORGE_MODEL_[A-Z_]+|APPFORGE_DRAFT_MODEL_[A-Z_]+)"))
            throw new IOException(code);
        }
      }
      String output = GuestCommandOutcome.requireCompleted(process, "APPFORGE_DRAFT_MODEL");
      var lines = AppForgeText.lines(output).filter(line -> line.startsWith(RESULT)).toList();
      if (lines.size() != 1) throw new IOException("APPFORGE_DRAFT_MODEL_INVALID");
      var value = BackupJson.read(lines.get(0).substring(RESULT.length()).getBytes(StandardCharsets.UTF_8), LIMIT);
      if (!value.keySet().equals(Set.of("title", "notes"))) throw new IOException("APPFORGE_DRAFT_MODEL_INVALID");
      String notes = BackupJson.string(value, "notes"), title = BackupJson.string(value, "title");
      var draft = composer.previewModel(seed, notes, title);
      checkActive();
      return new Proposal(seed, draft, notes, title);
    } catch (Exception failure) {
      problem = failure;
      if (cancelled()) throw new IOException("APPFORGE_DRAFT_MODEL_CANCELLED");
      throw failure;
    } finally {
      worker = null;
      try {
        if (parent != null && owned) {
          try { fs.removeOwned(parent, id); }
          catch (IOException cleanup) {
            var failure = new IOException("APPFORGE_DRAFT_MODEL_CLEANUP_FAILED", cleanup);
            if (problem != null) failure.addSuppressed(problem);
            throw failure;
          }
        }
      } finally { if (admitted) AppForgeHarnessJob.finish(cancellation); }
    }
  }
}
