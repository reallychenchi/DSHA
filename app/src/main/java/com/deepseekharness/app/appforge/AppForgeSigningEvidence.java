package com.deepseekharness.app.appforge;

import androidx.annotation.RequiresApi;
import com.deepseekharness.app.BuildConfig;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeApkIntegrity;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.AppForgeNativeSigningReceipt;
import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** 仅记录现有同步签名 API 的执行；不持有密钥、不改变签名实现或取消阶段。 */
@RequiresApi(30)
final class AppForgeSigningEvidence {
  static final String FILE = "native-signing.json";
  private static final String WRITE_FAILED = "APPFORGE_NATIVE_SIGNING_RECEIPT_WRITE_FAILED";
  private final BackupFileSystem fs;
  AppForgeSigningEvidence(BackupFileSystem fs) { this.fs = fs; }

  AppForgeSigning.HarnessSignature execute(File directory, UUID task, String inputSha, String planSha,
      String target, long version, boolean general, java.util.concurrent.Callable<AppForgeSigning.HarnessSignature> action) throws Exception {
    File record = fs.child(directory, FILE), previous = fs.child(directory, FILE + ".previous");
    if (!fs.stat(record).type.equals("MISSING") || !fs.stat(previous).type.equals("MISSING"))
      throw new IOException("APPFORGE_NATIVE_SIGNING_ALREADY_RECORDED");
    var root = fs.stat(directory);
    File unsigned = fs.child(directory, "harness-output/unsigned.apk"), signed = fs.child(directory, "harness-output/signed.apk");
    var outputDirectory = fs.stat(unsigned.getParentFile());
    String unsignedSha = AppForgeApkIntegrity.hash(unsigned.toPath(), AppForgeApkIntegrity.MAX_APK_BYTES);
    var binding = new AppForgeNativeSigningReceipt.Binding(task, inputSha, planSha, target, version, unsignedSha,
        general ? AppForgeNativeSigningReceipt.GENERAL_ALIGNMENT : AppForgeNativeSigningReceipt.DEFAULT_ALIGNMENT);
    var identity = new AppForgeNativeSigningReceipt.Identity(BuildConfig.APPFORGE_APKSIG_VERSION, BuildConfig.APPFORGE_APKSIG_SHA256,
        BuildConfig.APPFORGE_SIGNING_SOURCE_SHA256, BuildConfig.APPFORGE_INTEGRITY_SOURCE_SHA256,
        BuildConfig.APPFORGE_APK_SIGNING_SOURCE_SHA256);
    var start = AppForgeNativeSigningReceipt.started(binding, identity, System.currentTimeMillis());
    try { fs.atomic(directory, FILE, BackupJson.write(start, AppForgeNativeSigningReceipt.LIMIT)); }
    catch (IOException failure) { throw new IOException(WRITE_FAILED, failure); }
    long began = System.nanoTime();
    AppForgeSigning.HarnessSignature result = null;
    Exception primary = null;
    Map<String, Object> completed;
    try {
      result = action.call();
      requireDirectory(directory, root); requireDirectory(unsigned.getParentFile(), outputDirectory);
      if (!unsignedSha.equals(AppForgeApkIntegrity.hash(unsigned.toPath(), AppForgeApkIntegrity.MAX_APK_BYTES)))
        throw new IOException("APPFORGE_NATIVE_SIGNING_INPUT_CHANGED");
      if (!result.apkSha256().equals(AppForgeApkIntegrity.hash(signed.toPath(), AppForgeApkIntegrity.MAX_APK_BYTES)))
        throw new IOException("APPFORGE_NATIVE_SIGNING_OUTPUT_CHANGED");
      completed = AppForgeNativeSigningReceipt.succeeded(start, System.currentTimeMillis(), elapsed(began), result.apkSha256(), result.signerSha256());
    } catch (Exception failure) {
      primary = failure;
      String code = failure.getMessage();
      if (code == null || !code.matches("APPFORGE_[A-Z0-9_]{1,80}")) code = "APPFORGE_NATIVE_SIGNING_FAILED";
      completed = AppForgeNativeSigningReceipt.failed(start, System.currentTimeMillis(), elapsed(began), code);
    }
    try {
      requireDirectory(directory, root);
      fs.atomic(directory, FILE, BackupJson.write(completed, AppForgeNativeSigningReceipt.LIMIT));
    } catch (IOException failure) {
      var persistence = new IOException(WRITE_FAILED, failure);
      if (primary == null) throw persistence;
      primary.addSuppressed(persistence);
    }
    if (primary != null) throw primary;
    return result;
  }

  Map<String, Object> read(File directory, AppForgeHarnessHistory.Task history, Map<String, ?> source,
      Map<String, ?> plan) throws IOException {
    File file = fs.child(directory, FILE);
    if (fs.stat(file).type.equals("MISSING")) file = fs.child(directory, FILE + ".previous");
    if (fs.stat(file).type.equals("MISSING")) return Map.of("status", "unavailable");
    try {
      byte[] bytes = fs.small(file, AppForgeNativeSigningReceipt.LIMIT);
      var json = BackupJson.read(bytes, AppForgeNativeSigningReceipt.LIMIT);
      var stored = AppForgeNativeSigningReceipt.Binding.read(AppForgeNativeSigningReceipt.object(json.get("binding")));
      if (!(plan.get("sha256") instanceof String approval) || !(plan.get("targetPackage") instanceof String target)) throw invalid();
      String recipe = plan.get("recipe") instanceof String value ? value : "";
      boolean general = com.deepseekharness.app.util.AppForgeStructuredPlan.RECIPE.equals(recipe);
      if (!general && !AppForgeHarnessJob.Change.AD.recipe.equals(recipe) && !AppForgeHarnessJob.Change.LABEL.recipe.equals(recipe)) throw invalid();
      var expected = new AppForgeNativeSigningReceipt.Binding(history.id(), history.inputSha(), approval, target,
          BackupJson.number(source, "versionCode"), stored.unsignedSha(), general
              ? AppForgeNativeSigningReceipt.GENERAL_ALIGNMENT : AppForgeNativeSigningReceipt.DEFAULT_ALIGNMENT);
      File unsigned = fs.child(directory, "harness-output/unsigned.apk");
      if (!fs.stat(unsigned).type.equals("MISSING")
          && !stored.unsignedSha().equals(AppForgeApkIntegrity.hash(unsigned.toPath(), AppForgeApkIntegrity.MAX_APK_BYTES))) throw invalid();
      var projected = AppForgeNativeSigningReceipt.project(bytes, expected,
          history.output() == null ? null : history.latest().sha(), history.output() == null ? null : history.output().signerSha256());
      return new TreeMap<>(Map.of("status", "captured", "receiptSha256", AppForgeFixturePatch.digest(bytes), "operation", projected));
    } catch (IOException unverifiable) { return Map.of("status", "unverified", "errorCode", AppForgeNativeSigningReceipt.INVALID); }
  }

  private void requireDirectory(File file, BackupFileSystem.Node expected) throws IOException {
    var actual = fs.stat(file);
    if (!expected.type.equals("DIRECTORY") || !actual.type.equals("DIRECTORY") || actual.device != expected.device || !actual.key.equals(expected.key))
      throw new IOException("APPFORGE_NATIVE_SIGNING_WORKSPACE_CHANGED");
  }
  private static long elapsed(long since) { return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since); }
  private static IOException invalid() { return new IOException(AppForgeNativeSigningReceipt.INVALID); }
}
