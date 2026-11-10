package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import org.junit.Test;

public class AppForgeSignerArchiveTest {
  @Test
  public void encryptedArchiveRetainsTheSignerAndRejectsWrongPasswordsOrModifiedBytes() throws Exception {
    char[] password = "temporary-test-passphrase".toCharArray();
    char[] wrong = "different-test-passphrase".toCharArray();
    try {
      var original = AppForgeSignerArchive.generate();
      byte[] archive = AppForgeSignerArchive.encrypt(original, password);
      var restored = AppForgeSignerArchive.decrypt(archive, password);
      assertArrayEquals(original.getCertificate().getEncoded(), restored.getCertificate().getEncoded());
      assertEquals(original.getPrivateKey(), restored.getPrivateKey());
      assertFalse(Arrays.equals(archive, AppForgeSignerArchive.encrypt(original, password)));
      assertEquals("APPFORGE_SIGNER_BACKUP_INVALID", assertThrows(IOException.class,
          () -> AppForgeSignerArchive.decrypt(archive, wrong)).getMessage());
      archive[archive.length - 1] ^= 1;
      assertEquals("APPFORGE_SIGNER_BACKUP_INVALID", assertThrows(IOException.class,
          () -> AppForgeSignerArchive.decrypt(archive, password)).getMessage());
    } finally {
      Arrays.fill(password, '\0');
      Arrays.fill(wrong, '\0');
    }
  }

  @Test
  public void authenticatedGeneralBackupIsNotASigningIdentity() throws Exception {
    char[] password = "fixture-only-passphrase".toCharArray();
    try {
      var archive = new ByteArrayOutputStream();
      com.deepseekharness.app.backup.PortableBackupCrypto.encrypt(new ByteArrayInputStream(new byte[128]),
          archive, password, new com.deepseekharness.app.backup.BackupControl(null));
      assertEquals("APPFORGE_SIGNER_BACKUP_INVALID", assertThrows(IOException.class,
          () -> AppForgeSignerArchive.decrypt(archive.toByteArray(), password)).getMessage());
      assertEquals("APPFORGE_SIGNER_PASSWORD_LENGTH", assertThrows(IOException.class,
          () -> AppForgeSignerArchive.decrypt(archive.toByteArray(), new char[1])).getMessage());
    } finally {
      Arrays.fill(password, '\0');
    }
  }
}
