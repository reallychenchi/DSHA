package com.deepseekharness.app.appforge;

import android.content.Context;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.appforge.AppForgeHarnessInstall.RuntimeResult;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.BackupJson;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import com.deepseekharness.app.util.SensitiveData;
import com.deepseekharness.app.util.AppForgeText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 只从完成签名验证的受管任务生成发布草稿。 */
@RequiresApi(30)
public final class AppForgeSkillComposer {
  private static final int RECORD_LIMIT = 16 * 1024;
  private static final int APK_LIMIT = 8 * 1024 * 1024;
  private static final String SKILL = "SKILL.md";
  static final String AD_SKILL = "appforge-owned-ad-recipe";
  static final String LABEL_SKILL = "appforge-owned-label-recipe";
  private static final String AD_RECIPE_ID = "owned-fixture-ad-off";
  private static final String LABEL_RECIPE_ID = "owned-fixture-label";
  private static final String AD_RECIPE = "recipes/" + AD_RECIPE_ID + ".json";
  private static final String LABEL_RECIPE = "recipes/" + LABEL_RECIPE_ID + ".json";
  private static final String OUTPUT = "harness-output";
  private static final String EDITS = "draft-edits.json";
  private static final String GENERATOR = "generator";
  private static final String MODEL_FACTS_SHA = "modelFactsSha256";
  private static final String MODEL_GENERATOR = "deepseek";
  public static final int MAX_NOTES_BYTES = 4096;
  public static final int MAX_RECIPE_TITLE = 128;
  private static final Pattern PRIVATE_PATH =
      Pattern.compile("(?i)(?:/data/|/root/|/home/|/Users/|/storage/|/sdcard/|[A-Z]:\\\\)");
  private final Path tasks;
  private final AppForgeHarnessInstall install;
  private final Context context;

  public enum Format { SKILL, RECIPE, COMBINED }

  public record Edits(String notes, String recipeTitle, String modelFactsSha) {
    public Edits(String notes, String recipeTitle) { this(notes, recipeTitle, ""); }
    private static final Edits EMPTY = new Edits("", "");
    public boolean fromModel() { return !modelFactsSha.isEmpty(); }
  }

  public record ModelSeed(UUID task, Draft draft, String factsJson, String factsSha) {}

  public record Draft(String skill, String recipe, RuntimeResult manualObservation, Edits edits,
      AppForgeHarnessJob.Change change, String recipePath) {
    public Draft(String skill, String recipe, RuntimeResult manualObservation, Edits edits,
        AppForgeHarnessJob.Change change) {
      this(skill, recipe, manualObservation, edits, change,
          change == AppForgeHarnessJob.Change.LABEL ? LABEL_RECIPE : AD_RECIPE);
    }
    public boolean structured() { return change == null; }
    public Draft(String skill, String recipe) {
      this(skill, recipe, null);
    }

    public Draft(String skill, String recipe, RuntimeResult manualObservation) {
      this(skill, recipe, manualObservation, Edits.EMPTY, AppForgeHarnessJob.Change.AD);
    }

    Draft withEdits(Edits value) throws IOException {
      String text = value.notes().replace("\r\n", "\n").replace('\r', '\n');
      String title = AppForgeText.strip(value.recipeTitle());
      if (text.getBytes(StandardCharsets.UTF_8).length > MAX_NOTES_BYTES
          || text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')
          || title.length() > MAX_RECIPE_TITLE || title.codePoints().anyMatch(Character::isISOControl))
        throw new IOException("APPFORGE_DRAFT_EDIT_FORMAT");
      if (value.fromModel() && (!value.modelFactsSha().matches("[a-f0-9]{64}") || AppForgeText.isBlank(text)))
        throw new IOException("APPFORGE_DRAFT_EDIT_FORMAT");
      scanText(text);
      scanText(title);
      String content = recipe;
      if (!title.isEmpty()) {
        var fields = BackupJson.read(recipe.getBytes(StandardCharsets.UTF_8), RECORD_LIMIT);
        fields.put("title", title);
        content = recipeJson(fields);
      }
      var draft = new Draft(skill, content, manualObservation,
          new Edits(AppForgeText.isBlank(text) ? "" : text, title, value.modelFactsSha()), change, recipePath);
      scan(draft.files(Format.COMBINED));
      return draft;
    }

    public Map<String, String> files(Format format) {
      var files = new LinkedHashMap<String, String>();
      if (format != Format.RECIPE)
        files.put(SKILL, edits.notes().isEmpty() ? skill : skill
            + (edits.fromModel() ? "\n## DeepSeek notes\n\n" : "\n## User notes\n\n") + edits.notes() + "\n");
      if (format != Format.SKILL)
        files.put(recipePath, recipe);
      return java.util.Collections.unmodifiableMap(files);
    }

    public byte[] zip(Format format) throws IOException {
      var files = files(format);
      scan(files);
      var bytes = new ByteArrayOutputStream();
      try (var zip = new ZipOutputStream(bytes)) {
        for (var file : files.entrySet()) {
          var entry = new ZipEntry(file.getKey());
          entry.setTime(0);
          zip.putNextEntry(entry);
          zip.write(file.getValue().getBytes(StandardCharsets.UTF_8));
          zip.closeEntry();
        }
      }
      return bytes.toByteArray();
    }
  }

  public AppForgeSkillComposer(Context context) throws IOException {
    this.context = context.getApplicationContext();
    tasks = AppForgeApkStore.taskDirectory(context.getNoBackupFilesDir().getCanonicalFile());
    install = new AppForgeHarnessInstall(context);
  }

  public List<UUID> completedTasks() throws IOException {
    if (!Files.isDirectory(tasks, LinkOption.NOFOLLOW_LINKS)) return List.of();
    var result = new ArrayList<UUID>();
    try (var entries = Files.list(tasks)) {
      for (Path path : entries.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new)) {
        String name = path.getFileName().toString();
        if (!name.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) continue;
        boolean general = Files.isRegularFile(path.resolve(AppForgeGeneralJob.STATE), LinkOption.NOFOLLOW_LINKS);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
            || !Files.isRegularFile(path.resolve(OUTPUT).resolve(general ? "signed.apk" : "signed.sha256"), LinkOption.NOFOLLOW_LINKS)
            || !Files.isRegularFile(path.resolve(OUTPUT).resolve(AppForgeHarnessJob.APPROVED_PLAN), LinkOption.NOFOLLOW_LINKS))
          continue;
        if (general && new AppForgeHarnessJob(context).readHistory(UUID.fromString(name)).latest().phase()
            != AppForgeHarnessHistory.Phase.READY_TO_INSTALL) continue;
        result.add(UUID.fromString(name));
        if (result.size() == 128) break;
      }
    }
    return List.copyOf(result);
  }

  public Draft compose(UUID id) throws Exception {
    return composeBase(id).withEdits(readEdits(tasks.resolve(id.toString())));
  }

  private Draft composeBase(UUID id) throws Exception {
    Path task = tasks.resolve(id.toString());
    if (AppForgeGeneralJob.isGeneral(task)) return new AppForgeStructuredSkillComposer(context).compose(id);
    Path result = task.resolve(OUTPUT);
    if (!Files.isDirectory(task, LinkOption.NOFOLLOW_LINKS)
        || !Files.isDirectory(result, LinkOption.NOFOLLOW_LINKS))
      throw new IOException("APPFORGE_DRAFT_TASK_INCOMPLETE");
    var metadata = BackupJson.read(read(task.resolve("task.json"), RECORD_LIMIT), RECORD_LIMIT);
    byte[] planBytes = read(result.resolve(AppForgeHarnessJob.APPROVED_PLAN), RECORD_LIMIT);
    var plan = BackupJson.read(planBytes, RECORD_LIMIT);
    String inputSha = BackupJson.string(metadata, "sha256");
    String signer = signer(metadata.get("signerSha256"));
    String decision = new String(read(task.resolve("harness-decision"), 128), StandardCharsets.UTF_8);
    Path original = task.resolve("input/base.apk"), signed = result.resolve("signed.apk");
    Path unsigned = result.resolve("unsigned.apk");
    String outputSha = new String(read(result.resolve("signed.sha256"), 64), StandardCharsets.UTF_8);
    String recipe = BackupJson.string(plan, "recipe"), target = BackupJson.string(plan, "targetPackage");
    var change = AppForgeHarnessJob.LABEL_TARGET.equals(target)
        ? AppForgeHarnessJob.Change.LABEL : AppForgeHarnessJob.Change.AD;
    if (!id.toString().equals(metadata.get("taskId"))
        || !AppForgeHarnessJob.SOURCE.equals(metadata.get("packageName"))
        || !Long.valueOf(AppForgeHarnessJob.FIXTURE_VERSION).equals(metadata.get("versionCode"))
        || !"EXTRACTED".equals(metadata.get("state"))
        || !AppForgeHarnessJob.SOURCE.equals(plan.get("sourcePackage"))
        || !change.matches(recipe, target, plan.get("resource"), plan.get("before"), plan.get("after"))
        || !inputSha.equals(plan.get("inputSha"))
        || !decision.equals("APPROVED\n" + AppForgeFixturePatch.digest(planBytes))
        || !inputSha.equals(AppForgeFixturePatch.digest(read(original, APK_LIMIT)))
        || !outputSha.equals(AppForgeFixturePatch.digest(read(signed, APK_LIMIT))))
      throw new IOException("APPFORGE_DRAFT_EVIDENCE_MISMATCH");
    AppForgeSigning.verifyHarnessDraftSource(original, signer, unsigned, signed, target);
    return render(signer, inputSha, observationForArtifact(install.currentForRuntime(id), target, outputSha), change);
  }

  public Draft saveEdits(UUID id, Edits expected, Edits value) throws Exception {
    synchronized (AppForgeSkillComposer.class) {
      var task = tasks.resolve(id.toString());
      var current = readEdits(task);
      if (!current.equals(expected)) throw new IOException("APPFORGE_DRAFT_CHANGED");
      return writeEdits(task, composeBase(id), current, value);
    }
  }

  /** 只选取已核验的操作和验证事实；旧笔记、任务身份、APK 与私密路径不进入请求。 */
  public ModelSeed prepareModelSeed(UUID id) throws Exception {
    return modelSeed(id, compose(id));
  }

  static ModelSeed modelSeed(UUID id, Draft draft) throws IOException {
    var recipe = BackupJson.read(draft.recipe().getBytes(StandardCharsets.UTF_8), RECORD_LIMIT);
    if (draft.structured()) {
      var parsed = com.deepseekharness.app.util.AppForgeStructuredRecipe.read(draft.recipe().getBytes(StandardCharsets.UTF_8));
      String facts = new String(BackupJson.write(new java.util.TreeMap<>(Map.of("schemaVersion", 2,
          "sourcePackage", parsed.packageName(), "versionCodes", parsed.versions(),
          "operations", parsed.operations().stream().map(com.deepseekharness.app.util.AppForgeStructuredRecipe.Operation::fields)
              .collect(java.util.stream.Collectors.toList()),
          "recipeToolVersions", recipe.get("toolVersions"), "validation", recipe.get("validation"))), RECORD_LIMIT), StandardCharsets.UTF_8);
      return new ModelSeed(id, draft, facts, AppForgeFixturePatch.digest(facts.getBytes(StandardCharsets.UTF_8)));
    }
    String facts = new String(BackupJson.write(new java.util.TreeMap<>(Map.of(
        "sourcePackage", AppForgeHarnessJob.SOURCE, "versionCodes", List.of(AppForgeHarnessJob.FIXTURE_VERSION),
        "resource", draft.change().resource, "before", draft.change().before, "after", draft.change().after,
        "recipeToolVersions", recipe.get("toolVersions"), "validation", recipe.get("validation"))), RECORD_LIMIT),
        StandardCharsets.UTF_8);
    return new ModelSeed(id, draft, facts, AppForgeFixturePatch.digest(facts.getBytes(StandardCharsets.UTF_8)));
  }

  public Draft previewModel(ModelSeed expected, String notes, String title) throws Exception {
    var current = prepareModelSeed(expected.task());
    requireSameSeed(expected, current);
    return current.draft().withEdits(new Edits(notes, title, expected.factsSha()));
  }

  public Draft saveModel(ModelSeed expected, String notes, String title) throws Exception {
    synchronized (AppForgeSkillComposer.class) {
      var current = prepareModelSeed(expected.task());
      requireSameSeed(expected, current);
      return writeEdits(tasks.resolve(expected.task().toString()), current.draft(), current.draft().edits(),
          new Edits(notes, title, expected.factsSha()));
    }
  }

  static void requireSameSeed(ModelSeed expected, ModelSeed current) throws IOException {
    if (!expected.task().equals(current.task()) || !expected.factsSha().equals(current.factsSha())
        || !expected.factsJson().equals(current.factsJson())
        || !expected.draft().edits().equals(current.draft().edits()))
      throw new IOException("APPFORGE_DRAFT_CHANGED");
  }

  private Draft writeEdits(Path task, Draft base, Edits current, Edits value) throws Exception {
    var changed = base.withEdits(value);
    if (!changed.edits().equals(current)) {
      var fs = new AndroidBackupFileSystem();
      var fields = new java.util.TreeMap<String, Object>(Map.of(
          "notes", changed.edits().notes(), "recipeTitle", changed.edits().recipeTitle()));
      if (changed.edits().fromModel()) {
        fields.put(GENERATOR, MODEL_GENERATOR);
        fields.put(MODEL_FACTS_SHA, changed.edits().modelFactsSha());
      }
      try {
        fs.atomic(task.toFile(), EDITS, BackupJson.write(fields, RECORD_LIMIT));
      } catch (IOException failure) {
        throw new IOException("APPFORGE_DRAFT_STORAGE", failure);
      }
    }
    return changed;
  }

  private static Edits readEdits(Path task) throws IOException {
    var fs = new AndroidBackupFileSystem();
    var file = fs.child(task.toFile(), EDITS);
    if (fs.stat(file).type.equals("MISSING")) file = fs.child(task.toFile(), EDITS + ".previous");
    if (fs.stat(file).type.equals("MISSING")) return Edits.EMPTY;
    var record = BackupJson.read(fs.small(file, RECORD_LIMIT), RECORD_LIMIT);
    String factsSha = "";
    if (record.containsKey(GENERATOR) || record.containsKey(MODEL_FACTS_SHA)) {
      factsSha = BackupJson.string(record, MODEL_FACTS_SHA);
      if (!MODEL_GENERATOR.equals(record.get(GENERATOR)) || !factsSha.matches("[a-f0-9]{64}"))
        throw new IOException("APPFORGE_DRAFT_EDIT_FORMAT");
    }
    return new Edits(BackupJson.string(record, "notes"), BackupJson.string(record, "recipeTitle"), factsSha);
  }

  static RuntimeResult observationForArtifact(AppForgeHarnessInstall.Receipt receipt, String target,
      String outputSha) {
    if (receipt == null || receipt.outcome() != AppForgeHarnessInstall.Outcome.INSTALLED
        || receipt.runtimeCheck() == null || !target.equals(receipt.targetPackage())
        || !outputSha.equals(receipt.expected())) return null;
    return receipt.runtimeCheck().result();
  }

  static Draft render(String signer, String inputSha) throws IOException {
    return render(signer, inputSha, null);
  }

  static Draft render(String signer, String inputSha, RuntimeResult observation) throws IOException {
    return render(signer, inputSha, observation, AppForgeHarnessJob.Change.AD);
  }

  static Draft render(String signer, String inputSha, RuntimeResult observation, AppForgeHarnessJob.Change change)
      throws IOException {
    if (!signer.matches("[a-f0-9]{64}") || !inputSha.matches("[a-f0-9]{64}"))
      throw new IOException("APPFORGE_DRAFT_EVIDENCE_MISMATCH");
    boolean label = change == AppForgeHarnessJob.Change.LABEL;
    String skill = """
        ---
        name: %s
        description: Review and apply an authorized AppForge fixture recipe through the managed APK tools.
        ---

        Executor: %s

        Use the AppForge app detail to match an enabled Recipe to the installed app.
        Run appforge_analyze_apk on the staged copy and check its identity and resource preconditions.
        Show the plan and wait for explicit approval before appforge_build_apk.
        Use the host signer and Android installer. Keep the original app installed.
        %s
        """.formatted(label ? LABEL_SKILL : AD_SKILL, change.recipe, label
            ? "Confirm launch and check the new launcher label on the device before claiming an effect."
            : "Confirm launch and compare the article and banner on the device before claiming an effect.");
    var target = fields(Map.of("packageName", AppForgeHarnessJob.SOURCE, "versionCodes", List.of(AppForgeHarnessJob.FIXTURE_VERSION),
        "originalSignerSha256", signer, "apkSha256", inputSha, "apkStructure", "single-apk"));
    var recipe = new LinkedHashMap<String, Object>();
    recipe.put("schemaVersion", 1);
    recipe.put("id", label ? LABEL_RECIPE_ID : AD_RECIPE_ID);
    recipe.put("title", label ? "Rename the owned fixture" : "Disable the owned fixture banner");
    recipe.put("target", target);
    recipe.put("requiredTools", List.of("jadx", "apktool", "aapt2", "apksig"));
    recipe.put("toolVersions", fields(AppForgeToolchain.RECIPE_TOOL_VERSIONS));
    recipe.put("preconditions", List.of(fields(Map.of("type", label ? "manifest-label-equals" : "bool-resource-equals",
        "resource", change.resource, "value", change.before))));
    recipe.put("operations", List.of(fields(Map.of("type", label ? AppForgeRecipe.LABEL : AppForgeRecipe.AD_FLAG,
        "resource", change.resource, "from", change.before, "to", change.after))));
    recipe.put("postconditions", List.of(Map.of("type", "apk-signature-valid"),
        fields(Map.of("type", "launch-smoke-test", "manualAllowed", true))));
    var validation = new java.util.TreeMap<String, Object>();
    validation.put("buildSigned", true);
    validation.put("testedDevices", observation == null ? 0 : 1);
    validation.put(label ? "labelVerified" : "adGoneVerified", observation == RuntimeResult.EFFECT_PASSED);
    if (observation != null) validation.put("manualObservation", observation.name());
    recipe.put("validation", validation);
    var draft = new Draft(skill, recipeJson(recipe), observation, Edits.EMPTY, change);
    scan(draft.files(Format.COMBINED));
    return draft;
  }

  static String recipeJson(Map<String, ?> recipe) throws IOException {
    String json = new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(recipe) + "\n";
    AppForgeRecipe.parse(json.getBytes(StandardCharsets.UTF_8));
    return json;
  }

  private static Map<String, ?> fields(Map<String, ?> values) {
    return new java.util.TreeMap<>(values);
  }

  static void scan(Map<String, String> files) throws IOException {
    for (var entry : files.entrySet()) {
      if (!SKILL.equals(entry.getKey()) && !AD_RECIPE.equals(entry.getKey()) && !LABEL_RECIPE.equals(entry.getKey())
          && !com.deepseekharness.app.util.AppForgeStructuredRecipe.generatedPath(entry.getKey()))
        throw new IOException("APPFORGE_DRAFT_SENSITIVE");
      scanText(entry.getValue());
    }
  }

  private static void scanText(String text) throws IOException {
    if (!text.equals(SensitiveData.redact(text)) || PRIVATE_PATH.matcher(text).find())
      throw new IOException("APPFORGE_DRAFT_SENSITIVE");
  }

  private static String signer(Object value) throws IOException {
    if (!(value instanceof List<?> list) || list.size() != 1 || !(list.get(0) instanceof String signer)
        || !signer.matches("[a-f0-9]{64}"))
      throw new IOException("APPFORGE_DRAFT_EVIDENCE_MISMATCH");
    return signer;
  }

  private static byte[] read(Path path, int max) throws IOException {
    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > max)
      throw new IOException("APPFORGE_DRAFT_TASK_INCOMPLETE");
    return Files.readAllBytes(path);
  }
}
