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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.cache.Cache;
import javax.cache.CacheManager;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;

/**
 * Rate limit on API key generation (#239): a user may generate at most
 * {@link #MAX_GENERATIONS_PER_WINDOW} keys in any {@link #WINDOW}.
 *
 * <p>The times of a user's recent successful generations are kept in the
 * {@link CacheConfiguration#API_KEY_GENERATION_CACHE} cache. Only a successful generation is
 * recorded, so a rejected attempt does not extend the wait. The window itself is measured with
 * the clock against the stored times; the cache's expiry only removes entries nobody needs any
 * more.
 *
 * <p>{@link #isAllowed} followed by {@link #recordGeneration} is not atomic by itself. The
 * caller serialises both per user; {@code ApiKeyService.generate} does so with its per-user lock.
 */
@Component
public class ApiKeyGenerationRateLimiter {

    public static final int MAX_GENERATIONS_PER_WINDOW = 2;
    public static final Duration WINDOW = Duration.ofMinutes(1);

    private final CacheManager cacheManager;
    private final Clock clock;

    @Autowired
    public ApiKeyGenerationRateLimiter(CacheManager cacheManager) {
        this(cacheManager, Clock.systemUTC());
    }

    public ApiKeyGenerationRateLimiter(CacheManager cacheManager, Clock clock) {
        this.cacheManager = cacheManager;
        this.clock = clock;
    }

    /**
     * Whether the user may generate a key now. Reads only; a call that is then rejected leaves
     * the window as it was.
     */
    public boolean isAllowed(String username) {
        return recentGenerations(cache(), username).length < MAX_GENERATIONS_PER_WINDOW;
    }

    /**
     * Records a successful generation at the current time.
     */
    public void recordGeneration(String username) {
        Cache<String, long[]> cache = cache();
        if (cache == null) {
            return;
        }
        long[] recent = recentGenerations(cache, username);
        long[] updated = Arrays.copyOf(recent, recent.length + 1);
        updated[recent.length] = this.clock.millis();
        cache.put(username, updated);
    }

    private long[] recentGenerations(Cache<String, long[]> cache, String username) {
        long[] stored = cache == null ? null : cache.get(username);
        if (stored == null) {
            return new long[0];
        }
        long windowStart = this.clock.millis() - WINDOW.toMillis();
        return Arrays.stream(stored).filter(time -> time > windowStart).toArray();
    }

    // Null only where no cache manager is wired with this cache; generation is then not limited.
    private Cache<String, long[]> cache() {
        return this.cacheManager.getCache(CacheConfiguration.API_KEY_GENERATION_CACHE, String.class, long[].class);
    }
}
