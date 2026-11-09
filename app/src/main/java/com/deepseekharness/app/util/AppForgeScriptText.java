package com.deepseekharness.app.util;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;

/** 审批界面和执行器使用同一段可完整展示的脚本。 */
public final class AppForgeScriptText {
  private static final int MAX_BYTES = 16 * 1024;

  private AppForgeScriptText() {}

  public static String decode(byte[] bytes) throws IOException {
    if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES)
      throw new IOException("APPFORGE_SCRIPT_SIZE");
    try {
      String source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
      requireValid(source);
      return source;
    } catch (CharacterCodingException invalid) {
      throw new IOException("APPFORGE_SCRIPT_TEXT", invalid);
    }
  }

  public static void requireValid(String source) throws IOException {
    if (source == null || source.isBlank() || source.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
      throw new IOException("APPFORGE_SCRIPT_SIZE");
    if (source.codePoints().anyMatch(c -> (Character.isISOControl(c) && c != '\n' && c != '\t')
        || Character.getType(c) == Character.FORMAT))
      throw new IOException("APPFORGE_SCRIPT_TEXT");
  }
}
