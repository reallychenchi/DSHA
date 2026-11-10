package com.deepseekharness.app.appforge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.IOException;
import java.util.List;
import org.junit.Test;

public class AppForgeApkSetInspectorTest {
  private static final String PACKAGE = "cn.appforge.splitfixture";
  private static final List<String> SIGNERS = List.of("a".repeat(64));
  private static final AppForgeApkSetInspector.Component BASE = part("", false, "");
  private static final AppForgeApkSetInspector.Component ALPHA = part("alpha", true, "");

  @Test
  public void acceptsOneBaseWithMatchingFeatureAndConfiguration() throws Exception {
    var config = part("alpha.config", false, "alpha");
    var result = AppForgeApkSetInspector.combine(List.of(config, BASE, ALPHA));
    assertEquals(PACKAGE, result.packageName());
    assertEquals(1L, result.versionCode());
    assertEquals(SIGNERS, result.signerSha256());
    assertEquals(List.of("alpha", "alpha.config"), result.splits());
  }

  @Test
  public void rejectsMissingOrConflictingComponents() {
    rejected("APPFORGE_APKSET_BASE_OR_SPLIT_MISSING", List.of(ALPHA));
    rejected("APPFORGE_APKSET_DUPLICATE", List.of(BASE, BASE, ALPHA));
    rejected("APPFORGE_APKSET_DUPLICATE", List.of(BASE, ALPHA, ALPHA));
    rejected("APPFORGE_APKSET_IDENTITY_MISMATCH", List.of(BASE,
        new AppForgeApkSetInspector.Component(PACKAGE, 2L, SIGNERS, "alpha", true, "")));
    rejected("APPFORGE_APKSET_IDENTITY_MISMATCH", List.of(BASE,
        new AppForgeApkSetInspector.Component(PACKAGE, 1L, List.of("b".repeat(64)), "alpha", true, "")));
  }

  @Test
  public void rejectsMissingDependencyAndCycles() {
    rejected("APPFORGE_APKSET_DEPENDENCY", List.of(BASE, part("config", false, "missing")));
    rejected("APPFORGE_APKSET_DEPENDENCY", List.of(BASE, part("alpha", true, "beta")));
    rejected("APPFORGE_APKSET_DEPENDENCY", List.of(BASE, part("alpha", true, "beta"),
        part("beta", true, "alpha")));
  }

  private static AppForgeApkSetInspector.Component part(String name, boolean feature, String dependency) {
    return new AppForgeApkSetInspector.Component(PACKAGE, 1L, SIGNERS, name, feature, dependency);
  }

  private static void rejected(String code, List<AppForgeApkSetInspector.Component> parts) {
    assertEquals(code, assertThrows(IOException.class, () -> AppForgeApkSetInspector.combine(parts)).getMessage());
  }
}
