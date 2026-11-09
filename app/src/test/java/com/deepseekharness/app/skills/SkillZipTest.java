package com.deepseekharness.app.skills;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.Test;

public class SkillZipTest {
  private static final String DOCUMENT =
      "---\nname: example-skill\ndescription: A test skill\nallowed-tools: Read\n---\nRead the fixture.\n";

  @Test
  public void listsResourcesAndFlagsExecutableContent() throws Exception {
    var preview = SkillZip.inspect(archive("SKILL.md", DOCUMENT,
        "references/help.md", "help", "scripts/check", "example"));
    assertEquals("example-skill", preview.document().name);
    assertEquals(List.of("SKILL.md", "references/help.md", "scripts/check"), preview.files());
    assertEquals(List.of("scripts/check"), preview.codeFiles());
    assertTrue(preview.declaresTools());
  }

  @Test
  public void rejectsTraversalAndFileUsedAsDirectory() throws Exception {
    for (String path : List.of("../outside", "assets/../../outside", "/outside", "assets\\outside",
        "C:/outside", "assets//file", "SKILL.md/other")) {
      assertEquals(path, "SKILL_ZIP_PATH", assertThrows(IOException.class,
          () -> SkillZip.inspect(archive("SKILL.md", DOCUMENT, path, "bad"))).getMessage());
    }
  }

  @Test
  public void rejectsUnixSymlinkBeforeReadingPayload() throws Exception {
    byte[] bytes = archive("assets/link", "../../outside", "SKILL.md", DOCUMENT);
    ByteBuffer central = firstCentral(bytes);
    central.putInt(central.position() + 38, 0120777 << 16);
    assertEquals("SKILL_ZIP_ENTRY_TYPE",
        assertThrows(IOException.class, () -> SkillZip.inspect(bytes)).getMessage());
  }

  @Test
  public void rejectsForgedCrcAndExpansionBeyondLimit() throws Exception {
    byte[] corrupt = archive("SKILL.md", DOCUMENT);
    ByteBuffer central = firstCentral(corrupt);
    central.putInt(central.position() + 16, 0);
    assertThrows(IOException.class, () -> SkillZip.inspect(corrupt));
    byte[] expanded = archive("SKILL.md", DOCUMENT, "assets/repeated", "a".repeat(4 * 1024 * 1024 + 1));
    assertEquals("SKILL_ZIP_SIZE",
        assertThrows(IOException.class, () -> SkillZip.inspect(expanded)).getMessage());
  }

  @Test
  public void requiresRootSkillDocument() throws Exception {
    assertEquals("SKILL_ZIP_DOCUMENT", assertThrows(IOException.class,
        () -> SkillZip.inspect(archive("assets/SKILL.md", DOCUMENT))).getMessage());
  }

  private static ByteBuffer firstCentral(byte[] bytes) {
    var buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    int eocd = bytes.length - 22;
    assertEquals(0x06054b50, buffer.getInt(eocd));
    buffer.position(buffer.getInt(eocd + 16));
    assertEquals(0x02014b50, buffer.getInt(buffer.position()));
    return buffer;
  }

  private static byte[] archive(String... entries) throws IOException {
    var bytes = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(bytes)) {
      for (int i = 0; i < entries.length; i += 2) {
        zip.putNextEntry(new ZipEntry(entries[i]));
        zip.write(entries[i + 1].getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
      }
    }
    return bytes.toByteArray();
  }
}
