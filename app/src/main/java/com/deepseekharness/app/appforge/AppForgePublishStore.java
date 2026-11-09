package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.data.KeyVault;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 本机账号凭据和发布尝试分开记录，未知结果只允许查询。 */
@RequiresApi(30)
public final class AppForgePublishStore {
  private static final int LIMIT = 4096;
  private static final String ACCOUNT = "account.enc.json";
  private static final Object LOCK = new Object();
  private final BackupFileSystem fs;
  private final AppForgeClawHubPublisher publisher;
  private final TokenCipher vault;
  private final File noBackup;

  public record Receipt(String owner, String slug, String version, String zipSha,
      String state, String code) {
    public String url() { return "https://clawhub.ai/" + owner + "/skills/" + slug; }
  }

  public AppForgePublishStore(Context context) throws IOException {
    this(context.getNoBackupFilesDir().getCanonicalFile(), new AndroidBackupFileSystem(),
        androidCipher(context), new AppForgeClawHubPublisher());
  }

  interface TokenCipher {
    String encrypt(String token) throws IOException;
    String decrypt(String encrypted) throws IOException;
  }

  AppForgePublishStore(File noBackup, BackupFileSystem fs, TokenCipher vault,
      AppForgeClawHubPublisher publisher) {
    this.noBackup = noBackup;
    this.fs = fs;
    this.vault = vault;
    this.publisher = publisher;
  }

  private static TokenCipher androidCipher(Context context) {
    var key = new KeyVault(context.getApplicationContext(), "appforge_clawhub");
    return new TokenCipher() {
      @Override public String encrypt(String token) { return key.encrypt(token); }
      @Override public String decrypt(String encrypted) throws IOException { return key.decryptChecked(encrypted); }
    };
  }

  public String connect(String token) throws IOException {
    if (!AppForgeClawHubPublisher.validToken(token)) throw new IOException("APPFORGE_PUBLISH_TOKEN");
    String owner = publisher.whoami(token);
    String encrypted = vault.encrypt(token);
    if (encrypted.isEmpty()) throw new IOException("APPFORGE_PUBLISH_TOKEN_STORE");
    synchronized (LOCK) {
      fs.atomic(directory(true), ACCOUNT, BackupJson.write(Map.of("owner", owner, "token", encrypted), LIMIT));
    }
    return owner;
  }

  public String owner() throws IOException {
    var account = account();
    return account == null ? "" : BackupJson.string(account, "owner");
  }

  String connectNewAccount(String token) throws IOException {
    synchronized (LOCK) {
      if (!owner().isEmpty()) throw new IOException("APPFORGE_PUBLISH_ACCOUNT_CONNECTED");
      return connect(token);
    }
  }

  public void disconnect() throws IOException {
    synchronized (LOCK) {
      File root = directory(false);
      if (root == null) return;
      for (String name : fs.list(root))
        if (name.equals(ACCOUNT) || name.equals(ACCOUNT + ".previous")
            || name.matches("account\\.enc\\.json\\.(?:tmp|previous-retained)-[a-f0-9-]{36}"))
          fs.delete(fs.child(root, name));
      fs.syncDirectory(root);
    }
  }

  public Receipt inspect(String owner, AppForgePublishPlan plan) throws IOException {
    synchronized (LOCK) {
      File root = directory(false);
      if (root == null) return null;
      String name = recordName(owner, plan);
      File file = fs.child(root, name);
      if (fs.stat(file).type.equals("MISSING")) file = fs.child(root, name + ".previous");
      if (fs.stat(file).type.equals("MISSING")) return null;
      var data = BackupJson.read(fs.small(file, LIMIT), LIMIT);
      if (!owner.equals(data.get("owner")) || !plan.slug().equals(data.get("slug"))
          || !plan.version().equals(data.get("version")))
        throw new IOException("APPFORGE_PUBLISH_RESPONSE");
      return new Receipt(owner, plan.slug(), plan.version(), BackupJson.string(data, "zipSha"),
          BackupJson.string(data, "state"), BackupJson.string(data, "code"));
    }
  }

  public Receipt submit(String owner, AppForgePublishPlan plan, boolean acceptedLicense) throws IOException {
    if (!acceptedLicense) throw new IOException("APPFORGE_PUBLISH_CONSENT_REQUIRED");
    synchronized (LOCK) {
      if (inspect(owner, plan) != null) throw new IOException("APPFORGE_PUBLISH_ALREADY_ATTEMPTED");
      String token = token(owner);
      if (!owner.equals(publisher.whoami(token))) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
      save(owner, plan, plan.zipSha(), "SUBMITTING", "");
      try {
        publisher.publish(plan, owner, token);
      } catch (AppForgeClawHubPublisher.Rejected rejection) {
        return save(owner, plan, plan.zipSha(), "REJECTED", rejection.getMessage());
      } catch (IOException uncertain) {
        return save(owner, plan, plan.zipSha(), "UNCERTAIN", "APPFORGE_PUBLISH_UNCERTAIN");
      }
      return save(owner, plan, plan.zipSha(), "ACCEPTED", "");
    }
  }

  public Receipt refresh(String owner, AppForgePublishPlan plan) throws IOException {
    synchronized (LOCK) {
      Receipt before = inspect(owner, plan);
      if (before == null) throw new IOException("APPFORGE_PUBLISH_NOT_FOUND");
      String state = publisher.publication(owner, plan, token(owner));
      return save(owner, plan, before.zipSha, state, "");
    }
  }

  private Receipt save(String owner, AppForgePublishPlan plan, String zipSha, String state, String code)
      throws IOException {
    fs.atomic(directory(true), recordName(owner, plan), BackupJson.write(Map.of(
        "owner", owner, "slug", plan.slug(), "version", plan.version(), "zipSha", zipSha,
        "state", state, "code", code), LIMIT));
    return new Receipt(owner, plan.slug(), plan.version(), zipSha, state, code);
  }

  private Map<String, Object> account() throws IOException {
    synchronized (LOCK) {
      File root = directory(false);
      if (root == null) return null;
      File file = fs.child(root, ACCOUNT);
      if (fs.stat(file).type.equals("MISSING")) file = fs.child(root, ACCOUNT + ".previous");
      return fs.stat(file).type.equals("MISSING") ? null : BackupJson.read(fs.small(file, LIMIT), LIMIT);
    }
  }

  private String token(String owner) throws IOException {
    var record = account();
    if (record == null || !owner.equals(record.get("owner"))) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
    String token = vault.decrypt(BackupJson.string(record, "token"));
    if (!AppForgeClawHubPublisher.validToken(token)) throw new IOException("APPFORGE_PUBLISH_TOKEN");
    return token;
  }

  private File directory(boolean create) throws IOException {
    File appforge = fs.child(noBackup, "appforge");
    if (fs.stat(appforge).type.equals("MISSING")) {
      if (!create) return null;
      fs.directory(appforge);
    }
    File root = fs.child(appforge, "clawhub");
    if (fs.stat(root).type.equals("MISSING")) {
      if (!create) return null;
      fs.directory(root);
    }
    if (!fs.stat(root).type.equals("DIRECTORY")) throw new IOException("APPFORGE_PUBLISH_DIRECTORY");
    return root;
  }

  private static String recordName(String owner, AppForgePublishPlan plan) throws IOException {
    if (!AppForgeClawHubPublisher.validHandle(owner)) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
    return "publish-" + AppForgeFixturePatch.digest((owner + "\n" + plan.slug() + "\n" + plan.version())
        .getBytes(StandardCharsets.UTF_8)) + ".json";
  }
}
