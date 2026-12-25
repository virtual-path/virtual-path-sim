package com.virtualpath.sim.run;

import java.util.concurrent.RejectedExecutionException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * Bounded background executor for opt-in async simulation runs.
 *
 * <p>Defaults: core pool size 1, max pool size 2, queue capacity 4 ({@code sim.async.*}). When
 * both worker threads and the queue are full, {@link #execute(Runnable)} throws a
 * {@link RejectedExecutionException} (Spring's {@code TaskRejectedException}) and the caller
 * rejects the run with HTTP 503 {@code RUN_QUEUE_FULL}. On context shutdown {@link #shutdown()}
 * waits for running and queued tasks to finish (bounded by {@code await-termination-seconds})
 * before forcing termination.</p>
 */
@Component
public class AsyncRunExecutor {

    private final ThreadPoolTaskExecutor executor;

    public AsyncRunExecutor(
            @Value("${sim.async.core-pool-size:1}") int corePoolSize,
            @Value("${sim.async.max-pool-size:2}") int maxPoolSize,
            @Value("${sim.async.queue-capacity:4}") int queueCapacity,
            @Value("${sim.async.await-termination-seconds:30}") int awaitTerminationSeconds) {
        int core = Math.max(1, corePoolSize);
        int max = Math.max(core, maxPoolSize);
        ThreadPoolTaskExecutor taskExecutor = new ThreadPoolTaskExecutor();
        taskExecutor.setCorePoolSize(core);
        taskExecutor.setMaxPoolSize(max);
        taskExecutor.setQueueCapacity(Math.max(0, queueCapacity));
        taskExecutor.setThreadNamePrefix("sim-async-");
        taskExecutor.setWaitForTasksToCompleteOnShutdown(true);
        taskExecutor.setAwaitTerminationSeconds(Math.max(0, awaitTerminationSeconds));
        taskExecutor.initialize();
        this.executor = taskExecutor;
    }

    /**
     * Submits a task for background execution.
     *
     * @throws RejectedExecutionException when the queue is full and all worker threads are busy
     */
    public void execute(Runnable task) {
        executor.execute(task);
    }

    /**
     * Stops accepting new tasks, lets running/queued tasks finish up to the configured timeout and
     * then forces termination.
     */
    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }
}
