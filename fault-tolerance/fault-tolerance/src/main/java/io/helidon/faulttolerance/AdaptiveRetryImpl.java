/*
 * Copyright (c) 2025 Oracle and/or its affiliates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.helidon.faulttolerance;

import java.time.Duration;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import io.helidon.metrics.api.Counter;
import io.helidon.metrics.api.Tag;

/**
 * Implementation of adaptive retry using token bucket algorithm.
 * This class stores the token bucket state and wraps a regular retry handler.
 */
class AdaptiveRetryImpl implements AdaptiveRetry {

    private final AdaptiveRetryConfig config;
    private final String name;
    private final boolean metricsEnabled;

    // Token bucket state - this is what makes this handler stateful
    private final AtomicReference<Double> currentTokens;
    private final double bucketCapacity;
    private final double successIncrement;
    private final double failureDecrement;

    // Extracted from wrapped retry configuration
    private final ErrorChecker errorChecker;
    private final long maxTimeNanos;
    private final Retry.RetryPolicy retryPolicy;

    // Metrics
    private Counter rejectedCounterMetric;

    AdaptiveRetryImpl(AdaptiveRetryConfig config) {
        this.config = config;
        this.name = config.name().orElseGet(() -> "adaptive-retry-" + System.identityHashCode(config));
        this.bucketCapacity = config.tokenBucketCapacity();
        this.successIncrement = config.successIncrement();
        this.failureDecrement = config.failureDecrement();
        this.currentTokens = new AtomicReference<>(config.initialTokens().orElse(bucketCapacity));

        // Extract configuration from the wrapped retry
        Retry retry = config.retry();
        RetryConfig retryConfig = retry.prototype();
        this.errorChecker = ErrorChecker.create(retryConfig.skipOn(), retryConfig.applyOn());
        this.maxTimeNanos = retryConfig.overallTimeout().toNanos();
        this.retryPolicy = retryConfig.retryPolicy().orElseThrow();

        this.metricsEnabled = config.enableMetrics() || MetricsUtils.defaultEnabled();
        if (metricsEnabled) {
            Tag nameTag = Tag.create("name", name);
            rejectedCounterMetric = MetricsUtils.counterBuilder(FT_ADAPTIVE_RETRY_REJECTED, nameTag);

            // Register token count gauge
            MetricsUtils.gaugeBuilder(FT_ADAPTIVE_RETRY_TOKENS_CURRENT, this::getCurrentTokens, nameTag);
        }
    }

    @Override
    public AdaptiveRetryConfig prototype() {
        return config;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public <T> T invoke(Supplier<? extends T> supplier) {
        RetryContext<? extends T> context = new RetryContext<>();
        while (true) {
            // Check if we have tokens available before each attempt
            if (!hasTokensForAttempt()) {
                // No tokens available, reject immediately
                if (metricsEnabled && rejectedCounterMetric != null) {
                    rejectedCounterMetric.increment();
                }
                // If we haven't made any attempts yet, throw a more appropriate exception
                if (!context.hasThrowable()) {
                    throw new RuntimeException("Adaptive retry rejected: insufficient tokens available");
                }
                // Otherwise throw accumulated exceptions
                return context.throwIt();
            }

            // Consume token for this attempt
            consumeTokenForAttempt();

            try {
                T result = supplier.get();
                // Success! Add tokens back
                addTokensForSuccess();
                return result;
            } catch (Throwable t) {
                Throwable throwable = SupplierHelper.unwrapThrowable(t);
                // if an ExecutionException, extract real cause
                if (throwable instanceof ExecutionException) {
                    throwable = throwable.getCause();
                }
                context.thrown.add(throwable);
                if (errorChecker.shouldSkip(throwable)
                        || throwable instanceof InterruptedException) {     // no retry on interrupt
                    return context.throwIt();
                }
            }
            // now retry
            int currentCallIndex = context.count.incrementAndGet();
            Optional<Long> maybeDelay = computeDelay(context, currentCallIndex);
            if (maybeDelay.isEmpty()) {
                return context.throwIt();
            }

            long delayMillis = maybeDelay.get();

            // check timeout before sleep (if execution took too long)
            long now = System.nanoTime();
            checkTimeout(context, now);
            // check timeout after sleep
            checkTimeout(context, now + TimeUnit.MILLISECONDS.toNanos(delayMillis));

            // just block current thread, we are expected to run in Virtual threads with Loom
            try {
                Thread.sleep(Duration.ofMillis(delayMillis));
            } catch (InterruptedException e) {
                e.addSuppressed(context.throwable());
                throw new RuntimeException("Adaptive retries interrupted", e);
            }
            context.lastDelay.set(delayMillis);
        }
    }

    @Override
    public double getCurrentTokens() {
        return currentTokens.get();
    }

    /**
     * Check if we have sufficient tokens for an attempt.
     * @return true if enough tokens are available
     */
    private boolean hasTokensForAttempt() {
        return currentTokens.get() >= failureDecrement;
    }

    /**
     * Consume tokens for an attempt.
     */
    private void consumeTokenForAttempt() {
        currentTokens.updateAndGet(tokens -> {
            if (tokens >= failureDecrement) {
                return tokens - failureDecrement;
            }
            return tokens;
        });
    }

    /**
     * Add tokens back to the bucket for a successful operation.
     */
    private void addTokensForSuccess() {
        currentTokens.updateAndGet(tokens -> {
            double newTokens = tokens + successIncrement;
            return Math.min(newTokens, bucketCapacity);
        });
    }

    void checkTimeout(RetryContext<?> context, long nanoTime) {
        if ((nanoTime - context.startedNanos) > maxTimeNanos) {
            RetryTimeoutException te = new RetryTimeoutException("Adaptive retry execution took too long. Already executing for: "
                                                                         + TimeUnit.NANOSECONDS.toMillis(
                    nanoTime - context.startedNanos)
                                                                         + " ms, must be lower than overallTimeout duration of: "
                                                                         + TimeUnit.NANOSECONDS.toMillis(maxTimeNanos)
                                                                         + " ms.",
                                                                 context.throwable());
            throw te;
        }
    }

    private Optional<Long> computeDelay(RetryContext<?> context, int currentCallIndex) {
        return retryPolicy.nextDelayMillis(context.startedMillis,
                                           context.lastDelay.get(),
                                           currentCallIndex);
    }

    private static class RetryContext<U> {
        // retry runtime
        private final long startedMillis = System.currentTimeMillis();
        private final long startedNanos = System.nanoTime();
        private final AtomicInteger count = new AtomicInteger();
        private final List<Throwable> thrown = new LinkedList<>();
        private final AtomicLong lastDelay = new AtomicLong();

        RetryContext() {
        }

        public U throwIt() {
            Throwable t = throwable();
            if (t instanceof RuntimeException r) {
                throw r;
            }
            if (t instanceof Error e) {
                throw e;
            }
            throw new SupplierException(t);
        }

        boolean hasThrowable() {
            return !thrown.isEmpty();
        }

        Throwable throwable() {
            if (thrown.isEmpty()) {
                return new IllegalStateException("Exception list is empty");
            }
            Throwable last = thrown.get(thrown.size() - 1);
            for (int i = 0; i < thrown.size() - 1; i++) {
                Throwable throwable = thrown.get(i);
                if (throwable != last) {
                    last.addSuppressed(throwable);
                }
            }
            return last;
        }
    }
}
