package com.deepseekharness.app.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AppForgeTextTest {
  @Test public void linesRetainInteriorEmptyLinesAndHandleAllGuestLineEndings() {
    assertArrayEquals(new String[] {"first", "", "second", "third"},
        AppForgeText.lines("first\r\n\r\nsecond\rthird\n").toArray(String[]::new));
    assertEquals(0, AppForgeText.lines("").count());
  }

  @Test public void whitespaceChecksPreserveUnicodeAndInteriorText() {
    assertTrue(AppForgeText.isBlank("\t\u2003\n"));
    assertFalse(AppForgeText.isBlank("\u00a0"));
    assertEquals("标题 \u2003 📦", AppForgeText.strip("\t\u2003标题 \u2003 📦\r"));
    assertEquals("", AppForgeText.strip("\n\u2003"));
  }
}
