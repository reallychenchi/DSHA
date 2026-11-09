package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import com.deepseekharness.app.backup.JvmBackupFileSystem;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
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
  public void explicitConsentPublishesOnceAndSeparatelyChecksPublicStatus() throws Exception {
    File home = temp.newFolder();
    var calls = new ArrayList<String>();
    var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      assertEquals("clawhub.ai", uri.getHost());
      assertEquals(TOKEN, token);
      calls.add(method + " " + uri.getRawPath());
      if (uri.getPath().endsWith("/whoami")) return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
      if (method.equals("POST")) {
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
    var store = store(home, publisher);
    var plan = plan();
    assertEquals("APPFORGE_PUBLISH_CONSENT_REQUIRED",
        assertThrows(IOException.class, () -> store.submit(OWNER, plan, false)).getMessage());
    assertTrue(calls.isEmpty());
    assertEquals(OWNER, store.connect(TOKEN));
    assertFalse(Files.readString(home.toPath().resolve("appforge/clawhub/account.enc.json")).contains(TOKEN));
    assertEquals("ACCEPTED", store.submit(OWNER, plan, true).state());
    assertEquals("APPFORGE_PUBLISH_ALREADY_ATTEMPTED",
        assertThrows(IOException.class, () -> store(home, publisher).submit(OWNER, plan, true)).getMessage());
    assertEquals("PUBLISHED", store.refresh(OWNER, plan).state());
    assertEquals(List.of("GET /api/v1/whoami", "GET /api/v1/whoami", "POST /api/v1/skills",
        "GET /api/v1/skills/appforge-owned-ad-recipe/versions/1.0.0/publication"), calls);
    store.disconnect();
    assertEquals("", store.owner());
    assertEquals("PUBLISHED", store.inspect(OWNER, plan).state());
  }

  @Test
  public void lostResponseLeavesDurableUnknownOutcomeAndPreventsRetry() throws Exception {
    File home = temp.newFolder();
    var publisher = new AppForgeClawHubPublisher((method, uri, token, type, body) -> {
      if (method.equals("POST")) throw new IOException("lost response");
      return json("{\"user\":{\"handle\":\"fixture-owner\"}}");
    });
    var store = store(home, publisher);
    store.connect(TOKEN);
    assertEquals("UNCERTAIN", store.submit(OWNER, plan(), true).state());
    var reopened = store(home, publisher);
    assertEquals("UNCERTAIN", reopened.inspect(OWNER, plan()).state());
    assertEquals("APPFORGE_PUBLISH_ALREADY_ATTEMPTED",
        assertThrows(IOException.class, () -> reopened.submit(OWNER, plan(), true)).getMessage());
  }

  private static AppForgePublishStore store(File home, AppForgeClawHubPublisher publisher) {
    return new AppForgePublishStore(home, new JvmBackupFileSystem(), new AppForgePublishStore.TokenCipher() {
      @Override public String encrypt(String token) { assertEquals(TOKEN, token); return "ciphertext"; }
      @Override public String decrypt(String encrypted) { assertEquals("ciphertext", encrypted); return TOKEN; }
    }, publisher);
  }

  private static AppForgeClawHubPublisher.Response json(String body) {
    return new AppForgeClawHubPublisher.Response(200, body.getBytes(StandardCharsets.UTF_8));
  }

  private static AppForgePublishPlan plan() throws IOException {
    return AppForgePublishPlan.dryRun(draft(), AppForgeSkillComposer.Format.COMBINED, "1.0.0");
  }

  private static AppForgeSkillComposer.Draft draft() throws IOException {
    return AppForgeSkillComposer.render("a".repeat(64), "b".repeat(64));
  }
}
