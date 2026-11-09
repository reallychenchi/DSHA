package com.deepseekharness.app.util;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class AppForgeFixturePatchTest {
  @Test
  public void replacesOnlyTheExactStringPoolEntry() throws IOException {
    byte[] input = ("a\u0018\u0018" + AppForgeFixturePatch.BEFORE + "\0z")
        .getBytes(StandardCharsets.UTF_8);
    byte[] expected = ("a\u0018\u0018" + AppForgeFixturePatch.AFTER + "\0z")
        .getBytes(StandardCharsets.UTF_8);
    assertArrayEquals(expected, AppForgeFixturePatch.replace(input));
    assertTrue(new String(input, StandardCharsets.UTF_8).contains(AppForgeFixturePatch.BEFORE));
  }

  @Test
  public void rejectsMissingOrAmbiguousResourceAndUnapprovedApkBytes() {
    byte[] entry = ("\u0018\u0018" + AppForgeFixturePatch.BEFORE + "\0")
        .getBytes(StandardCharsets.UTF_8);
    var repeated = new byte[entry.length * 2];
    System.arraycopy(entry, 0, repeated, 0, entry.length);
    System.arraycopy(entry, 0, repeated, entry.length, entry.length);
    assertEquals("APPFORGE_PATCH_RESOURCE_AMBIGUOUS",
        assertThrows(IOException.class, () -> AppForgeFixturePatch.replace(repeated)).getMessage());
    assertEquals("APPFORGE_PATCH_RESOURCE_MISMATCH",
        assertThrows(IOException.class, () -> AppForgeFixturePatch.replace(new byte[0])).getMessage());
    var output = new ByteArrayOutputStream();
    assertEquals("APPFORGE_PATCH_INPUT_MISMATCH",
        assertThrows(IOException.class,
            () -> AppForgeFixturePatch.writeUnsigned(entry, output)).getMessage());
    assertEquals(0, output.size());
  }
}
