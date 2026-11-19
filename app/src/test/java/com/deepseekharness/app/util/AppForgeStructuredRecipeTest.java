package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class AppForgeStructuredRecipeTest {
  private static Map<String, Object> recipe() {
    return new LinkedHashMap<>(Map.of("schemaVersion", 2, "executor", AppForgeStructuredRecipe.EXECUTOR,
        "id", "reader-ad-off", "title", "Reader ad removal", "target", new LinkedHashMap<>(Map.of(
            "packageName", "org.appforge.samples.reader", "versionCodes", List.of(7),
            "originalSignerSha256", "a".repeat(64), "apkSha256", "b".repeat(64), "apkStructure", "single-apk")),
        "operations", List.of(method())));
  }
  private static Map<String, Object> method() {
    return new LinkedHashMap<>(Map.of("type", "boolean-method", "selector", Map.of(
        "classDescriptor", "Lorg/appforge/samples/reader/ReaderActivity;", "method", "showSponsoredCard()Z"),
        "from", true, "to", false));
  }
  private static AppForgeStructuredRecipe read(Map<String, Object> fields) throws IOException {
    return AppForgeStructuredRecipe.read(BackupJson.write(fields, AppForgeStructuredRecipe.LIMIT));
  }
  @Test public void portableSelectorRetainsVersionSevenWithoutDevicePathsOrCandidateIds() throws Exception {
    var result = read(recipe());
    assertEquals(List.of(7L), result.versions());
    assertEquals(false, result.operations().get(0).after());
    assertEquals("showSponsoredCard()Z", result.operations().get(0).selector().get("method"));
    assertFalse(result.operations().get(0).fields().containsKey("candidateId"));
    assertThrows(UnsupportedOperationException.class, () -> result.operations().get(0).selector().put("file", "/root/input"));
  }
  @Test public void rejectsCommandsFilesOutputPackagesAndTransientCandidateIds() throws Exception {
    var command = recipe(); command.put("command", "echo forbidden");
    assertThrows(IOException.class, () -> read(command));
    var row = method(); row.put("candidateId", "c".repeat(64)); var transientId = recipe(); transientId.put("operations", List.of(row));
    assertThrows(IOException.class, () -> read(transientId));
    row = method(); row.put("selector", Map.of("file", "smali/Reader.smali")); var file = recipe(); file.put("operations", List.of(row));
    assertThrows(IOException.class, () -> read(file));
    var output = recipe();
    @SuppressWarnings("unchecked") var target = (Map<String, Object>) output.get("target"); target.put("outputPackage", "org.appforge.samples.reader");
    assertThrows(IOException.class, () -> read(output));
  }
  @Test public void duplicateSelectorsNoopsAndIncorrectValueTypesAreRejected() throws Exception {
    var duplicate = recipe(); duplicate.put("operations", List.of(method(), method()));
    assertThrows(IOException.class, () -> read(duplicate));
    for (Object after : List.of(true, "false", 0)) {
      var row = method(); row.put("to", after); var fields = recipe(); fields.put("operations", List.of(row));
      assertThrows(IOException.class, () -> read(fields));
    }
  }
  @Test public void resourceSelectorsUseExactQualifiersAndAndroidLiteralValues() throws Exception {
    var fields = recipe(); fields.put("operations", List.of(Map.of("type", "resource-string", "selector",
        Map.of("name", "reader_title", "qualifier", "values-b+zh+Hans+CN"), "from", "Reader", "to", "阅读器")));
    assertEquals("阅读器", read(fields).operations().get(0).after());
    for (String bad : List.of("@string/title", "?attr/name", "two%words", "line\nnext", " bad", "bad\u00a0", "\ud800", "\udc00"))
      assertFalse(bad, AppForgeStructuredRecipe.plainString(bad));
    for (String good : List.of("", "正常文字", "\ufefftitle", "inside\u0085text", "😀"))
      assertTrue(good, AppForgeStructuredRecipe.plainString(good));
  }
  @Test public void boundsVersionListSelectorsAndOperationCount() throws Exception {
    for (List<?> versions : List.of(List.of(7, 7), List.of(-1), List.of(9_007_199_254_740_992L), List.of())) {
      var fields = recipe();
      @SuppressWarnings("unchecked") var target = (Map<String, Object>) fields.get("target"); target.put("versionCodes", versions);
      assertThrows(IOException.class, () -> read(fields));
    }
    var fields = recipe(); fields.put("operations", java.util.Collections.nCopies(9, method()));
    assertThrows(IOException.class, () -> read(fields));
  }
}
