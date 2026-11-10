package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.core.DiagnosticLog;
import com.deepseekharness.app.data.KeyVault;
import com.deepseekharness.app.skills.ClawHubRegistry;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 本机账号凭据和发布尝试分开记录，未知结果只允许查询。 */
@RequiresApi(30)
public final class AppForgePublishStore {
  private static final int LIMIT = 4096;
  private static final String ACCOUNT = "account.enc.json";
  private static final String PREVIOUS = ".previous";
  private static final Object LOCK = new Object();
  private final BackupFileSystem fs;
  private final AppForgeClawHubPublisher publisher;
  private final TokenCipher vault;
  private final PublicArchive publicArchive;
  private final File noBackup;
  private final Consumer<String> audit;

  public record Receipt(String owner, String slug, String version, String zipSha,
      String state, String code, Map<String, String> digests, String publicZipSha) {
    public String url() { return "https://clawhub.ai/" + owner + "/skills/" + slug; }

    private Receipt withStatus(String state, String code) {
      return new Receipt(owner, slug, version, zipSha, state, code, digests,
          "PUBLISHED".equals(state) ? publicZipSha : "");
    }
  }

  public AppForgePublishStore(Context context) throws IOException {
    this(context.getNoBackupFilesDir().getCanonicalFile(), new AndroidBackupFileSystem(),
        androidCipher(context), new AppForgeClawHubPublisher(), new ClawHubRegistry()::verifyPublicArchive,
        code -> DiagnosticLog.record(context.getApplicationContext(), code, ""));
  }

  interface TokenCipher {
    String encrypt(String token) throws IOException;
    String decrypt(String encrypted) throws IOException;
  }

  interface PublicArchive {
    String verify(String owner, String slug, String version, Map<String, String> digests) throws IOException;
  }

  AppForgePublishStore(File noBackup, BackupFileSystem fs, TokenCipher vault,
      AppForgeClawHubPublisher publisher, PublicArchive publicArchive, Consumer<String> audit) {
    this.noBackup = noBackup;
    this.fs = fs;
    this.vault = vault;
    this.publisher = publisher;
    this.publicArchive = publicArchive;
    this.audit = audit;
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
      audit.accept("APPFORGE_PUBLISH_ACCOUNT_CONNECTED");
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
      boolean removed = false;
      for (String name : fs.list(root)) {
        if (name.equals(ACCOUNT) || name.equals(ACCOUNT + ".previous")
            || name.matches("account\\.enc\\.json\\.(?:tmp|previous-retained)-[a-f0-9-]{36}")) {
          fs.delete(fs.child(root, name));
          removed = true;
        }
      }
      fs.syncDirectory(root);
      if (removed) audit.accept("APPFORGE_PUBLISH_ACCOUNT_DISCONNECTED");
    }
  }

  public Receipt inspect(String owner, AppForgePublishPlan plan) throws IOException {
    synchronized (LOCK) {
      return read(directory(false), recordName(owner, plan.slug(), plan.version()));
    }
  }

  public List<Receipt> receipts() throws IOException {
    synchronized (LOCK) {
      File root = directory(false);
      if (root == null) return List.of();
      var names = new HashSet<String>();
      for (String name : fs.list(root)) {
        String canonical = name.endsWith(PREVIOUS)
            ? name.substring(0, name.length() - PREVIOUS.length()) : name;
        if (canonical.matches("publish-[a-f0-9]{64}\\.json")) names.add(canonical);
      }
      var receipts = new ArrayList<Receipt>();
      for (String name : names) {
        Receipt receipt = read(root, name);
        if (receipt != null) receipts.add(receipt);
      }
      receipts.sort(Comparator.comparing(Receipt::owner).thenComparing(Receipt::slug).thenComparing(Receipt::version));
      return List.copyOf(receipts);
    }
  }

  private Receipt read(File root, String name) throws IOException {
    if (root == null) return null;
    File file = fs.child(root, name);
    if (fs.stat(file).type.equals("MISSING")) file = fs.child(root, name + PREVIOUS);
    if (fs.stat(file).type.equals("MISSING")) return null;
    var data = BackupJson.read(fs.small(file, LIMIT), LIMIT);
    String owner = BackupJson.string(data, "owner");
    String slug = BackupJson.string(data, "slug");
    String version = BackupJson.string(data, "version");
    if (!name.equals(recordName(owner, slug, version))) throw new IOException("APPFORGE_PUBLISH_RESPONSE");
    return new Receipt(owner, slug, version, BackupJson.string(data, "zipSha"),
        BackupJson.string(data, "state"), BackupJson.string(data, "code"), readDigests(data),
        data.containsKey("publicZipSha") ? BackupJson.string(data, "publicZipSha") : "");
  }

  public Receipt submit(String owner, AppForgePublishPlan plan, boolean acceptedLicense) throws IOException {
    if (!acceptedLicense) throw new IOException("APPFORGE_PUBLISH_CONSENT_REQUIRED");
    synchronized (LOCK) {
      if (inspect(owner, plan) != null) throw new IOException("APPFORGE_PUBLISH_ALREADY_ATTEMPTED");
      String token = token(owner);
      if (!owner.equals(publisher.whoami(token))) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
      var attempt = saveState(new Receipt(owner, plan.slug(), plan.version(), plan.zipSha(),
          "SUBMITTING", "", plan.digests(), ""));
      try {
        publisher.publish(plan, owner, token);
      } catch (AppForgeClawHubPublisher.Rejected rejection) {
        return saveState(attempt.withStatus("REJECTED", rejection.getMessage()));
      } catch (IOException uncertain) {
        return saveState(attempt.withStatus("UNCERTAIN", "APPFORGE_PUBLISH_UNCERTAIN"));
      }
      return saveState(attempt.withStatus("ACCEPTED", ""));
    }
  }

  public Receipt refresh(Receipt receipt) throws IOException {
    synchronized (LOCK) {
      Receipt before = read(directory(false), recordName(receipt.owner, receipt.slug, receipt.version));
      if (before == null) throw new IOException("APPFORGE_PUBLISH_NOT_FOUND");
      String state = publisher.publication(before, token(before.owner));
      return saveState(before.withStatus(state, ""));
    }
  }

  public Receipt verifyPublicArchive(Receipt receipt) throws IOException {
    synchronized (LOCK) {
      Receipt before = read(directory(false), recordName(receipt.owner, receipt.slug, receipt.version));
      if (before == null || !"PUBLISHED".equals(before.state) || before.digests.isEmpty())
        throw new IOException("APPFORGE_PUBLISH_PUBLIC_VERIFICATION_UNAVAILABLE");
      String sha = publicArchive.verify(before.owner, before.slug, before.version, before.digests);
      var verified = save(new Receipt(before.owner, before.slug, before.version, before.zipSha,
          before.state, before.code, before.digests, sha));
      audit.accept("APPFORGE_PUBLISH_PUBLIC_ARCHIVE_VERIFIED");
      return verified;
    }
  }

  private Receipt saveState(Receipt receipt) throws IOException {
    save(receipt);
    // 状态由提交逻辑与平台响应映射生成，账号、草稿和平台正文不参与记录。
    audit.accept("APPFORGE_PUBLISH_STATE_" + receipt.state);
    return receipt;
  }

  private Receipt save(Receipt receipt) throws IOException {
    fs.atomic(directory(true), recordName(receipt.owner, receipt.slug, receipt.version), BackupJson.write(Map.of(
        "owner", receipt.owner, "slug", receipt.slug, "version", receipt.version, "zipSha", receipt.zipSha,
        "state", receipt.state, "code", receipt.code, "digests", receipt.digests,
        "publicZipSha", receipt.publicZipSha), LIMIT));
    return receipt;
  }

  private static Map<String, String> readDigests(Map<String, Object> receipt) throws IOException {
    if (!receipt.containsKey("digests")) return Map.of();
    if (!(receipt.get("digests") instanceof Map<?, ?> fields))
      throw new IOException("APPFORGE_PUBLISH_RESPONSE");
    var result = new HashMap<String, String>();
    for (var entry : fields.entrySet()) {
      if (!(entry.getKey() instanceof String path) || !(entry.getValue() instanceof String digest)
          || !digest.matches("[a-f0-9]{64}")) throw new IOException("APPFORGE_PUBLISH_RESPONSE");
      result.put(path, digest);
    }
    return Map.copyOf(result);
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

  private static String recordName(String owner, String slug, String version) throws IOException {
    if (!AppForgeClawHubPublisher.validHandle(owner)) throw new IOException("APPFORGE_PUBLISH_ACCOUNT");
    if (!slug.matches("[a-z0-9][a-z0-9-]{0,127}") || !AppForgePublishPlan.validVersion(version))
      throw new IOException("APPFORGE_PUBLISH_RESPONSE");
    return "publish-" + AppForgeFixturePatch.digest((owner + "\n" + slug + "\n" + version)
        .getBytes(StandardCharsets.UTF_8)) + ".json";
  }
}
