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

import org.airsonic.player.build.UnmodifiableResult;
import org.airsonic.player.domain.ApiKey;
import org.airsonic.player.repository.ApiKeyRepository;
import org.airsonic.player.service.cache.ApiKeyGenerationRateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.PostConstruct;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Storage layer for the OpenSubsonic {@code apiKeyAuthentication} extension (#145).
 * <p>
 * Keys are issued from {@link SecureRandom}, formatted as {@code ap_<43-char-base64url>}, and
 * persisted ONLY as {@code HMAC-SHA-256(rawKey, serverPepper)} hex. The raw key is returned
 * exactly once at issuance ({@link #generate}); after that, neither the database nor the logs
 * contain anything that can re-derive it. Lookup ({@link #resolve}) recomputes the HMAC and
 * queries by the unique {@code key_hash} column — constant-time equality is guaranteed by the
 * database UNIQUE index and the deterministic HMAC.
 * <p>
 * The pepper is a server secret bootstrapped on first use into {@code airsonic.properties}
 * (key {@code ApiKeyPepper}), mirroring the {@code JWTKey} pattern. It is intentionally NOT
 * stored in the database — a DB exfiltration alone must not be enough to brute-force keys.
 * Losing the pepper invalidates all keys; this is documented in the release notes for the PR
 * that wires this service into the filter chain.
 * <p>
 * Authentication (PR-B) and key-management UI (PR-C) consume this surface; PR-A intentionally
 * does NOT update {@code last_used} (that's the throttled hot-path concern of PR-B).
 */
@Service
public class ApiKeyService {

    private static final Logger LOG = LoggerFactory.getLogger(ApiKeyService.class);

    static final String KEY_PREFIX = "ap_";
    private static final int KEY_RANDOM_BYTES = 32;
    private static final int PEPPER_BYTES = 32;
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    /**
     * Keys a user may have at the same time (#239). Every key that has not expired counts,
     * enabled or disabled: a disabled key can be enabled again, so leaving it out would let a
     * user make room by disabling keys. Expired and revoked keys do not count.
     */
    public static final int MAX_KEYS_PER_USER = 20;

    private final SettingsService settingsService;
    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyGenerationRateLimiter generationRateLimiter;
    private final SecureRandom secureRandom = new SecureRandom();

    // One lock per user who has generated a key; see generate(). The entries stay: the map is
    // bounded by the number of users.
    private final ConcurrentMap<String, ReentrantLock> generationLocks = new ConcurrentHashMap<>();

    private volatile byte[] pepper;

    public ApiKeyService(SettingsService settingsService, ApiKeyRepository apiKeyRepository,
            ApiKeyGenerationRateLimiter generationRateLimiter) {
        this.settingsService = settingsService;
        this.apiKeyRepository = apiKeyRepository;
        this.generationRateLimiter = generationRateLimiter;
    }

    @PostConstruct
    void bootstrapPepper() {
        String stored = settingsService.getApiKeyPepper();
        if (stored == null || stored.isBlank()) {
            byte[] generated = new byte[PEPPER_BYTES];
            secureRandom.nextBytes(generated);
            // Set the in-memory pepper BEFORE attempting persistence so the service stays
            // usable for this boot even if save() fails — the next boot would regenerate and
            // invalidate any keys issued during this boot, which is the documented operational
            // risk, but resolve() / generate() still work in-process rather than NPE-ing.
            this.pepper = generated;
            String encoded = Base64.getEncoder().encodeToString(generated);
            settingsService.setApiKeyPepper(encoded);
            settingsService.save();
            LOG.info("Generated new API key pepper.");
            return;
        }
        this.pepper = Base64.getDecoder().decode(stored);
    }

    /**
     * Generate and persist a new API key for the given user. Returns the raw key as the caller
     * must show it exactly once — neither this method nor any downstream code stores or logs it.
     * The persisted {@link ApiKey} carries only the HMAC.
     * <p>
     * Two limits apply per user (#239): at most {@link #MAX_KEYS_PER_USER} unexpired keys,
     * and at most {@link ApiKeyGenerationRateLimiter#MAX_GENERATIONS_PER_WINDOW} generations per
     * {@link ApiKeyGenerationRateLimiter#WINDOW}. The cap is checked first. A rejected call
     * creates nothing and does not count toward the rate.
     * <p>
     * This method is deliberately not transactional. It takes the user's lock and only then
     * calls the transactional {@link #generateWithinLimits}, so the transaction has committed
     * before the lock is released and the next call for the same user counts this key. With
     * the lock taken inside the transaction, a second call could count before the first commit.
     *
     * @throws KeyLimitReachedException        the user already has the maximum number of keys
     * @throws GenerationRateExceededException the user generated too many keys in a short time
     */
    public GeneratedApiKey generate(String username, String name, Instant expiresAt) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username is required");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        ReentrantLock lock = generationLocks.computeIfAbsent(username, u -> new ReentrantLock());
        lock.lock();
        try {
            GeneratedApiKey generated = generateWithinLimits(username, name, expiresAt);
            generationRateLimiter.recordGeneration(username);
            return generated;
        } finally {
            lock.unlock();
        }
    }

    // Called with the user's generation lock held.
    @Transactional
    GeneratedApiKey generateWithinLimits(String username, String name, Instant expiresAt) {
        Instant now = Instant.now();
        if (apiKeyRepository.countUnexpired(username, now) >= MAX_KEYS_PER_USER) {
            LOG.info("API key generation rejected: user has reached the cap of {} keys (enabled or disabled, not expired) [user={}]",
                    MAX_KEYS_PER_USER, forLog(username));
            throw new KeyLimitReachedException();
        }
        if (!generationRateLimiter.isAllowed(username)) {
            LOG.info("API key generation rejected: rate limit of {} keys per {} seconds reached [user={}]",
                    ApiKeyGenerationRateLimiter.MAX_GENERATIONS_PER_WINDOW,
                    ApiKeyGenerationRateLimiter.WINDOW.toSeconds(), forLog(username));
            throw new GenerationRateExceededException();
        }
        byte[] random = new byte[KEY_RANDOM_BYTES];
        secureRandom.nextBytes(random);
        String rawKey = KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        String hash = hash(rawKey);
        ApiKey entity = new ApiKey(username, hash, name.trim(), now, expiresAt);
        apiKeyRepository.save(entity);
        return new GeneratedApiKey(rawKey, entity);
    }

    // no control characters in a log line
    private static String forLog(String username) {
        return username.replaceAll("\\p{Cntrl}", "?");
    }

    /**
     * Resolve a presented raw key to the persisted {@link ApiKey}, if the hash exists, the key
     * is enabled, and (when present) has not expired. Read-only — does NOT update last_used.
     * Delegates to {@link #resolveWithReason} so there is a single lookup path (#284).
     */
    @Transactional(readOnly = true)
    public Optional<ApiKey> resolve(String rawKey) {
        if (resolveWithReason(rawKey) instanceof ResolveResult.Resolved(ApiKey key)) {
            return Optional.of(key);
        }
        return Optional.empty();
    }

    /**
     * Resolve a presented raw key like {@link #resolve}, but report WHICH state rejected it:
     * unknown (no matching hash), disabled, or expired (#284). The DB lookup runs for every
     * mode before either state check — the same order resolve has always used — so no
     * timing branch distinguishes the modes. The reason is for the operator audit sink only;
     * callers must never let it reach a client response (the #145/#237 enumeration-oracle
     * defence depends on that).
     */
    @Transactional(readOnly = true)
    public ResolveResult resolveWithReason(String rawKey) {
        if (rawKey == null || rawKey.isBlank() || !rawKey.startsWith(KEY_PREFIX)) {
            return new ResolveResult.Unknown();
        }
        String hash;
        try {
            hash = hash(rawKey);
        } catch (IllegalStateException x) {
            // HMAC misconfiguration (e.g. pepper not initialised) — log so operators can
            // diagnose; the raw key is not part of the exception's data so logging the
            // exception is safe.
            LOG.warn("Failed to HMAC API key candidate; check pepper configuration", x);
            return new ResolveResult.Unknown();
        }
        Optional<ApiKey> found = apiKeyRepository.findByKeyHash(hash);
        if (found.isEmpty()) {
            return new ResolveResult.Unknown();
        }
        ApiKey key = found.get();
        if (!key.isEnabled()) {
            return new ResolveResult.Disabled(key);
        }
        if (key.getExpiresAt() != null && !key.getExpiresAt().isAfter(Instant.now())) {
            return new ResolveResult.Expired(key);
        }
        return new ResolveResult.Resolved(key);
    }

    @Transactional(readOnly = true)
    @UnmodifiableResult
    public List<ApiKey> list(String username) {
        if (username == null || username.isBlank()) {
            return List.of();
        }
        return Collections.unmodifiableList(apiKeyRepository.findByUsernameOrderByCreatedAsc(username));
    }

    @Transactional
    public void revoke(Integer id) {
        if (id == null) {
            return;
        }
        apiKeyRepository.deleteById(id);
    }

    @Transactional
    public Optional<ApiKey> setEnabled(Integer id, boolean enabled) {
        if (id == null) {
            return Optional.empty();
        }
        return apiKeyRepository.findById(id).map(k -> {
            k.setEnabled(enabled);
            return apiKeyRepository.save(k);
        });
    }

    /**
     * Update {@code last_used} on the given key, but only when the stored value is null or
     * older than {@code throttle}. Called from the auth hot path (per-request authentication)
     * — the throttle keeps the DB write rare, since the entity is already in hand from a
     * preceding {@link #resolve} the caller doesn't pay an extra read.
     */
    @Transactional
    public void markUsed(ApiKey apiKey, Duration throttle) {
        if (apiKey == null || apiKey.getId() == null || throttle == null) {
            return;
        }
        Instant now = Instant.now();
        Instant lastUsed = apiKey.getLastUsed();
        if (lastUsed != null && lastUsed.isAfter(now.minus(throttle))) {
            return;
        }
        apiKey.setLastUsed(now);
        apiKeyRepository.save(apiKey);
    }

    String hash(String rawKey) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(pepper, HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(rawKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException x) {
            // HmacSHA256 is a JCE standard required to be present in every JDK. If it isn't,
            // the runtime is broken in a way that has nothing to do with this code.
            throw new IllegalStateException("HMAC-SHA-256 unavailable", x);
        }
    }

    /**
     * Pair returned by {@link #generate}: the raw key (caller's responsibility to show once)
     * and the persisted entity (id, name, created, etc. — but NOT the raw key).
     */
    public record GeneratedApiKey(String rawKey, ApiKey persisted) {
    }

    /**
     * The user already has {@link #MAX_KEYS_PER_USER} unexpired keys (#239). The message
     * carries no number; what the user is told comes from the i18n bundles.
     */
    public static class KeyLimitReachedException extends RuntimeException {
        public KeyLimitReachedException() {
            super("Maximum number of API keys reached");
        }
    }

    /**
     * The user generated too many keys within the rate window (#239).
     */
    public static class GenerationRateExceededException extends RuntimeException {
        public GenerationRateExceededException() {
            super("Too many API keys generated in a short time");
        }
    }

    /**
     * Outcome of {@link #resolveWithReason} (#284): which state the presented key was in.
     * {@code Disabled} and {@code Expired} carry the matched entity so the audit log can be
     * keyed on the key id; {@code Unknown} has no entity by definition. The distinction is
     * for the operator audit sink ONLY — it must never surface in a client-facing response.
     */
    public sealed interface ResolveResult {
        record Resolved(ApiKey apiKey) implements ResolveResult {
        }

        record Unknown() implements ResolveResult {
        }

        record Disabled(ApiKey apiKey) implements ResolveResult {
        }

        record Expired(ApiKey apiKey) implements ResolveResult {
        }
    }
}
