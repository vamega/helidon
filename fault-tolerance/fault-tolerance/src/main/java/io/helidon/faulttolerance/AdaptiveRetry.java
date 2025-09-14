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

import java.util.function.Consumer;

import io.helidon.builder.api.RuntimeType;

/**
 * Adaptive retry uses a token bucket algorithm to determine whether retries should be allowed.
 * Failed attempts consume tokens from the bucket, successful attempts add partial tokens back.
 * Retries are only allowed when tokens are available in the bucket.
 * <p>
 * This handler helps prevent cascading failures by automatically reducing retry
 * attempts when the system is experiencing high failure rates, while allowing
 * more retries when success rates are high.
 * <p>
 * Example usage:
 * <pre>{@code
 * AdaptiveRetry adaptiveRetry = AdaptiveRetry.builder()
 *     .tokenBucketCapacity(10.0)
 *     .successIncrement(0.1)
 *     .failureDecrement(1.0)
 *     .retry(Retry.builder()
 *         .calls(5)
 *         .delay(Duration.ofMillis(200))
 *         .build())
 *     .build();
 *
 * String result = adaptiveRetry.invoke(() -> callExternalService());
 * }</pre>
 */
@RuntimeType.PrototypedBy(AdaptiveRetryConfig.class)
public interface AdaptiveRetry extends FtHandler, RuntimeType.Api<AdaptiveRetryConfig> {

    /**
     * Gauge for current token count in adaptive retry.
     */
    String FT_ADAPTIVE_RETRY_TOKENS_CURRENT = "ft.adaptive.retry.tokens.current";

    /**
     * Counter for retry attempts rejected due to insufficient tokens.
     */
    String FT_ADAPTIVE_RETRY_REJECTED = "ft.adaptive.retry.rejected.total";

    /**
     * Create a new adaptive retry from its configuration.
     *
     * @param config configuration of the adaptive retry to create
     * @return a new adaptive retry
     */
    static AdaptiveRetry create(AdaptiveRetryConfig config) {
        return new AdaptiveRetryImpl(config);
    }

    /**
     * Create a new adaptive retry with customized configuration.
     *
     * @param builderConsumer consumer of builder
     * @return a new adaptive retry customized through builder
     */
    static AdaptiveRetry create(Consumer<AdaptiveRetryConfig.Builder> builderConsumer) {
        return create(AdaptiveRetryConfig.builder()
                              .update(builderConsumer)
                              .buildPrototype());
    }

    /**
     * Create a new adaptive retry fluent API builder.
     *
     * @return a new builder
     */
    static AdaptiveRetryConfig.Builder builder() {
        return AdaptiveRetryConfig.builder();
    }

    /**
     * Get the current number of tokens in the bucket.
     * This method is primarily for testing and monitoring.
     *
     * @return current token count
     */
    double getCurrentTokens();
}
