/*
 This file is part of Airsonic.

 Airsonic is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 Airsonic is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with Airsonic.  If not, see <http://www.gnu.org/licenses/>.

 Copyright 2026 (C) Airsonic Authors
 */
package org.airsonic.player.service;

import org.airsonic.player.config.AirsonicHomeConfig;
import org.airsonic.player.domain.ApiKey;
import org.airsonic.player.domain.User;
import org.airsonic.player.domain.User.Role;
import org.airsonic.player.repository.ApiKeyRepository;
import org.airsonic.player.repository.UserRepository;
import org.airsonic.player.service.cache.ApiKeyGenerationRateLimiter;
import org.airsonic.player.spring.CacheConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;

import javax.cache.CacheManager;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The cap on API keys and the generation rate limit against a real database and the real
 * cache (#239), including calls that arrive at the same time. Not transactional: every generate
 * commits, as it does in the application. Time for the rate window is a clock the test moves.
 */
@SpringBootTest
@EnableConfigurationProperties({AirsonicHomeConfig.class})
public class ApiKeyServiceLimitsTest {

    private static final String ALICE = "alice-apikey-limits";
    private static final String BOB = "bob-apikey-limits";
    private static final int MAX = ApiKeyService.MAX_KEYS_PER_USER;
    private static final int PARALLEL_CALLS = 8;

    @TempDir
    private static Path tempDir;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SettingsService settingsService;

    @Autowired
    private CacheManager cacheManager;

    private MovableClock clock;
    private ApiKeyService service;
    private int hashSequence;

    @BeforeAll
    public static void beforeAll() {
        System.setProperty("airsonic.home", tempDir.toString());
    }

    @BeforeEach
    public void setUp() {
        userRepository.saveAndFlush(new User(ALICE, "alice@example.com", false, 0L, 0L, 0L, Set.of(Role.STREAM)));
        userRepository.saveAndFlush(new User(BOB, "bob@example.com", false, 0L, 0L, 0L, Set.of(Role.STREAM)));
        rateCache().clear();
        clock = new MovableClock(Instant.now());
        // the application's service class and repository, with a limiter on the test's clock
        service = new ApiKeyService(settingsService, apiKeyRepository, new ApiKeyGenerationRateLimiter(cacheManager, clock));
        service.bootstrapPepper();
    }

    @AfterEach
    public void cleanUp() {
        // the keys go with their users (delete cascade), and nothing else is touched
        apiKeyRepository.deleteAll(apiKeyRepository.findByUsernameOrderByCreatedAsc(ALICE));
        apiKeyRepository.deleteAll(apiKeyRepository.findByUsernameOrderByCreatedAsc(BOB));
        userRepository.deleteById(ALICE);
        userRepository.deleteById(BOB);
        rateCache().clear();
    }

    private javax.cache.Cache<String, long[]> rateCache() {
        return cacheManager.getCache(CacheConfiguration.API_KEY_GENERATION_CACHE, String.class, long[].class);
    }

    // rows written directly, so that preparing a user does not run into the limits under test
    private List<ApiKey> existingKeys(String username, int count, boolean enabled, Instant expiresAt) {
        List<ApiKey> keys = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ApiKey key = new ApiKey(username, "limits-test-hash-" + System.nanoTime() + "-" + hashSequence++,
                    "existing", Instant.now(), expiresAt);
            key.setEnabled(enabled);
            keys.add(key);
        }
        return apiKeyRepository.saveAllAndFlush(keys);
    }

    // the keys the cap counts: not expired, enabled or disabled
    private long countedKeys(String username) {
        return apiKeyRepository.countUnexpired(username, Instant.now());
    }

    private void pastTheRateWindow() {
        clock.advance(ApiKeyGenerationRateLimiter.WINDOW);
    }

    @Test
    public void atTheMaximum_theNextKeyIsRejectedAndNothingIsSaved() {
        existingKeys(ALICE, MAX, true, null);

        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(ALICE, "one more", null));

        assertEquals(MAX, apiKeyRepository.findByUsernameOrderByCreatedAsc(ALICE).size());
    }

    @Test
    public void disabledKeysCountTowardTheMaximum() {
        existingKeys(ALICE, MAX - 5, true, null);
        existingKeys(ALICE, 5, false, null);
        assertEquals(MAX, countedKeys(ALICE));

        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(ALICE, "one more", null));

        assertEquals(MAX, apiKeyRepository.findByUsernameOrderByCreatedAsc(ALICE).size());
    }

    @Test
    public void expiredKeysDoNotCount() {
        // 19 that count: 17 without an expiry and 2 that expire tomorrow
        existingKeys(ALICE, MAX - 3, true, null);
        existingKeys(ALICE, 2, true, Instant.now().plus(Duration.ofDays(1)));
        // expired yesterday, enabled or not: nothing can make these work again
        existingKeys(ALICE, 5, true, Instant.now().minus(Duration.ofDays(1)));
        existingKeys(ALICE, 3, false, Instant.now().minus(Duration.ofDays(1)));
        assertEquals(MAX - 1, countedKeys(ALICE));

        assertNotNull(service.generate(ALICE, "twentieth", null).persisted().getId());
        assertEquals(MAX, countedKeys(ALICE));

        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(ALICE, "one more", null));
    }

    // the bypass the cap has to close: make room by disabling, generate, enable again
    @Test
    public void disablingKeysDoesNotMakeRoomForMore() {
        List<ApiKey> keys = existingKeys(ALICE, MAX, true, null);
        for (ApiKey key : keys.subList(0, 5)) {
            service.setEnabled(key.getId(), false);
        }

        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(ALICE, "one more", null));

        assertEquals(MAX, apiKeyRepository.findByUsernameOrderByCreatedAsc(ALICE).size());
    }

    @Test
    public void anotherUsersKeysDoNotCount() {
        existingKeys(BOB, MAX, true, null);

        assertNotNull(service.generate(ALICE, "mine", null).persisted().getId());
        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(BOB, "one more", null));
    }

    @Test
    public void aboveTheMaximum_isRejectedAndNoExistingKeyIsChanged() {
        List<Integer> before = existingKeys(ALICE, MAX + 3, true, null).stream().map(ApiKey::getId).toList();

        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(ALICE, "one more", null));

        List<ApiKey> after = apiKeyRepository.findByUsernameOrderByCreatedAsc(ALICE);
        assertEquals(MAX + 3, after.size());
        assertTrue(after.stream().map(ApiKey::getId).toList().containsAll(before));
        assertTrue(after.stream().allMatch(ApiKey::isEnabled));
    }

    @Test
    public void afterARevoke_aUserAtTheMaximumCanGenerateAgain() {
        List<ApiKey> keys = existingKeys(ALICE, MAX, true, null);
        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(ALICE, "one more", null));

        service.revoke(keys.get(0).getId());

        assertNotNull(service.generate(ALICE, "replacement", null).persisted().getId());
        assertEquals(MAX, countedKeys(ALICE));
    }

    @Test
    public void afterRevokingADisabledKey_generationWorksAgain() {
        List<ApiKey> keys = existingKeys(ALICE, MAX, true, null);
        ApiKey disabled = keys.get(0);
        service.setEnabled(disabled.getId(), false);
        assertThrows(ApiKeyService.KeyLimitReachedException.class, () -> service.generate(ALICE, "one more", null));

        service.revoke(disabled.getId());

        assertNotNull(service.generate(ALICE, "replacement", null).persisted().getId());
        assertEquals(MAX, countedKeys(ALICE));
    }

    @Test
    public void twoKeysInAMinute_thenRejectedUntilTheWindowHasPassed() {
        service.generate(ALICE, "first", null);
        service.generate(ALICE, "second", null);

        assertThrows(ApiKeyService.GenerationRateExceededException.class, () -> service.generate(ALICE, "third", null));
        assertEquals(2, countedKeys(ALICE));

        // another user is not affected
        assertNotNull(service.generate(BOB, "bob's", null).persisted().getId());

        pastTheRateWindow();
        assertNotNull(service.generate(ALICE, "third, later", null).persisted().getId());
        assertEquals(3, countedKeys(ALICE));
    }

    @Test
    public void aRejectedAttemptDoesNotExtendTheWindow() {
        service.generate(ALICE, "first", null);
        service.generate(ALICE, "second", null);

        clock.advance(Duration.ofSeconds(30));
        assertThrows(ApiKeyService.GenerationRateExceededException.class, () -> service.generate(ALICE, "too early", null));
        clock.advance(Duration.ofSeconds(29));
        assertThrows(ApiKeyService.GenerationRateExceededException.class, () -> service.generate(ALICE, "still too early", null));

        // one minute after the two keys, not one minute after the last rejected attempt
        clock.advance(Duration.ofSeconds(1));
        assertNotNull(service.generate(ALICE, "third", null).persisted().getId());
    }

    @Test
    public void parallelCalls_oneBelowTheMaximum_createExactlyOneKey() throws Exception {
        existingKeys(ALICE, MAX - 1, true, null);

        Outcome outcome = generateInParallel(ALICE);

        assertEquals(1, outcome.created.get(), outcome.toString());
        assertEquals(PARALLEL_CALLS - 1, outcome.keyLimit.get(), outcome.toString());
        assertEquals(MAX, apiKeyRepository.findByUsernameOrderByCreatedAsc(ALICE).size());
    }

    @Test
    public void parallelCalls_withNoKeys_createExactlyTwoKeys() throws Exception {
        Outcome outcome = generateInParallel(ALICE);

        assertEquals(ApiKeyGenerationRateLimiter.MAX_GENERATIONS_PER_WINDOW, outcome.created.get(), outcome.toString());
        assertEquals(PARALLEL_CALLS - ApiKeyGenerationRateLimiter.MAX_GENERATIONS_PER_WINDOW, outcome.rate.get(), outcome.toString());
        assertEquals(2, apiKeyRepository.findByUsernameOrderByCreatedAsc(ALICE).size());
    }

    // PARALLEL_CALLS threads, released together, each calling generate once for the user
    private Outcome generateInParallel(String username) throws Exception {
        Outcome outcome = new Outcome();
        CountDownLatch ready = new CountDownLatch(PARALLEL_CALLS);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_CALLS);
        try {
            List<Future<?>> calls = new ArrayList<>();
            for (int i = 0; i < PARALLEL_CALLS; i++) {
                String name = "parallel-" + i;
                calls.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(30, TimeUnit.SECONDS);
                    try {
                        service.generate(username, name, null);
                        outcome.created.incrementAndGet();
                    } catch (ApiKeyService.KeyLimitReachedException e) {
                        outcome.keyLimit.incrementAndGet();
                    } catch (ApiKeyService.GenerationRateExceededException e) {
                        outcome.rate.incrementAndGet();
                    }
                    return null;
                }));
            }
            assertTrue(ready.await(30, TimeUnit.SECONDS));
            go.countDown();
            for (Future<?> call : calls) {
                call.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        return outcome;
    }

    private static final class Outcome {
        private final AtomicInteger created = new AtomicInteger();
        private final AtomicInteger keyLimit = new AtomicInteger();
        private final AtomicInteger rate = new AtomicInteger();

        @Override
        public String toString() {
            return "created=" + created + " rejectedForKeyLimit=" + keyLimit + " rejectedForRate=" + rate;
        }
    }

    private static final class MovableClock extends Clock {
        private volatile Instant now;

        private MovableClock(Instant start) {
            this.now = start;
        }

        private void advance(Duration duration) {
            this.now = this.now.plus(duration);
        }

        @Override
        public Instant instant() {
            return this.now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
