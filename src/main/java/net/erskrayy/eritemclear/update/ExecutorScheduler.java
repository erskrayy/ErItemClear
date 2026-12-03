package net.erskrayy.eritemclear.update;

import java.time.Duration;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class ExecutorScheduler implements GithubApi.RetryScheduler {
    private final ScheduledThreadPoolExecutor executor;

    ExecutorScheduler(String name) {
        executor = new ScheduledThreadPoolExecutor(1, action -> {
            Thread thread = new Thread(action, name);
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
    }

    @Override
    public GithubApi.Cancellable schedule(Runnable action, Duration delay) {
        var future = executor.schedule(action, delay.toNanos(), TimeUnit.NANOSECONDS);
        return () -> future.cancel(false);
    }

    @Override public void close() { executor.shutdownNow(); }
}
