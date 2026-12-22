package blast.chunk;

import blast.BlastConfig;
import ca.spottedleaf.concurrentutil.executor.PrioritisedExecutor;
import ca.spottedleaf.concurrentutil.executor.queue.PrioritisedTaskQueue;
import ca.spottedleaf.concurrentutil.executor.thread.BalancedPrioritisedThreadPool;
import ca.spottedleaf.concurrentutil.util.Priority;

/**
 * 영역 잠금 큐에서 실행할 차례가 된 작업을 알맞은 스레드로 보낸다.
 *
 * <p>블록 변경에 따른 빛 계산은 {@link #LIGHT_STREAM} 으로 등록하며, 설정에 따라 월드 틱 스레드나 전용 빛 스레드가
 * 실행한다. 나머지 작업은 청크 워커가 실행한다. 어느 쪽이든 영역 잠금은 그대로 적용되므로 생성 중인 이웃 청크와
 * 동시에 빛 데이터를 수정하지 않는다.
 */
public final class LightExecutor implements PrioritisedExecutor {
    public static final long LIGHT_STREAM = 0x424C415354L;

    private static final class LightThread {
        private static final BalancedPrioritisedThreadPool POOL = new BalancedPrioritisedThreadPool(20_000_000L, run -> {
            final Thread thread = new Thread(run, "Blast Light Thread");
            thread.setDaemon(true);
            return thread;
        });
        private static final BalancedPrioritisedThreadPool.OrderedStreamGroup GROUP = POOL.createOrderedStreamGroup();

        static {
            POOL.adjustThreadCount(1);
        }
    }

    private final PrioritisedExecutor workers;
    private final PrioritisedExecutor light;
    private final boolean onTickThread;

    public LightExecutor(final PrioritisedExecutor workers) {
        this.workers = workers;
        this.onTickThread = BlastConfig.lightMode == BlastConfig.LightMode.REGION;
        this.light = this.onTickThread ? new PrioritisedTaskQueue() : LightThread.GROUP.createExecutor();
    }

    /** 틱 스레드에서 실행할 빛 작업을 하나 실행한다. */
    public boolean executeOnTickThread() {
        return this.onTickThread && this.light.executeTask();
    }

    @Override
    public PrioritisedTask createTask(final Runnable task, final Priority priority, final long subOrder, final long stream) {
        return (stream == LIGHT_STREAM ? this.light : this.workers).createTask(task, priority, subOrder, stream);
    }

    @Override
    public PrioritisedTask queueTask(final Runnable task, final Priority priority, final long subOrder, final long stream) {
        return (stream == LIGHT_STREAM ? this.light : this.workers).queueTask(task, priority, subOrder, stream);
    }

    @Override
    public PrioritisedTask createTask(final Runnable task) {
        return this.workers.createTask(task);
    }

    @Override
    public PrioritisedTask createTask(final Runnable task, final Priority priority) {
        return this.workers.createTask(task, priority);
    }

    @Override
    public PrioritisedTask queueTask(final Runnable task) {
        return this.workers.queueTask(task);
    }

    @Override
    public PrioritisedTask queueTask(final Runnable task, final Priority priority) {
        return this.workers.queueTask(task, priority);
    }

    @Override
    public long getTotalTasksScheduled() {
        return this.workers.getTotalTasksScheduled() + this.light.getTotalTasksScheduled();
    }

    @Override
    public long getTotalTasksExecuted() {
        return this.workers.getTotalTasksExecuted() + this.light.getTotalTasksExecuted();
    }

    @Override
    public long generateNextSubOrder() {
        return this.workers.generateNextSubOrder();
    }

    @Override
    public boolean executeTask() {
        return this.workers.executeTask();
    }

    @Override
    public boolean shutdown() {
        return this.workers.shutdown() | this.light.shutdown();
    }

    @Override
    public boolean isShutdown() {
        return this.workers.isShutdown();
    }
}
