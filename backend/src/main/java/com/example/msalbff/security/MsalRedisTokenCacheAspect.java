package com.example.msalbff.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.microsoft.aad.msal4j.ITokenCacheAccessAspect;
import com.microsoft.aad.msal4j.ITokenCacheAccessContext;

@Component
@ConditionalOnProperty(prefix = "app.token-cache.redis", name = "enabled", havingValue = "true")
public class MsalRedisTokenCacheAspect implements ITokenCacheAccessAspect {

    private static final ThreadLocal<String> PARTITION_KEY = new ThreadLocal<>();

    private static final int DEFAULT_L1_MAX_ENTRIES = 10_000;

    private final StringRedisTemplate redis;
    private final Duration expirySkew;
    private final String keyPrefix;

    private final boolean l1Enabled;
    private final int l1MaxEntries;
    private final Map<String, L1Entry> l1Cache;

    public MsalRedisTokenCacheAspect(
            StringRedisTemplate redis,
            @Value("${app.token-cache.redis.expiry-skew-seconds:60}") long expirySkewSeconds,
            @Value("${app.token-cache.redis.key-prefix:msal:obo:}") String keyPrefix,
            @Value("${app.token-cache.redis.l1.enabled:false}") boolean l1Enabled,
            @Value("${app.token-cache.redis.l1.max-entries:" + DEFAULT_L1_MAX_ENTRIES + "}") int l1MaxEntries) {
        this.redis = Objects.requireNonNull(redis);
        this.expirySkew = Duration.ofSeconds(expirySkewSeconds);
        this.keyPrefix = Objects.requireNonNull(keyPrefix);
        this.l1Enabled = l1Enabled;
        this.l1MaxEntries = l1MaxEntries > 0 ? l1MaxEntries : DEFAULT_L1_MAX_ENTRIES;
        this.l1Cache = this.l1Enabled ? new ConcurrentHashMap<>() : Map.of();
    }

    @Override
    public void beforeCacheAccess(ITokenCacheAccessContext context) {
        String cacheKey = buildCacheKey(context);

        if (l1Enabled) {
            String local = l1Get(cacheKey);
            if (local != null && !local.isBlank()) {
                byte[] bytes = Base64.getDecoder().decode(local);
                context.tokenCache().deserialize(new String(bytes, StandardCharsets.UTF_8));
                return;
            }
        }

        String serialized = redis.opsForValue().get(cacheKey);
        if (serialized == null || serialized.isBlank()) {
            return;
        }

        if (l1Enabled) {
            // Cache it locally for follow-up requests landing on the same pod.
            // TTL is aligned to the earliest JWT exp found in the serialized cache.
            Duration ttl = computeTtlFromSerializedCache(serialized, expirySkew);
            if (!ttl.isNegative() && !ttl.isZero()) {
                l1Put(cacheKey, serialized, ttl);
            }
        }
        byte[] bytes = Base64.getDecoder().decode(serialized);
        context.tokenCache().deserialize(new String(bytes, StandardCharsets.UTF_8));
    }

    private static Duration computeTtlFromSerializedCache(String b64SerializedCache, Duration skew) {
        try {
            byte[] bytes = Base64.getDecoder().decode(b64SerializedCache);
            String serialized = new String(bytes, StandardCharsets.UTF_8);
            Instant earliestExp = JwtExpExtractor.findEarliestJwtExp(serialized);
            if (earliestExp == null) {
                return Duration.ofMinutes(5);
            }
            Duration ttl = Duration.between(Instant.now(), earliestExp).minus(skew);
            if (ttl.compareTo(Duration.ofSeconds(5)) < 0) {
                return Duration.ZERO;
            }
            return ttl;
        } catch (Exception ex) {
            return Duration.ofMinutes(5);
        }
    }

    @Override
    public void afterCacheAccess(ITokenCacheAccessContext context) {
        if (!context.hasCacheChanged()) {
            return;
        }

        String cacheKey = buildCacheKey(context);
        String serialized = context.tokenCache().serialize();
        String b64 = Base64.getEncoder().encodeToString(serialized.getBytes(StandardCharsets.UTF_8));

        Duration ttl = computeTtlFromOboResult(context, expirySkew);
        if (ttl.isNegative() || ttl.isZero()) {
            // Avoid writing immediately-expired entries; let MSAL fetch fresh.
            return;
        }

        redis.opsForValue().set(cacheKey, b64, ttl);

        if (l1Enabled) {
            l1Put(cacheKey, b64, ttl);
        }
    }

    private String l1Get(String cacheKey) {
        L1Entry entry = l1Cache.get(cacheKey);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAt != null && Instant.now().isAfter(entry.expiresAt)) {
            l1Cache.remove(cacheKey, entry);
            return null;
        }
        return entry.value;
    }

    private void l1Put(String cacheKey, String value, Duration ttl) {
        if (value == null || value.isBlank()) {
            return;
        }

        // Best-effort cap; avoid heavy eviction logic.
        if (l1Cache.size() >= l1MaxEntries) {
            l1Cache.clear();
        }

        Instant expiresAt = null;
        if (ttl != null && !ttl.isNegative() && !ttl.isZero()) {
            expiresAt = Instant.now().plus(ttl);
        }
        l1Cache.put(cacheKey, new L1Entry(value, expiresAt));
    }

    private static final class L1Entry {
        private final String value;
        private final Instant expiresAt;

        private L1Entry(String value, Instant expiresAt) {
            this.value = value;
            this.expiresAt = expiresAt;
        }
    }

    private String buildCacheKey(ITokenCacheAccessContext context) {
        // MSAL4J 1.13.x doesn't expose request context data from ITokenCacheAccessContext.
        // We instead pass the partition key via ThreadLocal for the duration of acquireToken().
        String partitionKey = PARTITION_KEY.get();
        if (partitionKey == null || partitionKey.isBlank()) {
            partitionKey = "default";
        }
        return keyPrefix + partitionKey;
    }

    public static void setPartitionKey(String partitionKey) {
        if (partitionKey == null || partitionKey.isBlank()) {
            PARTITION_KEY.remove();
            return;
        }
        PARTITION_KEY.set(partitionKey);
    }

    public static void clearPartitionKey() {
        PARTITION_KEY.remove();
    }

    static Duration computeTtlFromOboResult(ITokenCacheAccessContext context, Duration skew) {
        // Minimal TTL computation: try to find any JWT access token in the cache
        // and use its exp as an upper bound. If unknown, fall back to a small TTL.
        // The serialized cache is a JSON payload containing access tokens; we avoid deep parsing
        // and just look for a JWT-like token and parse its exp claim.

        String serialized = context.tokenCache().serialize();
        Instant earliestExp = JwtExpExtractor.findEarliestJwtExp(serialized);
        if (earliestExp == null) {
            return Duration.ofMinutes(5);
        }

        Instant now = Instant.now();
        Duration ttl = Duration.between(now, earliestExp).minus(skew);
        if (ttl.compareTo(Duration.ofSeconds(5)) < 0) {
            return Duration.ZERO;
        }
        return ttl;
    }

    static final class JwtExpExtractor {
        private JwtExpExtractor() {
        }

        static Instant findEarliestJwtExp(String text) {
            if (text == null || text.isBlank()) {
                return null;
            }

            Instant earliest = null;
            int idx = 0;
            while (idx < text.length()) {
                int dot1 = text.indexOf('.', idx);
                if (dot1 < 0) {
                    break;
                }
                int dot2 = text.indexOf('.', dot1 + 1);
                if (dot2 < 0) {
                    break;
                }

                // crude: ensure there are reasonable header/payload lengths
                int start = Math.max(0, dot1 - 2000);
                int end = Math.min(text.length(), dot2 + 2000);

                // scan back to token start
                int tokenStart = dot1;
                while (tokenStart > start && isJwtChar(text.charAt(tokenStart - 1))) {
                    tokenStart--;
                }

                int tokenEnd = dot2;
                while (tokenEnd < end && isJwtChar(text.charAt(tokenEnd))) {
                    tokenEnd++;
                }

                String candidate = text.substring(tokenStart, tokenEnd);
                Instant exp = tryParseExp(candidate);
                if (exp != null) {
                    if (earliest == null || exp.isBefore(earliest)) {
                        earliest = exp;
                    }
                }

                idx = dot2 + 1;
            }
            return earliest;
        }

        private static boolean isJwtChar(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.';
        }

        private static Instant tryParseExp(String jwt) {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                return null;
            }

            String payload = parts[1];
            try {
                byte[] decoded = Base64.getUrlDecoder().decode(payload);
                String json = new String(decoded, StandardCharsets.UTF_8);

                // quick parse: find "exp":<number>
                int expIdx = json.indexOf("\"exp\"");
                if (expIdx < 0) {
                    return null;
                }
                int colon = json.indexOf(':', expIdx);
                if (colon < 0) {
                    return null;
                }
                int i = colon + 1;
                while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
                    i++;
                }
                int j = i;
                while (j < json.length() && Character.isDigit(json.charAt(j))) {
                    j++;
                }
                if (j == i) {
                    return null;
                }
                long expSeconds = Long.parseLong(json.substring(i, j));
                return Instant.ofEpochSecond(expSeconds);
            } catch (Exception ex) {
                return null;
            }
        }
    }
}
