import blast.region.WorldSaveBudget;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public final class WorldSaveBudgetTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        var budget = new WorldSaveBudget();
        long start = Long.MAX_VALUE - 10;
        var go = new CountDownLatch(1);
        var count = new AtomicInteger();
        var threads = new Thread[60];
        for (int n = 0; n < threads.length; n++) {
            threads[n] = Thread.ofPlatform().start(() -> {
                try { go.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
                for (int i = 0; i < 24; i++)
                    if (budget.admit(start, 8000, 6000, 0)) count.incrementAndGet();
            });
        }
        go.countDown();
        for (Thread t : threads) t.join();
        check(count.get() == 8);
        check(new WorldSaveBudget().admit(start, 8000, 6000, 0));
        check(!budget.admit(start + 49_999_999, 8000, 6000, 1199));
        check(budget.admit(start, 8000, 6000, 1200));
        for (int i = 0; i < 50; i++) check(budget.admit(start + 50_000_000, 60000, 6000, 0));
        check(!budget.admit(start + 50_000_000, 60000, 6000, 0));
        long later = start + 600_000_000_000L;
        for (int i = 0; i < 80; i++) check(budget.admit(later, 8000, 400, 0));
        check(!budget.admit(later, 8000, 400, 99));
        check(budget.admit(later, 8000, 400, 100));
        check(budget.admit(later, 8000, 1, 1));
        System.out.println("PASS: 60 regions, separate worlds, clock wrap, idle, scaling and overdue fallback");
    }
}
