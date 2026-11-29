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
package org.airsonic.player.service.cache;

import org.airsonic.player.spring.CacheConfiguration;
import org.ehcache.config.builders.CacheConfigurationBuilder;
import org.ehcache.config.builders.ConfigurationBuilder;
import org.ehcache.config.builders.ExpiryPolicyBuilder;
import org.ehcache.config.builders.ResourcePoolsBuilder;
import org.ehcache.config.units.EntryUnit;
import org.ehcache.jsr107.EhcacheCachingProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.cache.CacheManager;
import javax.cache.Caching;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ApiKeyGenerationRateLimiter} on a real EhCache cache declared like the production one
 * (#239). Time is a clock the test moves; nothing here waits.
 */
class ApiKeyGenerationRateLimiterTest {

    private static final Instant START = Instant.parse("2026-01-01T12:00:00Z");

    private CacheManager cacheManager;
    private MovableClock clock;
    private ApiKeyGenerationRateLimiter limiter;

    @BeforeEach
    void setUp() {
        EhcacheCachingProvider provider =
                (EhcacheCachingProvider) Caching.getCachingProvider("org.ehcache.jsr107.EhcacheCachingProvider");
        cacheManager = provider.getCacheManager(
                provider.getDefaultURI(),
                ConfigurationBuilder.newConfigurationBuilder()
                        .withCache(CacheConfiguration.API_KEY_GENERATION_CACHE,
                                CacheConfigurationBuilder.newCacheConfigurationBuilder(
                                                String.class, long[].class,
                                                ResourcePoolsBuilder.newResourcePoolsBuilder().heap(100L, EntryUnit.ENTRIES))
                                        .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofMinutes(1))))
                        .build());
        clock = new MovableClock(START);
        limiter = new ApiKeyGenerationRateLimiter(cacheManager, clock);
    }

    @AfterEach
    void tearDown() {
        cacheManager.close();
    }

    @Test
    void twoGenerationsAreAllowed_theThirdIsNot() {
        assertTrue(limiter.isAllowed("alice"));
        limiter.recordGeneration("alice");
        assertTrue(limiter.isAllowed("alice"));
        limiter.recordGeneration("alice");

        assertFalse(limiter.isAllowed("alice"));
    }

    @Test
    void anotherUserIsNotAffected() {
        limiter.recordGeneration("alice");
        limiter.recordGeneration("alice");

        assertFalse(limiter.isAllowed("alice"));
        assertTrue(limiter.isAllowed("bob"));
    }

    @Test
    void allowedAgainOnceTheWindowHasPassed() {
        limiter.recordGeneration("alice");
        limiter.recordGeneration("alice");

        clock.advance(ApiKeyGenerationRateLimiter.WINDOW.minusSeconds(1));
        assertFalse(limiter.isAllowed("alice"));

        clock.advance(Duration.ofSeconds(1));
        assertTrue(limiter.isAllowed("alice"));
    }

    @Test
    void theWindowSlides_eachGenerationLeavesItOnItsOwn() {
        limiter.recordGeneration("alice");
        clock.advance(Duration.ofSeconds(40));
        limiter.recordGeneration("alice");
        assertFalse(limiter.isAllowed("alice"));

        // 60 s after the first: one slot is free again
        clock.advance(Duration.ofSeconds(20));
        assertTrue(limiter.isAllowed("alice"));
        limiter.recordGeneration("alice");
        assertFalse(limiter.isAllowed("alice"));

        // 60 s after the second
        clock.advance(Duration.ofSeconds(40));
        assertTrue(limiter.isAllowed("alice"));
    }

    @Test
    void aRefusedCheckDoesNotExtendTheWindow() {
        limiter.recordGeneration("alice");
        limiter.recordGeneration("alice");

        clock.advance(Duration.ofSeconds(30));
        assertFalse(limiter.isAllowed("alice"));
        assertFalse(limiter.isAllowed("alice"));
        clock.advance(Duration.ofSeconds(29));
        assertFalse(limiter.isAllowed("alice"));

        // one minute after the two generations, whatever was asked in between
        clock.advance(Duration.ofSeconds(1));
        assertTrue(limiter.isAllowed("alice"));
    }

    static final class MovableClock extends Clock {
        private Instant now;

        MovableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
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
