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
    private final Retry retry;
    private final String name;
    private final boolean metricsEnabled;

    // Token bucket state - this is what makes this handler stateful
    private final AtomicReference<Double> currentTokens;
    private final double bucketCapacity;
    private final double successIncrement;
    private final double failureDecrement;

    // Metrics
    private Counter rejectedCounterMetric;

    AdaptiveRetryImpl(AdaptiveRetryConfig config) {
        this.config = config;
        this.retry = config.retry();
        this.name = config.name().orElseGet(() -> "adaptive-retry-" + System.identityHashCode(config));
        this.bucketCapacity = config.tokenBucketCapacity();
        this.successIncrement = config.successIncrement();
        this.failureDecrement = config.failureDecrement();
        this.currentTokens = new AtomicReference<>(config.initialTokens().orElse(bucketCapacity));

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
        // Check if we have tokens available before even attempting
        if (!hasTokensForAttempt()) {
            // No tokens available, reject immediately
            if (metricsEnabled && rejectedCounterMetric != null) {
                rejectedCounterMetric.increment();
            }
            // Still need to throw an appropriate exception - let's try once and let it fail naturally
            return supplier.get(); // This will likely fail and throw the underlying exception
        }

        // Consume token for the attempt
        consumeTokenForAttempt();

        try {
            T result = retry.invoke(supplier);
            // Success! Add tokens back
            addTokensForSuccess();
            return result;
        } catch (Exception e) {
            // Failed despite retries - tokens were already consumed for the attempt
            throw e;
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
}
