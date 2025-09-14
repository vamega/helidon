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
import java.util.Optional;

import io.helidon.builder.api.Option;
import io.helidon.builder.api.Prototype;

/**
 * {@link AdaptiveRetry} configuration bean.
 */
@Prototype.Blueprint(decorator = AdaptiveRetryConfigBlueprint.BuilderDecorator.class)
@Prototype.Configured("fault-tolerance.adaptive-retries")
interface AdaptiveRetryConfigBlueprint extends Prototype.Factory<AdaptiveRetry> {

    /**
     * Name for debugging, error reporting, monitoring.
     *
     * @return name of this adaptive retry
     */
    Optional<String> name();

    /**
     * The underlying retry handler to use.
     * Defaults to a simple retry with 3 calls and 200ms delay.
     *
     * @return retry handler
     */
    Retry retry();

    /**
     * Maximum capacity of the token bucket.
     * Defaults to {@code 10.0}.
     *
     * @return bucket capacity
     */
    @Option.Configured
    @Option.DefaultDouble(10.0)
    double tokenBucketCapacity();

    /**
     * Tokens to add to the bucket for each successful operation.
     * Defaults to {@code 0.1}.
     *
     * @return success increment
     */
    @Option.Configured
    @Option.DefaultDouble(0.1)
    double successIncrement();

    /**
     * Tokens to remove from the bucket for each failed operation.
     * Defaults to {@code 1.0}.
     *
     * @return failure decrement
     */
    @Option.Configured
    @Option.DefaultDouble(1.0)
    double failureDecrement();

    /**
     * Initial number of tokens in the bucket.
     * Defaults to the same value as {@link #tokenBucketCapacity()}.
     *
     * @return initial tokens, or empty to use bucket capacity
     */
    @Option.Configured
    Optional<Double> initialTokens();

    /**
     * Flag to enable metrics for this instance. The value of this flag is
     * combined with the global config entry
     * {@link io.helidon.faulttolerance.FaultTolerance#FT_METRICS_DEFAULT_ENABLED}.
     * If either of these flags is {@code true}, then metrics will be enabled
     * for the instance.
     *
     * @return metrics enabled flag
     */
    @Option.Configured
    @Option.DefaultBoolean(false)
    boolean enableMetrics();

    class BuilderDecorator implements Prototype.BuilderDecorator<AdaptiveRetryConfig.BuilderBase<?, ?>> {
        @Override
        public void decorate(AdaptiveRetryConfig.BuilderBase<?, ?> target) {
            if (target.name().isEmpty()) {
                target.config()
                        .ifPresent(cfg -> target.name(cfg.name()));
            }
            if (target.retry() == null) {
                // Provide a default retry handler
                target.retry(Retry.builder()
                        .calls(3)
                        .delay(Duration.ofMillis(200))
                        .build());
            }
        }
    }
}
