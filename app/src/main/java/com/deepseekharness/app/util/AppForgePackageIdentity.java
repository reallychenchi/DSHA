package com.deepseekharness.app.util;

import java.io.IOException;

/** 共存身份由已校验原包计算，模型不能指定覆盖目标。 */
public final class AppForgePackageIdentity {
  public static final String SUFFIX = ".appforge";
  private static final int MAX_LENGTH = 255;
  private AppForgePackageIdentity() {}

  public static boolean valid(String value) {
    return value != null && value.length() <= MAX_LENGTH
        && value.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+");
  }

  public static String coexist(String source) throws IOException {
    if (!valid(source) || source.length() + SUFFIX.length() > MAX_LENGTH)
      throw new IOException("APPFORGE_COEXIST_PACKAGE_UNSUPPORTED");
    return source + SUFFIX;
  }
}
