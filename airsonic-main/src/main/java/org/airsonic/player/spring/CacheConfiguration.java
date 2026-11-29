package org.airsonic.player.spring;

import org.airsonic.player.config.AirsonicHomeConfig;
import org.airsonic.player.domain.CoverArt;
import org.airsonic.player.domain.MediaFile;
import org.airsonic.player.domain.Playlist;
import org.airsonic.player.domain.User;
import org.airsonic.player.domain.UserSettings;
import org.airsonic.player.service.cache.PlaylistCache.PlaylistUserList;
import org.ehcache.config.builders.CacheConfigurationBuilder;
import org.ehcache.config.builders.ConfigurationBuilder;
import org.ehcache.config.builders.ExpiryPolicyBuilder;
import org.ehcache.config.builders.ResourcePoolsBuilder;
import org.ehcache.config.units.EntryUnit;
import org.ehcache.event.CacheEvent;
import org.ehcache.event.CacheEventListener;
import org.ehcache.event.EventType;
import org.ehcache.impl.config.event.DefaultCacheEventListenerConfiguration;
import org.ehcache.impl.config.persistence.DefaultPersistenceConfiguration;
import org.ehcache.jsr107.EhcacheCachingProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.AdviceMode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.cache.Caching;
import javax.cache.spi.CachingProvider;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Optional;

@Configuration
@EnableCaching(proxyTargetClass = true, mode = AdviceMode.ASPECTJ) // AspectJ used so classes calling methods on self can benefit from the cache
public class CacheConfiguration {

    public static final String USER_CACHE = "userCache";
    public static final String USER_SETTINGS_CACHE = "userSettingsCache";
    public static final String MEDIA_FILE_PATH_CACHE = "mediaFilePathCache";
    public static final String MEDIA_FILE_ID_CACHE = "mediaFileIdCache";
    public static final String COVER_ART_CACHE = "coverArtCache";
    public static final String PLAYLIST_CACHE = "playlistCache";
    public static final String PLAYLIST_USERS_CACHE = "playlistUsersCache";
    public static final String ARTIST_BY_NAME_CACHE = "artistByNameCache";
    public static final String LEGACY_AUTH_WARNING_CACHE = "legacyAuthWarningCache";
    public static final String API_KEY_GENERATION_CACHE = "apiKeyGenerationCache";


    @Autowired
    private AirsonicHomeConfig homeConfig;
    @Bean
    public javax.cache.CacheManager jCacheCacheManager() {
        CachingProvider provider = Caching.getCachingProvider("org.ehcache.jsr107.EhcacheCachingProvider");
        EhcacheCachingProvider ehcacheCachingProvider = (EhcacheCachingProvider) provider;
        return ehcacheCachingProvider.getCacheManager(
                ehcacheCachingProvider.getDefaultURI(),
                createConfig(provider.getDefaultClassLoader()));
    }

    private org.ehcache.config.Configuration createConfig(final ClassLoader cl) {
        ResourcePoolsBuilder pools = ResourcePoolsBuilder.newResourcePoolsBuilder()
                .heap(1000L, EntryUnit.ENTRIES);
        // The artist-by-name cache covers every distinct contributor name a track can carry
        // (composer, lyricist, conductor, performer, …) on top of the album-artist namespace,
        // so its keyspace is several times the artist row count. Larger heap matches that.
        ResourcePoolsBuilder artistByNamePools = ResourcePoolsBuilder.newResourcePoolsBuilder()
                .heap(10000L, EntryUnit.ENTRIES);
        // If needed, but will need to register serializers for the objects being stored
        // .offheap(10L, MemoryUnit.MB)
        // .disk(20, MemoryUnit.MB, false);

        DefaultCacheEventListenerConfiguration cacheLogging = new DefaultCacheEventListenerConfiguration(EnumSet.allOf(EventType.class), CacheLogger.class);

        return ConfigurationBuilder.newConfigurationBuilder()
                .withService(new DefaultPersistenceConfiguration(homeConfig.getAirsonicHome().resolve("cache").toFile()))
                .withCache(USER_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(String.class, User.class, pools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofDays(2)))
                                .withService(cacheLogging))
                .withCache(USER_SETTINGS_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(String.class, UserSettings.class, pools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofDays(2)))
                                .withService(cacheLogging))
                .withCache(MEDIA_FILE_PATH_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(String.class, MediaFile.class, pools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofHours(2)))
                                .withService(cacheLogging))
                .withCache(MEDIA_FILE_ID_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(Integer.class, MediaFile.class, pools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofHours(2)))
                                .withService(cacheLogging))
                .withCache(COVER_ART_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(String.class, CoverArt.class, pools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofDays(2)))
                                .withService(cacheLogging))
                .withCache(PLAYLIST_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(Integer.class, Playlist.class, pools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofDays(10)))
                                .withService(cacheLogging))
                .withCache(PLAYLIST_USERS_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(Integer.class, PlaylistUserList.class, pools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofDays(10)))
                                .withService(cacheLogging))
                // Value type is Optional.class (erased) so cached misses can be stored as
                // Optional.empty — JSR-107 forbids null values, and missing contributor names
                // (composer/lyricist credits that aren't catalogued artists) dominate the
                // lookups, so caching misses is the load-bearing part of this cache.
                .withCache(ARTIST_BY_NAME_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(String.class, Optional.class, artistByNamePools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofDays(1)))
                                .withService(cacheLogging))
                // Per-(user, client, method) suppression marker for the legacy-auth deprecation
                // WARN (#145). Bounded heap is the DoS guard against an attacker varying client
                // strings to balloon the entry count; the 24h TTL keeps the warning useful while
                // not spamming operator logs. Value is Boolean.TRUE (JSR-107 forbids null values
                // and the presence/absence of the key is the only signal).
                .withCache(LEGACY_AUTH_WARNING_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(String.class, Boolean.class, artistByNamePools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofDays(1)))
                                .withService(cacheLogging))
                // Per-user times of recent API key generations, for the generation rate limit
                // (#239). An entry is rewritten on every successful generation and expires one
                // minute after the last one, which is the length of the rate window. The value
                // holds timestamps only, never key material.
                .withCache(API_KEY_GENERATION_CACHE,
                        CacheConfigurationBuilder.newCacheConfigurationBuilder(String.class, long[].class, artistByNamePools)
                                .withClassLoader(cl)
                                .withExpiry(ExpiryPolicyBuilder.timeToLiveExpiration(Duration.ofMinutes(1)))
                                .withService(cacheLogging))
                .build();
    }

    public static class CacheLogger implements CacheEventListener<Object, Object> {
        private static final Logger LOG = LoggerFactory.getLogger(CacheLogger.class);

        @Override
        public void onEvent(CacheEvent<?, ?> cacheEvent) {
            LOG.debug("Cache Key: {} | EventType: {} | Old value: {} | New value: {}", cacheEvent.getKey(),
                    cacheEvent.getType(), cacheEvent.getOldValue(), cacheEvent.getNewValue());
        }
    }

}
