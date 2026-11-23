package com.deepseekharness.app.appforge;

import android.app.Instrumentation;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;

/** 仅调试包、同证书 QA：只核对固定工作目录的父级元数据，不读取任务或凭据正文。 */
public final class AppForgePrivatePathAudit extends Instrumentation {
  @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

  @Override public void onStart() {
    var result = new Bundle();
    try {
      File work = new File(getTargetContext().getFilesDir(), "linux/ubuntu/root/.appforge-jobs");
      var metadata = new StringBuilder();
      File current = new File("/");
      for (String component : work.getAbsolutePath().substring(1).split("/")) {
        current = new File(current, component);
        var stat = Os.lstat(current.getPath());
        metadata.append(component).append(':').append(OsConstants.S_ISLNK(stat.st_mode)
            ? "LINK" : OsConstants.S_ISDIR(stat.st_mode) ? "DIRECTORY" : "OTHER");
        if (OsConstants.S_ISLNK(stat.st_mode)) metadata.append(" -> ").append(Os.readlink(current.getPath()));
        metadata.append('\n');
      }
      result.putString("fixedPathMetadata", metadata.toString());
      result.putString("result", "READ_ONLY_METADATA_COMPLETE");
      finish(-1, result);
    } catch (Exception failure) {
      result.putString("error", failure.toString());
      finish(1, result);
    }
  }
}
