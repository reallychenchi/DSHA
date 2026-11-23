package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppForgeApkIntegrityTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();

  private Path zip(String filename, Map<String, String> entries) throws IOException {
    Path path = temp.getRoot().toPath().resolve(filename);
    try (var output = new ZipOutputStream(Files.newOutputStream(path))) {
      for (var row : entries.entrySet()) {
        output.putNextEntry(new ZipEntry(row.getKey()));
        output.write(row.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        output.closeEntry();
      }
    }
    return path;
  }

  @Test public void payloadComparisonAcceptsMoreThanThreeMembersAndDifferentOrdering() throws Exception {
    var members = new LinkedHashMap<>(Map.of("AndroidManifest.xml", "version7", "classes.dex", "code",
        "resources.arsc", "resources", "assets/owner.txt", "owned", "classes2.dex", "extra"));
    var original = zip("before.apk", members);
    var reversed = new LinkedHashMap<String, String>();
    members.entrySet().stream().sorted(Map.Entry.<String, String>comparingByKey().reversed())
        .forEach(row -> reversed.put(row.getKey(), row.getValue()));
    AppForgeApkIntegrity.samePayload(original, zip("after.apk", reversed));
  }

  @Test public void anyChangedMissingOrAddedPayloadIsRejected() throws Exception {
    var before = zip("before.apk", Map.of("classes.dex", "good", "assets/owner.txt", "owned"));
    int i = 0;
    for (var rows : java.util.List.of(Map.of("classes.dex", "evil", "assets/owner.txt", "owned"),
        Map.of("classes.dex", "good"), Map.of("classes.dex", "good", "assets/owner.txt", "owned", "extra", "new"))) {
      var after = zip("after" + i++ + ".apk", rows);
      assertThrows(IOException.class, () -> AppForgeApkIntegrity.samePayload(before, after));
    }
  }

  @Test public void archiveTraversalAndLinksDoNotBecomeValidPayload() throws Exception {
    var traversal = zip("traversal.apk", Map.of("../outside", "data"));
    assertThrows(IOException.class, () -> AppForgeApkIntegrity.samePayload(traversal, traversal));
    Path file = temp.newFile().toPath();
    Files.writeString(file, "content");
    Path link = file.resolveSibling("linked.apk");
    Files.createSymbolicLink(link, file);
    assertThrows(IOException.class, () -> AppForgeApkIntegrity.hash(link, 100));
  }

  @Test public void hashingEnforcesActualByteBudget() throws Exception {
    Path file = temp.newFile().toPath();
    Files.writeString(file, "123456789");
    assertEquals(AppForgeFixturePatch.digest("123456789".getBytes()), AppForgeApkIntegrity.hash(file, 9));
    assertThrows(IOException.class, () -> AppForgeApkIntegrity.hash(file, 8));
  }

  @Test public void packageIdentityIsDerivedRatherThanChosenByTheModel() throws Exception {
    assertEquals("org.example.reader.appforge", AppForgePackageIdentity.coexist("org.example.reader"));
    assertThrows(IOException.class, () -> AppForgePackageIdentity.coexist("../../outside"));
    assertThrows(IOException.class, () -> AppForgePackageIdentity.coexist("a." + "b".repeat(247)));
  }

  @Test public void verifiedJarMetadataDoesNotReduceTheExistingPayloadEntryBudget() throws Exception {
    var entries = new LinkedHashMap<String, String>();
    for (int i = 0; i < 4096; i++) entries.put("assets/owned-" + i, "owned");
    Path input = zip("at-payload-limit.apk", entries);
    var metadata = java.util.Set.of("META-INF/MANIFEST.MF", "META-INF/APPFORGE.SF", "META-INF/APPFORGE.RSA");
    for (String name : metadata) entries.put(name, "signature metadata supplied only after verification");
    Path signed = zip("with-verified-metadata.apk", entries);
    AppForgeApkIntegrity.samePayload(input, signed, metadata);
    assertThrows(IOException.class, () -> AppForgeApkIntegrity.samePayload(input, signed));
    entries.put("assets/over-budget", "extra");
    Path over = zip("over-payload-budget.apk", entries);
    assertThrows(IOException.class, () -> AppForgeApkIntegrity.samePayload(over, over, metadata));
    assertThrows(IOException.class, () -> AppForgeApkIntegrity.samePayload(input, signed,
        java.util.Set.of("assets/owned-0", "META-INF/APPFORGE.SF", "META-INF/APPFORGE.RSA")));
  }
}
