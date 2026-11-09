package com.deepseekharness.app.appforge;

import static org.junit.Assert.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class AppForgeHarnessCancellationTest {
  @Test
  public void cancellationOnlyInterruptsTheCurrentGuestWait() throws Exception {
    var cancellation = new AppForgeHarnessJob.Cancellation();
    var waiting = new CountDownLatch(1);
    var worker = new FutureTask<>(() -> {
      cancellation.enterGuest();
      try {
        waiting.countDown();
        assertThrows(InterruptedException.class, () -> Thread.sleep(5_000));
      } finally {
        cancellation.leaveGuest();
      }
      assertFalse(Thread.currentThread().isInterrupted());
      assertThrows(AppForgeHarnessJob.Cancelled.class, cancellation::seal);
      return null;
    });
    new Thread(worker, "appforge-test-guest").start();
    assertTrue(waiting.await(5, TimeUnit.SECONDS));
    assertTrue(cancellation.request());
    assertFalse(cancellation.request());
    worker.get(5, TimeUnit.SECONDS);
  }

  @Test
  public void committingResultClosesCancellationWindow() throws Exception {
    var cancellation = new AppForgeHarnessJob.Cancellation();
    cancellation.seal();
    assertFalse(cancellation.request());
    cancellation.check();
  }
}
