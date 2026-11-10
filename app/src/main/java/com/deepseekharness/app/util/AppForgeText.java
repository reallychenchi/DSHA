package com.deepseekharness.app.util;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.stream.Stream;

/** 保留 AppForge 文本处理语义，同时兼容 Android 11 的 Java API。 */
public final class AppForgeText {
  private AppForgeText() {}

  public static Stream<String> lines(String text) {
    return new BufferedReader(new StringReader(text)).lines();
  }

  public static boolean isBlank(String text) {
    return text.codePoints().allMatch(Character::isWhitespace);
  }

  public static String strip(String text) {
    int start = 0;
    int end = text.length();
    while (start < end && Character.isWhitespace(text.codePointAt(start)))
      start += Character.charCount(text.codePointAt(start));
    while (end > start && Character.isWhitespace(text.codePointBefore(end)))
      end -= Character.charCount(text.codePointBefore(end));
    return text.substring(start, end);
  }
}
