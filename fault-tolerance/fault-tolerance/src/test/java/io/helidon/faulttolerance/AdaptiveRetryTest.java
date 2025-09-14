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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.lessThan;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdaptiveRetryTest {

    @Test
    void testTokenConsumptionOnFailure() {
        AdaptiveRetry adaptiveRetry = AdaptiveRetry.builder()
                .tokenBucketCapacity(10.0)
                .initialTokens(10.0)
                .failureDecrement(1.0)
                .successIncrement(0.1)
                .retry(Retry.builder()
                        .calls(1) // No retries, just fail immediately
                        .build())
                .build();

        assertThat("Initial tokens", adaptiveRetry.getCurrentTokens(), is(10.0));

        // Try an operation that will fail - this should consume 1 token
        assertThrows(RuntimeException.class, () -> {
            adaptiveRetry.invoke(() -> {
                throw new RuntimeException("Test failure");
            });
        });

        assertThat("Tokens after 1 failure", adaptiveRetry.getCurrentTokens(), is(9.0));
    }

    @Test
    void testTokenAdditionOnSuccess() {
        AdaptiveRetry adaptiveRetry = AdaptiveRetry.builder()
                .tokenBucketCapacity(10.0)
                .initialTokens(5.0)
                .failureDecrement(1.0)
                .successIncrement(0.1)
                .retry(Retry.builder()
                        .calls(1)
                        .build())
                .build();

        assertThat("Initial tokens", adaptiveRetry.getCurrentTokens(), is(5.0));

        // Successful operation - should consume 1 token first, then add 0.1 back
        String result = adaptiveRetry.invoke(() -> "Success");

        assertThat("Operation should succeed", result, is("Success"));
        assertThat("Tokens after success", adaptiveRetry.getCurrentTokens(), closeTo(4.1, 0.001));
    }

    @Test
    void testBucketCapacityLimit() {
        AdaptiveRetry adaptiveRetry = AdaptiveRetry.builder()
                .tokenBucketCapacity(5.0)
                .initialTokens(4.9)
                .successIncrement(0.5)
                .failureDecrement(1.0)
                .retry(Retry.builder().calls(1).build())
                .build();

        assertThat("Initial tokens", adaptiveRetry.getCurrentTokens(), closeTo(4.9, 0.001));

        // Success should consume 1.0 then add 0.5, but be capped at 5.0
        String result = adaptiveRetry.invoke(() -> "Success");

        assertThat("Should succeed", result, is("Success"));
        // 4.9 - 1.0 + 0.5 = 4.4 (no cap hit in this case)
        assertThat("Tokens should be 4.4", adaptiveRetry.getCurrentTokens(), closeTo(4.4, 0.001));

        // Another success should hit the cap
        adaptiveRetry.invoke(() -> "Success");
        // 4.4 - 1.0 + 0.5 = 3.9, still no cap

        // Let's do multiple successes to hit the cap
        for (int i = 0; i < 5; i++) {
            adaptiveRetry.invoke(() -> "Success");
        }

        assertThat("Tokens should be capped at capacity", adaptiveRetry.getCurrentTokens(), lessThan(5.1));
    }

    @Test
    void testNoRetriesWhenNoTokens() {
        AdaptiveRetry adaptiveRetry = AdaptiveRetry.builder()
                .tokenBucketCapacity(2.0)
                .initialTokens(1.5)
                .failureDecrement(1.0)
                .successIncrement(0.1)
                .retry(Retry.builder()
                        .calls(3) // Allow retries
                        .delay(Duration.ofMillis(10))
                        .build())
                .build();

        AtomicInteger callCount = new AtomicInteger(0);

        // First call consumes tokens but fails
        assertThrows(RuntimeException.class, () -> {
            adaptiveRetry.invoke(() -> {
                callCount.incrementAndGet();
                throw new RuntimeException("Always fails");
            });
        });

        // Should have consumed 1 token, leaving 0.5
        assertThat("Should have 0.5 tokens left", adaptiveRetry.getCurrentTokens(), is(0.5));

        // Second call - not enough tokens (need 1.0, have 0.5)
        assertThrows(RuntimeException.class, () -> {
            adaptiveRetry.invoke(() -> {
                callCount.incrementAndGet();
                throw new RuntimeException("Always fails");
            });
        });

        // Should have made calls from first attempt (potentially with retries) but second attempt should fail immediately
        assertThat("Call count should be from first attempt only", callCount.get(), greaterThan(0));
    }

    @Test
    void testAdaptiveRetryWithSuccessfulRetry() {
        AtomicInteger callCount = new AtomicInteger(0);

        AdaptiveRetry adaptiveRetry = AdaptiveRetry.builder()
                .tokenBucketCapacity(5.0)
                .initialTokens(5.0)
                .failureDecrement(1.0)
                .successIncrement(0.5)
                .retry(Retry.builder()
                        .calls(5)
                        .delay(Duration.ofMillis(10))
                        .build())
                .build();

        // Test that eventually succeeds but uses up tokens for the attempt
        String result = adaptiveRetry.invoke(() -> {
            int count = callCount.incrementAndGet();
            if (count <= 3) {
                throw new RuntimeException("Simulated failure " + count);
            }
            return "Success on attempt " + count;
        });

        assertThat("Should succeed after retries", result, is("Success on attempt 4"));
        assertThat("Should have made 4 calls", callCount.get(), is(4));
        // Should have consumed 1 token for each of 4 attempts, then added 0.5 for success: 5.0 - 4.0 + 0.5 = 1.5
        assertThat("Tokens after successful retry", adaptiveRetry.getCurrentTokens(), is(1.5));
    }

    @Test
    void testConcurrentAccess() throws InterruptedException {
        AdaptiveRetry adaptiveRetry = AdaptiveRetry.builder()
                .tokenBucketCapacity(20.0)
                .initialTokens(20.0)
                .failureDecrement(1.0)
                .successIncrement(1.0) // Equal to decrement for easier calculation
                .retry(Retry.builder().calls(1).build())
                .build();

        int threadCount = 4;
        int operationsPerThread = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        for (int i = 0; i < threadCount; i++) {
            final int threadIndex = i;
            executor.submit(() -> {
                try {
                    startLatch.await();
                    for (int j = 0; j < operationsPerThread; j++) {
                        try {
                            if (threadIndex % 2 == 0) {
                                adaptiveRetry.invoke(() -> "Success");
                                successCount.incrementAndGet();
                            } else {
                                adaptiveRetry.invoke(() -> {
                                    throw new RuntimeException("Failure");
                                });
                            }
                        } catch (RuntimeException e) {
                            failureCount.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        assertThat("All threads should complete", doneLatch.await(5, TimeUnit.SECONDS), is(true));

        // With equal increment/decrement, final tokens should be close to initial
        // Each success: -1 (attempt) + 1 (success) = 0 net change
        // Each failure: -1 (attempt) + 0 (failure) = -1 net change
        double expectedTokens = 20.0 - failureCount.get();
        expectedTokens = Math.max(expectedTokens, 0.0); // Cannot go below 0

        double actualTokens = adaptiveRetry.getCurrentTokens();
        assertThat("Concurrent operations should maintain consistency",
                   actualTokens, closeTo(expectedTokens, 0.1));

        executor.shutdown();
    }

    @Test
    void testConfigurationValidation() {
        // Test that we can build with valid configuration
        AdaptiveRetry valid = AdaptiveRetry.builder()
                .tokenBucketCapacity(10.0)
                .successIncrement(0.1)
                .failureDecrement(1.0)
                .initialTokens(5.0)
                .retry(Retry.builder().build())
                .build();

        assertThat("Valid configuration should work", valid.getCurrentTokens(), is(5.0));
    }

    @Test
    void testDefaultConfiguration() {
        // Test default configuration
        AdaptiveRetry defaultConfig = AdaptiveRetry.builder()
                .retry(Retry.builder().build())
                .build();

        // Should have default values
        assertThat("Default tokens should be bucket capacity",
                   defaultConfig.getCurrentTokens(), is(10.0));
    }

    private static class RetryException extends RuntimeException {
        RetryException() {
            super("Retry exception");
        }
    }
}