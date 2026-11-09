package com.deepseekharness.app.appforge;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import androidx.annotation.RequiresApi;
import com.deepseekharness.app.util.AppForgeFixturePatch;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** 任务历史与审批。Sprint 1 的固定资源补丁只在私有工作目录产出未签名 APK。 */
@RequiresApi(30)
public final class AppForgePatchStore implements AutoCloseable {
  public record Plan(
      UUID taskId, String digest, String review, String state, String output, String outputSha) {}

  private static final Object LOCK = new Object();
  private static final String READY = "PLAN_READY";
  private static final String APPROVED = "APPROVED";
  private static final String PATCHING = "PATCHING";
  private static final String PATCHED = "PATCHED";
  private static final String CANCELLED = "CANCELLED";
  private static final String FAILED = "FAILED";
  private static final int MAX_FIXTURE_BYTES = 64 * 1024;
  private static final String PLAN_DIGEST = AppForgeFixturePatch.digest(String.join("\n",
      "fixture-text-v1", AppForgeFixturePatch.PACKAGE, AppForgeFixturePatch.INPUT_SHA,
      AppForgeFixturePatch.RESOURCE, AppForgeFixturePatch.BEFORE, AppForgeFixturePatch.AFTER)
      .getBytes(StandardCharsets.UTF_8));

  private final Path tasks;
  private final Database database;

  public AppForgePatchStore(Context context) throws IOException {
    tasks = AppForgeApkStore.taskDirectory(context);
    Files.createDirectories(tasks.getParent());
    database = new Database(context, tasks.resolveSibling("modifications.db"));
  }

  public List<UUID> eligibleTasks() throws IOException {
    var result = new ArrayList<UUID>();
    if (!Files.isDirectory(tasks, LinkOption.NOFOLLOW_LINKS)) return result;
    try (var entries = Files.newDirectoryStream(tasks)) {
      for (Path path : entries) {
        String name = path.getFileName().toString();
        if (!name.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
            || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
        UUID id = UUID.fromString(name);
        if (metadataMatches(id)) result.add(id);
      }
    }
    result.sort(UUID::compareTo);
    return result;
  }

  public Plan prepare(UUID id) throws IOException {
    synchronized (LOCK) {
      if (!metadataMatches(id)) throw new IOException("APPFORGE_PATCH_TASK_UNSUPPORTED");
      AppForgeFixturePatch.verifyInput(input(id));
      SQLiteDatabase db = database.getWritableDatabase();
      Plan current = lookup(db, id);
      if (current == null) return transition(db, id, null, READY, null, null, null);
      if (!PLAN_DIGEST.equals(current.digest())) throw new IOException("APPFORGE_PATCH_PLAN_CHANGED");
      if (APPROVED.equals(current.state()) || PATCHING.equals(current.state())) {
        current = transition(db, id, current, FAILED, null, null, "APPFORGE_PATCH_INTERRUPTED");
      }
      if (CANCELLED.equals(current.state()) || FAILED.equals(current.state()))
        return transition(db, id, current, READY, null, null, null);
      if (PATCHED.equals(current.state())) verifyOutput(current);
      return current;
    }
  }

  public void cancel(Plan plan) throws IOException {
    synchronized (LOCK) {
      verifyReview(plan);
      transition(database.getWritableDatabase(), plan.taskId(), plan, CANCELLED, null, null, null);
    }
  }

  public Plan approveAndApply(Plan plan) throws IOException {
    synchronized (LOCK) {
      verifyReview(plan);
      UUID id = plan.taskId();
      SQLiteDatabase db = database.getWritableDatabase();
      Plan approved = transition(db, id, plan, APPROVED, null, null, null);
      Plan running = transition(db, id, approved, PATCHING, null, null, null);
      Path attempt = null;
      try {
        byte[] input = input(id);
        Path work = tasks.resolve(id.toString()).resolve("work");
        Files.createDirectories(work);
        if (!Files.isDirectory(work, LinkOption.NOFOLLOW_LINKS))
          throw new IOException("APPFORGE_PATCH_WORK_UNAVAILABLE");
        attempt = Files.createTempFile(work, ".patch-", ".apk");
        try (var destination = Files.newOutputStream(attempt)) {
          AppForgeFixturePatch.writeUnsigned(input, destination);
        }
        try (var file = FileChannel.open(attempt, StandardOpenOption.WRITE)) {
          file.force(true);
        }
        String sha = AppForgeFixturePatch.digest(Files.readAllBytes(attempt));
        AppForgeFixturePatch.verifyInput(input(id));
        Path output = work.resolve("unsigned-" + UUID.randomUUID() + ".apk");
        Files.move(attempt, output, StandardCopyOption.ATOMIC_MOVE);
        return transition(db, id, running, PATCHED, "work/" + output.getFileName(), sha, null);
      } catch (IOException | RuntimeException failure) {
        recordFailure(db, running, attempt, failure);
        throw failure;
      }
    }
  }

  private static void verifyReview(Plan plan) throws IOException {
    if (!READY.equals(plan.state()) || !PLAN_DIGEST.equals(plan.digest()))
      throw new IOException("APPFORGE_PATCH_APPROVAL_MISMATCH");
  }

  private void verifyOutput(Plan plan) throws IOException {
    if (plan.output() == null || !plan.output().matches("work/unsigned-[0-9a-f-]{36}\\.apk"))
      throw new IOException("APPFORGE_PATCH_OUTPUT_MISMATCH");
    Path output = tasks.resolve(plan.taskId().toString()).resolve(plan.output());
    if (!Files.isDirectory(output.getParent(), LinkOption.NOFOLLOW_LINKS)
        || !Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS) || Files.size(output) > MAX_FIXTURE_BYTES
        || !AppForgeFixturePatch.digest(Files.readAllBytes(output)).equals(plan.outputSha()))
      throw new IOException("APPFORGE_PATCH_OUTPUT_MISMATCH");
  }

  private static void recordFailure(SQLiteDatabase db, Plan running, Path attempt, Exception failure) {
    try {
      if (attempt != null) Files.deleteIfExists(attempt);
    } catch (IOException cleanup) {
      failure.addSuppressed(cleanup);
    }
    try {
      String message = failure.getMessage();
      String code = message != null && message.matches("APPFORGE_[A-Z_]+")
          ? message : "APPFORGE_PATCH_FAILED";
      transition(db, running.taskId(), running, FAILED, null, null, code);
    } catch (IOException | RuntimeException record) {
      failure.addSuppressed(record);
    }
  }

  private byte[] input(UUID id) throws IOException {
    Path task = tasks.resolve(id.toString());
    Path directory = task.resolve("input");
    Path apk = directory.resolve("base.apk");
    if (!Files.isDirectory(task, LinkOption.NOFOLLOW_LINKS)
        || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
        || !Files.isRegularFile(apk, LinkOption.NOFOLLOW_LINKS) || Files.size(apk) > MAX_FIXTURE_BYTES)
      throw new IOException("APPFORGE_PATCH_INPUT_MISMATCH");
    return Files.readAllBytes(apk);
  }

  private boolean metadataMatches(UUID id) throws IOException {
    Path file = tasks.resolve(id.toString()).resolve("task.json");
    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 16384) return false;
    try {
      var json = new JSONObject(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
      return id.toString().equals(json.optString("taskId"))
          && "EXTRACTED".equals(json.optString("state"))
          && AppForgeFixturePatch.PACKAGE.equals(json.optString("packageName"))
          && AppForgeFixturePatch.INPUT_SHA.equals(json.optString("sha256"));
    } catch (JSONException invalid) {
      return false;
    }
  }

  private static Plan lookup(SQLiteDatabase db, UUID id) {
    try (var row = db.query("patches", new String[] {"digest", "review", "state", "output", "output_sha"},
        "id=?", new String[] {id.toString()}, null, null, null)) {
      return row.moveToFirst()
          ? new Plan(id, row.getString(0), row.getString(1), row.getString(2), row.getString(3),
              row.getString(4)) : null;
    }
  }

  private static Plan transition(SQLiteDatabase db, UUID id, Plan expected, String next,
      String output, String sha, String error) throws IOException {
    String key = id.toString();
    var values = new ContentValues();
    values.put("id", key);
    values.put("digest", PLAN_DIGEST);
    String review = READY.equals(next) ? UUID.randomUUID().toString() : expected.review();
    values.put("review", review);
    values.put("state", next);
    values.put("output", output);
    values.put("output_sha", sha);
    db.beginTransaction();
    try {
      if (expected == null) db.insertOrThrow("patches", null, values);
      else if (db.update("patches", values, "id=? AND state=? AND digest=? AND review=?",
          new String[] {key, expected.state(), PLAN_DIGEST, expected.review()}) != 1)
        throw new IOException("APPFORGE_PATCH_STATE_CHANGED");
      var event = new ContentValues();
      event.put("task_id", key);
      event.put("state", next);
      event.put("error", error);
      event.put("time_ms", System.currentTimeMillis());
      db.insertOrThrow("patch_events", null, event);
      db.setTransactionSuccessful();
      return new Plan(id, PLAN_DIGEST, review, next, output, sha);
    } finally {
      db.endTransaction();
    }
  }

  @Override
  public void close() {
    database.close();
  }

  private static final class Database extends SQLiteOpenHelper {
    Database(Context context, Path file) {
      super(context, file.toString(), null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
      db.execSQL("CREATE TABLE patches (id TEXT PRIMARY KEY, digest TEXT NOT NULL, review TEXT NOT NULL, "
          + "state TEXT NOT NULL, output TEXT, output_sha TEXT)");
      db.execSQL("CREATE TABLE patch_events (seq INTEGER PRIMARY KEY, task_id TEXT NOT NULL, "
          + "state TEXT NOT NULL, error TEXT, time_ms INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
      throw new IllegalStateException("APPFORGE_PATCH_SCHEMA_UNSUPPORTED");
    }
  }
}
