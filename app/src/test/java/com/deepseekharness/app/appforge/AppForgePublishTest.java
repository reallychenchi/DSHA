package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.backup.JvmBackupFileSystem;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgePublishTest {
  private static final String TOKEN = "clh_fixture_token_for_tests_only";
  private static final String OWNER = "fixture-owner";
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  @Test
  public void preflightBindsOnlyReviewedFilesAndVersion() throws Exception {
    var draft = draft();
    var combined = AppForgePublishPlan.dryRun(draft, AppForgeSkillComposer.Format.COMBINED, "1.0.1");
    assertEquals(List.of("SKILL.md", "recipes/owned-fixture-ad-off.json"), List.copyOf(combined.digests().keySet()));
    assertEquals("1.0.1", combined.version());
    assertEquals("MIT-0", AppForgePublishPlan.LICENSE);
    assertThrows(IOException.class, () -> AppForgePublishPlan.dryRun(draft, AppForgeSkillComposer.Format.RECIPE, "1.0.1"));
    assertThrows(IOException.class, () -> AppForgePublishPlan.dryRun(draft, AppForgeSkillComposer.Format.SKILL, "01.0.0"));
    assertThrows(IOException.class, () -> AppForgePublishPlan.dryRun(
        new AppForgeSkillComposer.Draft(draft.skill() + "\nCookie: session=fixture", draft.recipe()),
        AppForgeSkillComposer.Format.COMBINED, "1.0.1"));
  }

  @Test
  public void multipartContainsExactlyThePreviewedFilesAndUtf8Bytes() throws Exception {
    var edited = draft().withEdits(new AppForgeSkillComposer.Edits("操作说明 🧪", "自有夹具"));
    for (var format : List.of(AppForgeSkillComposer.Format.SKILL, AppForgeSkillComposer.Format.COMBINED)) {
      var plan = AppForgePublishPlan.dryRun(edited, format, "1.2.3");
      var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
        assertEquals("POST", method);
        assertEquals("/api/v1/skills", uri.getPath());
        assertTrue(type.startsWith("multipart/form-data; boundary="));
        String boundary = "--" + type.substring(type.indexOf("boundary=") + "boundary=".length());
        String[] parts = new String(body, StandardCharsets.UTF_8).split(Pattern.quote(boundary), -1);
        assertEquals(plan.digests().size() + 3, parts.length);
        assertEquals("", parts[0]);
        assertTrue(parts[1].startsWith("\r\nContent-Disposition: form-data; name=\"payload\"\r\n\r\n"));
        assertEquals("--\r\n", parts[parts.length - 1]);
        int index = 2;
        for (var file : plan.digests().entrySet()) {
          String name = file.getKey();
          String part = parts[index++];
          assertTrue(part.startsWith("\r\nContent-Disposition: form-data; name=\"files\"; filename=\"" + name + "\"\r\n"));
          int start = part.indexOf("\r\n\r\n");
          assertTrue(start > 0 && part.endsWith("\r\n"));
          byte[] uploaded = part.substring(start + 4, part.length() - 2).getBytes(StandardCharsets.UTF_8);
          assertArrayEquals(plan.fileText(name).getBytes(StandardCharsets.UTF_8), uploaded);
          assertEquals(file.getValue(), AppForgeFixturePatch.digest(uploaded));
        }
        return json("{\"ok\":true}");
      });
      assertEquals(edited.files(format).keySet(), plan.digests().keySet());
      assertNull(plan.fileText("source.apk"));
      publisher.publish(plan, OWNER, TOKEN);
    }
  }

  @Test
  public void registryMetadataDescribesTheOperationInTheReviewedRelease() throws Exception {
    for (var change : AppForgeHarnessJob.Change.values()) {
      var draft = AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64), null, change);
      boolean label = change == AppForgeHarnessJob.Change.LABEL;
      var plan = AppForgePublishPlan.dryRun(draft, AppForgeSkillComposer.Format.COMBINED, "1.0.0");
      assertEquals(label ? "appforge-owned-label-recipe" : "appforge-owned-ad-recipe", plan.slug());
      assertEquals(label ? "AppForge Owned Fixture Rename" : "AppForge Owned Ad Recipe", plan.displayName());
      assertTrue(plan.changelog().contains(label ? "launcher label" : "banner"));
      var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
        String request = new String(body, StandardCharsets.UTF_8);
        String header = "name=\"payload\"\r\n\r\n";
        int start = request.indexOf(header);
        assertTrue(start >= 0);
        start += header.length();
        int end = request.indexOf("\r\n", start);
        var payload = BackupJson.read(request.substring(start, end).getBytes(StandardCharsets.UTF_8), 4096);
        assertEquals(plan.slug(), payload.get("slug"));
        assertEquals(plan.displayName(), payload.get("displayName"));
        assertEquals(plan.changelog(), payload.get("changelog"));
        return json("{\"ok\":true}");
      });
      publisher.publish(plan, OWNER, TOKEN);
    }
  }

  @Test
  public void explicitConsentPublishesOnceAndSeparatelyChecksPublicStatus() throws Exception {
    File home = temp.newFolder();
    var calls = new ArrayList<String>();
    var audit = new ArrayList<String>();
    var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      assertEquals("clawhub.ai", uri.getHost());
      assertEquals(TOKEN, token);
      calls.add(method + " " + uri.getRawPath());
      if (uri.getPath().endsWith("/whoami")) return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
      if (method.equals("POST")) {
        assertEquals("APPFORGE_PUBLISH_STATE_SUBMITTING", audit.get(audit.size() - 1));
        String text = new String(body, StandardCharsets.UTF_8);
        assertTrue(type.startsWith("multipart/form-data; boundary="));
        assertTrue(text.contains("\"acceptLicenseTerms\":true"));
        assertTrue(text.contains("filename=\"recipes/owned-fixture-ad-off.json\""));
        assertTrue(text.contains("\"ownerHandle\":\"fixture-owner\""));
        assertFalse(text.contains(TOKEN));
        return json("{\"ok\":true}");
      }
      assertEquals("ownerHandle=fixture-owner", uri.getRawQuery());
      return json("{\"skill\":{\"slug\":\"appforge-owned-ad-recipe\"},"
          + "\"publication\":{\"version\":\"1.0.0\",\"stage\":\"published\"}}");
    });
    var store = store(home, publisher, (owner, slug, version, digests) -> "c".repeat(64), audit::add);
    var plan = plan();
    assertEquals("APPFORGE_PUBLISH_CONSENT_REQUIRED",
        assertThrows(IOException.class, () -> store.submit(OWNER, plan, false)).getMessage());
    assertTrue(calls.isEmpty());
    assertTrue(audit.isEmpty());
    assertEquals(OWNER, store.connect(TOKEN));
    assertFalse(Files.readString(home.toPath().resolve("appforge/clawhub/account.enc.json")).contains(TOKEN));
    var receipt = store.submit(OWNER, plan, true);
    assertEquals("ACCEPTED", receipt.state());
    assertEquals("APPFORGE_PUBLISH_PUBLIC_VERIFICATION_UNAVAILABLE",
        assertThrows(IOException.class, () -> store.verifyPublicArchive(receipt)).getMessage());
    assertEquals("APPFORGE_PUBLISH_ALREADY_ATTEMPTED",
        assertThrows(IOException.class, () -> store(home, publisher).submit(OWNER, plan, true)).getMessage());
    var published = store.refresh(receipt);
    assertEquals("PUBLISHED", published.state());
    assertEquals("c".repeat(64), store.verifyPublicArchive(published).publicZipSha());
    assertEquals(List.of("GET /api/v1/whoami", "GET /api/v1/whoami", "POST /api/v1/skills",
        "GET /api/v1/skills/appforge-owned-ad-recipe/versions/1.0.0/publication"), calls);
    store.disconnect();
    assertEquals("", store.owner());
    assertEquals("PUBLISHED", store.inspect(OWNER, plan).state());
    assertEquals(List.of("APPFORGE_PUBLISH_ACCOUNT_CONNECTED", "APPFORGE_PUBLISH_STATE_SUBMITTING",
        "APPFORGE_PUBLISH_STATE_ACCEPTED", "APPFORGE_PUBLISH_STATE_PUBLISHED",
        "APPFORGE_PUBLISH_PUBLIC_ARCHIVE_VERIFIED", "APPFORGE_PUBLISH_ACCOUNT_DISCONNECTED"), audit);
  }

  @Test
  public void publicProofUsesSubmittedFilesAfterEditsAndDisconnect() throws Exception {
    var home = temp.newFolder();
    var original = plan();
    var edited = AppForgePublishPlan.dryRun(
        draft().withEdits(new AppForgeSkillComposer.Edits("新的说明", "")),
        AppForgeSkillComposer.Format.SKILL, original.version());
    var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      if (uri.getPath().endsWith("/whoami")) return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
      if (method.equals("POST")) return json("{\"ok\":true}");
      return json("{\"skill\":{\"slug\":\"appforge-owned-ad-recipe\"},"
          + "\"publication\":{\"version\":\"1.0.0\",\"stage\":\"published\"}}");
    });
    var store = store(home, publisher);
    store.connect(TOKEN);
    store.submit(OWNER, original, true);
    var receipt = store.inspect(OWNER, edited);
    assertEquals("", store.refresh(receipt).publicZipSha());
    store.disconnect();
    var failing = store(home, publisher, (owner, slug, version, digests) -> {
      throw new IOException("SKILL_REGISTRY_UNAVAILABLE");
    });
    assertEquals("SKILL_REGISTRY_UNAVAILABLE", assertThrows(IOException.class,
        () -> failing.verifyPublicArchive(receipt)).getMessage());
    assertEquals("", failing.inspect(OWNER, edited).publicZipSha());
    var reopened = store(home, publisher, (owner, slug, version, digests) -> {
      assertEquals(OWNER, owner);
      assertEquals(original.slug(), slug);
      assertEquals(original.version(), version);
      assertEquals(original.digests(), digests);
      assertNotEquals(edited.digests(), digests);
      return "c".repeat(64);
    });
    assertEquals("c".repeat(64), reopened.verifyPublicArchive(receipt).publicZipSha());
    assertEquals(original.zipSha(), store.inspect(OWNER, edited).zipSha());
    assertEquals("c".repeat(64), store.inspect(OWNER, edited).publicZipSha());
  }

  @Test
  public void lostResponseLeavesDurableUnknownOutcomeAndPreventsRetry() throws Exception {
    File home = temp.newFolder();
    var audit = new ArrayList<String>();
    var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      if (method.equals("POST")) throw new IOException("lost response");
      return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
    });
    var store = store(home, publisher, (owner, slug, version, digests) -> {
      throw new AssertionError("Unexpected public download");
    }, audit::add);
    store.connect(TOKEN);
    assertEquals("UNCERTAIN", store.submit(OWNER, plan(), true).state());
    assertEquals(List.of("APPFORGE_PUBLISH_ACCOUNT_CONNECTED", "APPFORGE_PUBLISH_STATE_SUBMITTING",
        "APPFORGE_PUBLISH_STATE_UNCERTAIN"), audit);
    var reopened = store(home, publisher);
    assertEquals("UNCERTAIN", reopened.inspect(OWNER, plan()).state());
    assertEquals("APPFORGE_PUBLISH_ALREADY_ATTEMPTED",
        assertThrows(IOException.class, () -> reopened.submit(OWNER, plan(), true)).getMessage());
  }

  @Test
  public void publicationCheckResultsSurviveReopenWithoutResubmitting() throws Exception {
    var home = temp.newFolder();
    var plan = plan();
    var stages = List.of("checks_failed", "checks_failed", "checks_incomplete", "unavailable", "published");
    var expected = List.of("CHECKS_RETRYING", "CHECKS_FAILED", "CHECKS_EVIDENCE_MISSING", "UNAVAILABLE", "PUBLISHED");
    int[] queries = {0};
    int[] submissions = {0};
    var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      if (uri.getPath().endsWith("/whoami")) return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
      if (method.equals("POST")) {
        submissions[0]++;
        return json("{\"ok\":true}");
      }
      assertEquals("GET", method);
      assertEquals("ownerHandle=fixture-owner", uri.getRawQuery());
      int index = queries[0]++;
      return json("{\"skill\":{\"slug\":\"appforge-owned-ad-recipe\"},"
          + "\"publication\":{\"version\":\"1.0.0\",\"stage\":\"" + stages.get(index) + "\""
          + (index == 0 ? ",\"retrying\":true" : "") + "}}");
    });
    var store = store(home, publisher);
    store.connect(TOKEN);
    var accepted = store.submit(OWNER, plan, true);
    assertEquals("ACCEPTED", accepted.state());
    for (var state : expected) {
      assertEquals(state, store.refresh(accepted).state());
      var reopened = store(home, publisher);
      var receipt = reopened.inspect(OWNER, plan);
      assertEquals(state, receipt.state());
      assertEquals(plan.zipSha(), receipt.zipSha());
      assertEquals(plan.digests(), receipt.digests());
      assertEquals("APPFORGE_PUBLISH_ALREADY_ATTEMPTED",
          assertThrows(IOException.class, () -> reopened.submit(OWNER, plan, true)).getMessage());
    }
    assertEquals(stages.size(), queries[0]);
    assertEquals(1, submissions[0]);
  }

  @Test
  public void legacyReceiptKeepsStatusWithoutAssumingSubmittedDigests() throws Exception {
    var home = temp.newFolder();
    var plan = plan();
    var store = store(home, new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      if (method.equals("POST")) return json("{\"ok\":true}");
      return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
    }));
    store.connect(TOKEN);
    store.submit(OWNER, plan, true);
    var path = home.toPath().resolve("appforge/clawhub/publish-" + AppForgeFixturePatch.digest(
        (OWNER + "\n" + plan.slug() + "\n" + plan.version()).getBytes(StandardCharsets.UTF_8)) + ".json");
    var old = BackupJson.read(Files.readAllBytes(path), 4096);
    old.remove("digests");
    old.remove("publicZipSha");
    old.put("state", "PUBLISHED");
    Files.write(path, BackupJson.write(old, 4096));
    assertEquals("PUBLISHED", store.inspect(OWNER, plan).state());
    assertTrue(store.inspect(OWNER, plan).digests().isEmpty());
    assertEquals("APPFORGE_PUBLISH_PUBLIC_VERIFICATION_UNAVAILABLE", assertThrows(IOException.class,
        () -> store.verifyPublicArchive(store.inspect(OWNER, plan))).getMessage());
  }

  @Test
  public void historyReadsDurableReceiptsWithoutAccountDraftOrNetwork() throws Exception {
    var home = temp.newFolder();
    var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      if (method.equals("POST")) return json("{\"ok\":true}");
      assertEquals("/api/v1/whoami", uri.getPath());
      return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
    });
    var store = store(home, publisher);
    assertTrue(store.receipts().isEmpty());
    store.connect(TOKEN);
    var first = store.submit(OWNER, plan(), true);
    var nextPlan = AppForgePublishPlan.dryRun(draft(), AppForgeSkillComposer.Format.SKILL, "1.0.1");
    var next = store.submit(OWNER, nextPlan, true);
    var dir = home.toPath().resolve("appforge/clawhub");
    String name = "publish-" + AppForgeFixturePatch.digest(
        (OWNER + "\n" + first.slug() + "\n" + first.version()).getBytes(StandardCharsets.UTF_8)) + ".json";
    var current = dir.resolve(name);
    var previous = dir.resolve(name + ".previous");
    Files.copy(current, previous);
    Files.writeString(dir.resolve(name + ".tmp-ignored"), "incomplete write");
    var offline = store(home, new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      throw new AssertionError("Local history or missing-account refresh accessed the network");
    }));
    assertEquals(List.of(first, next), offline.receipts());
    store.disconnect();
    Files.delete(current);
    assertEquals(List.of(first, next), offline.receipts());
    assertEquals("APPFORGE_PUBLISH_ACCOUNT",
        assertThrows(IOException.class, () -> offline.refresh(first)).getMessage());
  }

  @Test
  public void deviceCodeChecksOnDemandAndEncryptsOnlyVerifiedAuthor() throws Exception {
    var now = new AtomicLong();
    var calls = new ArrayList<String>();
    File home = temp.newFolder();
    var store = store(home, new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      assertEquals("GET", method);
      assertEquals("/api/v1/whoami", uri.getPath());
      assertEquals(TOKEN, token);
      calls.add("whoami");
      return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
    }));
    var login = new AppForgeClawHubDeviceLogin((method, uri, token, type, body) -> {
      assertEquals("POST", method);
      assertNull(token);
      assertEquals("https", uri.getScheme());
      assertEquals("clawhub.ai", uri.getHost());
      assertEquals("application/json", type);
      String data = new String(body, StandardCharsets.UTF_8);
      if (uri.getPath().equals("/api/cli/device/code")) {
        calls.add("start");
        assertTrue(data.contains("\"site_url\":\"https://clawhub.ai\""));
        return deviceCode("https://clawhub.ai");
      }
      assertEquals("/api/cli/device/token", uri.getPath());
      assertTrue(data.contains("\"device_code\":\"" + "a".repeat(64) + "\""));
      assertTrue(data.contains("urn:ietf:params:oauth:grant-type:device_code"));
      calls.add("check");
      return switch (calls.size()) {
        case 2 -> response(428, "{\"error\":\"authorization_pending\"}");
        case 3 -> response(400, "{\"error\":\"slow_down\"}");
        default -> json("{\"access_token\":\"" + TOKEN + "\",\"token_type\":\"bearer\"}");
      };
    }, now::get);
    var challenge = login.start();
    assertEquals("ABCD-EFGH", challenge.userCode());
    assertEquals("https://clawhub.ai/cli/device?user_code=ABCD-EFGH", challenge.verification().toString());
    assertEquals(AppForgeClawHubDeviceLogin.State.TOO_SOON, login.check(challenge, store).state());
    now.set(TimeUnit.SECONDS.toNanos(5));
    assertEquals(AppForgeClawHubDeviceLogin.State.PENDING, login.check(challenge, store).state());
    now.set(TimeUnit.SECONDS.toNanos(10));
    assertEquals(AppForgeClawHubDeviceLogin.State.TOO_SOON, login.check(challenge, store).state());
    now.set(TimeUnit.SECONDS.toNanos(15));
    assertEquals(AppForgeClawHubDeviceLogin.State.TOO_SOON, login.check(challenge, store).state());
    assertFalse(Files.exists(home.toPath().resolve("appforge")));
    now.set(TimeUnit.SECONDS.toNanos(20));
    var result = login.check(challenge, store);
    assertEquals(AppForgeClawHubDeviceLogin.State.AUTHORIZED, result.state());
    assertEquals(OWNER, result.owner());
    assertEquals(OWNER, store.owner());
    assertFalse(Files.readString(home.toPath().resolve("appforge/clawhub/account.enc.json")).contains(TOKEN));
    assertEquals("APPFORGE_DEVICE_EXPIRED",
        assertThrows(IOException.class, () -> login.check(challenge, store)).getMessage());
    assertEquals(List.of("start", "check", "check", "check", "whoami"), calls);
  }

  @Test
  public void deviceCodeAcceptsOfficialBasePageAndRejectsOtherCodeOrRedirects() throws Exception {
    String base = "https://clawhub.ai/cli/device";
    String pinned = base + "?user_code=ABCD-EFGH";
    for (String page : List.of(base, pinned)) {
      var login = new AppForgeClawHubDeviceLogin((method, uri, token, type, body) ->
          json(new String(deviceCode("https://clawhub.ai").body(), StandardCharsets.UTF_8)
              .replace(pinned, page)), () -> 0L);
      var challenge = login.start();
      assertEquals(pinned, challenge.verification().toString());
      assertEquals("ABCD-EFGH", challenge.userCode());
    }
    for (String page : List.of(base + "?user_code=WXYZ-2345", base + "?next=https://example.org",
        base + "#fragment", "http://clawhub.ai/cli/device", "https://clawhub.ai:443/cli/device",
        "https://clawhub.ai.example.org/cli/device")) {
      var login = new AppForgeClawHubDeviceLogin((method, uri, token, type, body) ->
          json(new String(deviceCode("https://clawhub.ai").body(), StandardCharsets.UTF_8)
              .replace(pinned, page)), () -> 0L);
      assertEquals("APPFORGE_DEVICE_RESPONSE",
          assertThrows(IOException.class, login::start).getMessage());
    }
  }

  @Test
  public void deviceCodeRejectsForeignPageAndDoesNotReuseDeniedOrExpiredCode() throws Exception {
    var now = new AtomicLong();
    var external = new AppForgeClawHubDeviceLogin((method, uri, token, type, body) ->
        deviceCode("https://example.org"), now::get);
    assertEquals("APPFORGE_DEVICE_RESPONSE",
        assertThrows(IOException.class, external::start).getMessage());
    var calls = new ArrayList<String>();
    var login = new AppForgeClawHubDeviceLogin((method, uri, token, type, body) -> {
      calls.add(uri.getPath());
      return uri.getPath().endsWith("/code") ? deviceCode("https://clawhub.ai")
          : response(400, "{\"error\":\"access_denied\"}");
    }, now::get);
    File home = temp.newFolder();
    var store = store(home, new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      throw new AssertionError("Unexpected account request");
    }));
    var denied = login.start();
    var expired = login.start();
    now.set(TimeUnit.SECONDS.toNanos(5));
    assertEquals("APPFORGE_DEVICE_DENIED",
        assertThrows(IOException.class, () -> login.check(denied, store)).getMessage());
    now.set(TimeUnit.SECONDS.toNanos(900));
    for (var challenge : List.of(denied, expired))
      assertEquals("APPFORGE_DEVICE_EXPIRED",
          assertThrows(IOException.class, () -> login.check(challenge, store)).getMessage());
    assertEquals(List.of("/api/cli/device/code", "/api/cli/device/code", "/api/cli/device/token"), calls);
    assertFalse(Files.exists(home.toPath().resolve("appforge")));
  }

  private static AppForgeClawHubPublisher.Response deviceCode(String site) {
    return json("{\"device_code\":\"" + "a".repeat(64) + "\",\"user_code\":\"ABCD-EFGH\","
        + "\"verification_uri\":\"" + site + "/cli/device?user_code=ABCD-EFGH\","
        + "\"expires_in\":900,\"interval\":5}");
  }

  private static AppForgePublishStore store(File home, AppForgeClawHubPublisher publisher) {
    return store(home, publisher, (owner, slug, version, digests) -> {
      throw new AssertionError("Unexpected public download");
    });
  }

  private static AppForgePublishStore store(File home, AppForgeClawHubPublisher publisher,
      AppForgePublishStore.PublicArchive publicArchive) {
    return store(home, publisher, publicArchive, ignored -> {});
  }

  private static AppForgePublishStore store(File home, AppForgeClawHubPublisher publisher,
      AppForgePublishStore.PublicArchive publicArchive, Consumer<String> audit) {
    return new AppForgePublishStore(home, new JvmBackupFileSystem(), new AppForgePublishStore.TokenCipher() {
      @Override public String encrypt(String token) { assertEquals(TOKEN, token); return "ciphertext"; }
      @Override public String decrypt(String encrypted) { assertEquals("ciphertext", encrypted); return TOKEN; }
    }, publisher, publicArchive, audit);
  }

  private static AppForgeClawHubPublisher.Response json(String body) {
    return response(200, body);
  }

  private static AppForgeClawHubPublisher.Response response(int status, String body) {
    return new AppForgeClawHubPublisher.Response(status, body.getBytes(StandardCharsets.UTF_8));
  }

  private static AppForgePublishPlan plan() throws IOException {
    return AppForgePublishPlan.dryRun(draft(), AppForgeSkillComposer.Format.COMBINED, "1.0.0");
  }

  private static AppForgeSkillComposer.Draft draft() throws IOException {
    return AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64));
  }
}
