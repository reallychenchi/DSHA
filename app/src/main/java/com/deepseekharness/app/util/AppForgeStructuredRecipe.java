package com.deepseekharness.app.util;

import com.deepseekharness.app.backup.BackupJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 可移植 Recipe v2：只保存逻辑选择器，不携带设备路径、临时候选编号或可执行代码。 */
public record AppForgeStructuredRecipe(String id, String title, String packageName,
    List<Long> versions, String signer, String apkSha, List<Operation> operations) {
  public static final int LIMIT = 16 * 1024;
  public static final String EXECUTOR = AppForgeStructuredPlan.RECIPE;
  public static final String GENERATED_PREFIX = "appforge-structured-";
  private static final String INVALID = "APPFORGE_RECIPE_FORMAT";
  private static final Set<String> REQUIRED = Set.of("schemaVersion", "executor", "id", "title", "target", "operations");
  private static final Set<String> ALLOWED = Set.of("schemaVersion", "executor", "id", "title", "target", "operations",
      "requiredTools", "toolVersions", "validation");

  public record Operation(String type, Map<String, String> selector, Object before, Object after) {
    public Operation { selector = Map.copyOf(selector); }
    public Map<String, Object> fields() {
      return new TreeMap<>(Map.of("type", type, "selector", new TreeMap<>(selector), "from", before, "to", after));
    }
    String selectorKey() throws IOException {
      return new String(BackupJson.write(new TreeMap<>(Map.of("type", type, "selector", new TreeMap<>(selector))), LIMIT),
          StandardCharsets.UTF_8);
    }
  }

  public static boolean generatedPath(String path) {
    return path.matches("recipes/" + GENERATED_PREFIX + "[a-f0-9]{12}-[a-f0-9]{12}\\.json");
  }

  public static AppForgeStructuredRecipe read(byte[] bytes) throws IOException {
    var json = BackupJson.read(bytes, LIMIT);
    if (!json.keySet().containsAll(REQUIRED) || !ALLOWED.containsAll(json.keySet())
        || BackupJson.number(json, "schemaVersion") != 2 || !EXECUTOR.equals(json.get("executor"))) throw invalid();
    String id = BackupJson.string(json, "id"), title = BackupJson.string(json, "title");
    if (!id.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || id.length() > 64 || title.length() > 128
        || AppForgeText.isBlank(title) || title.codePoints().anyMatch(Character::isISOControl)) throw invalid();
    var target = object(json.get("target"));
    if (!target.keySet().equals(Set.of("packageName", "versionCodes", "originalSignerSha256", "apkSha256", "apkStructure"))
        || !"single-apk".equals(target.get("apkStructure"))) throw invalid();
    String pkg = BackupJson.string(target, "packageName"), signer = BackupJson.string(target, "originalSignerSha256"),
        apkSha = BackupJson.string(target, "apkSha256");
    AppForgePackageIdentity.coexist(pkg);
    if (!signer.matches("[a-f0-9]{64}") || !apkSha.matches("[a-f0-9]{64}")
        || !(target.get("versionCodes") instanceof List<?> codes) || codes.isEmpty() || codes.size() > 32) throw invalid();
    var versions = new ArrayList<Long>();
    for (Object code : codes) {
      if (!(code instanceof Long number) || number < 0 || number > 9_007_199_254_740_991L || versions.contains(number))
        throw invalid();
      versions.add(number);
    }
    if (!(json.get("operations") instanceof List<?> changes) || changes.isEmpty() || changes.size() > 8) throw invalid();
    var operations = new ArrayList<Operation>();
    var seen = new HashSet<String>();
    for (Object item : changes) {
      var row = object(item);
      if (!row.keySet().equals(Set.of("type", "selector", "from", "to"))) throw invalid();
      String type = BackupJson.string(row, "type");
      var selector = object(row.get("selector"));
      Object before = row.get("from"), after = row.get("to");
      Map<String, String> identity;
      if (type.equals("boolean-method")) {
        if (!selector.keySet().equals(Set.of("classDescriptor", "method"))
            || !(before instanceof Boolean) || !(after instanceof Boolean)) throw invalid();
        String cls = BackupJson.string(selector, "classDescriptor"), method = BackupJson.string(selector, "method");
        if (!cls.startsWith("L") || !cls.endsWith(";") || cls.length() < 3 || cls.length() > 4096
            || !StandardCharsets.UTF_8.newEncoder().canEncode(cls) || !StandardCharsets.UTF_8.newEncoder().canEncode(method)
            || cls.substring(1, cls.length() - 1).indexOf(';') >= 0 || cls.codePoints().anyMatch(AppForgeStructuredRecipe::pythonWhitespace)
            || !method.endsWith("()Z") || method.length() <= 3 || method.length() > 4096
            || method.substring(0, method.length() - 3).codePoints().anyMatch(c -> pythonWhitespace(c) || "<>()".indexOf(c) >= 0))
          throw invalid();
        identity = Map.of("classDescriptor", cls, "method", method);
      } else if (type.equals("resource-bool") || type.equals("resource-string")) {
        if (!selector.keySet().equals(Set.of("name", "qualifier")) || !(before instanceof String b) || !(after instanceof String a))
          throw invalid();
        String name = BackupJson.string(selector, "name"), qualifier = BackupJson.string(selector, "qualifier");
        if (name.length() > 2048 || !name.matches("[A-Za-z_][A-Za-z0-9_]*")
            || qualifier.length() > 2048 || !qualifier.matches("values(?:-[A-Za-z0-9_+.-]+)?")) throw invalid();
        if (type.equals("resource-bool") ? !Set.of("true", "false").contains(b) || !Set.of("true", "false").contains(a)
            : !plainString(b) || !plainString(a)) throw invalid();
        identity = Map.of("name", name, "qualifier", qualifier);
      } else throw invalid();
      if (before.equals(after)) throw invalid();
      var operation = new Operation(type, identity, before, after);
      if (!seen.add(operation.selectorKey())) throw invalid();
      operations.add(operation);
    }
    return new AppForgeStructuredRecipe(id, title, pkg, List.copyOf(versions), signer, apkSha, List.copyOf(operations));
  }

  /** 与扫描器 plain_string 的边界一致；不依赖较新 Android 的 String.strip API。 */
  static boolean plainString(String value) {
    if (!StandardCharsets.UTF_8.newEncoder().canEncode(value) || value.getBytes(StandardCharsets.UTF_8).length > 2048
        || value.startsWith("@") || value.startsWith("?")
        || value.codePoints().anyMatch(c -> c < 32 || "\\\"'%".indexOf(c) >= 0)) return false;
    return value.isEmpty() || !pythonWhitespace(value.codePointAt(0)) && !pythonWhitespace(value.codePointBefore(value.length()));
  }

  private static boolean pythonWhitespace(int value) {
    return value >= 9 && value <= 13 || value >= 28 && value <= 32 || value == 0x85 || value == 0xa0 || value == 0x1680
        || value >= 0x2000 && value <= 0x200a || value == 0x2028 || value == 0x2029 || value == 0x202f || value == 0x205f || value == 0x3000;
  }

  @SuppressWarnings("unchecked") private static Map<String, Object> object(Object value) throws IOException {
    if (!(value instanceof Map<?, ?>)) throw invalid();
    return (Map<String, Object>) value;
  }
  private static IOException invalid() { return new IOException(INVALID); }
}
