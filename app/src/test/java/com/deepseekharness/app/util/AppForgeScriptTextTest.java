package com.deepseekharness.app.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class AppForgeScriptTextTest {
  @Test
  public void reviewedBytesRoundTripWithoutNormalization() throws Exception {
    byte[] source = "#!/system/bin/sh\nprintf '测试'\n\t# end\n".getBytes(StandardCharsets.UTF_8);
    assertArrayEquals(source, AppForgeScriptText.decode(source).getBytes(StandardCharsets.UTF_8));
  }

  @Test
  public void rejectsBytesThatCannotBeFullyAndUnambiguouslyReviewed() {
    assertThrows(IOException.class, () -> AppForgeScriptText.decode(new byte[] {(byte) 0xff}));
    assertThrows(IOException.class, () -> AppForgeScriptText.decode(new byte[16 * 1024 + 1]));
    assertThrows(IOException.class, () -> AppForgeScriptText.requireValid("printf ok\rprintf hidden"));
    assertThrows(IOException.class, () -> AppForgeScriptText.requireValid("printf \u202ehidden"));
  }
}
