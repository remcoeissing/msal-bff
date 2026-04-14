package com.example.msalbff.service;

import com.example.msalbff.dto.Ride;
import com.example.msalbff.security.MsalRedisTokenCacheAspect;
import com.microsoft.aad.msal4j.ConfidentialClientApplication;
import com.microsoft.aad.msal4j.IAuthenticationResult;
import com.microsoft.aad.msal4j.OnBehalfOfParameters;
import com.microsoft.aad.msal4j.UserAssertion;
import com.microsoft.applicationinsights.TelemetryClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * Service that calls the downstream rides API on behalf of the user.
 *
 * It performs an On-Behalf-Of token exchange using MSAL4J and logs
 * the token acquisition duration to Application Insights.
 */
@Service
@ConditionalOnProperty(prefix = "rides.api", name = "enabled", havingValue = "true")
public class RidesService {

    private static final Logger logger = LoggerFactory.getLogger(RidesService.class);

    private final RestTemplate restTemplate;
    private final TelemetryClient telemetryClient;
    private final ConfidentialClientApplication confidentialClientApplication;
    private final String ridesApiBaseUrl;
    private final String ridesApiScope;
    private final String tenantId;
    private final String clientId;
    private final String clientSecretFingerprint;
    private final String clientSecret;
    private final boolean enableTokenCache;
    private final boolean redisTokenCacheEnabled;

    public RidesService(RestTemplate restTemplate,
                        TelemetryClient telemetryClient,
                        @Value("${azure.activedirectory.client-id}") String clientId,
                        @Value("${azure.activedirectory.client-secret}") String clientSecret,
                        @Value("${azure.activedirectory.tenant-id}") String tenantId,
                        @Value("${rides.api.base-url}") String ridesApiBaseUrl,
                        @Value("${rides.api.scope}") String ridesApiScope,
                        @Value("${azure.activedirectory.enableTokenCache:${AZURE_ACTIVEDIRECTORY_ENABLE_TOKEN_CACHE:${AZURE_ACTIVEDIRECTORY_ENABLETOKENCACHE:false}}}") boolean enableTokenCache,
                        @Value("${app.token-cache.redis.enabled:false}") boolean redisTokenCacheEnabled,
                        org.springframework.beans.factory.ObjectProvider<MsalRedisTokenCacheAspect> msalRedisTokenCacheAspectProvider) {
        this.restTemplate = restTemplate;
        this.telemetryClient = telemetryClient;
        this.ridesApiBaseUrl = ridesApiBaseUrl;
        this.ridesApiScope = ridesApiScope;
        this.tenantId = clientSecretSafeValue(tenantId);
        this.clientId = clientSecretSafeValue(clientId);
        this.clientSecretFingerprint = fingerprintSecret(clientSecret);
        this.clientSecret = clientSecret;
        this.enableTokenCache = enableTokenCache;
        this.redisTokenCacheEnabled = redisTokenCacheEnabled;

        try {
            String authority = "https://login.microsoftonline.com/" + tenantId;
                ConfidentialClientApplication.Builder builder = ConfidentialClientApplication
                    .builder(clientId, com.microsoft.aad.msal4j.ClientCredentialFactory.createFromSecret(clientSecret))
                    .authority(authority);

                if (redisTokenCacheEnabled) {
                    MsalRedisTokenCacheAspect aspect = msalRedisTokenCacheAspectProvider.getIfAvailable();
                    if (aspect == null) {
                        throw new IllegalStateException("Redis token cache is enabled but MsalRedisTokenCacheAspect bean is not available");
                    }
                    builder.setTokenCacheAccessAspect(aspect);
                }

                this.confidentialClientApplication = builder.build();

            logger.info(
                    "Initialized rides OBO client with tenantId={}, clientId={}, clientSecretFingerprint={}, ridesApiScope={}, ridesApiBaseUrl={}, tokenCacheEnabled={}",
                    this.tenantId,
                    this.clientId,
                    this.clientSecretFingerprint,
                    this.ridesApiScope,
                    this.ridesApiBaseUrl,
                    (this.enableTokenCache || this.redisTokenCacheEnabled));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize ConfidentialClientApplication", ex);
        }
    }

    /**
     * Fetch all rides from the downstream rides API using an OBO token.
     *
     * @param userAccessToken the access token from the incoming request cookie
     * @return list of rides
     */
    public List<Ride> getRides(String userAccessToken) {
        if (userAccessToken == null || userAccessToken.isEmpty()) {
            throw new IllegalArgumentException("User access token is required for OBO flow");
        }

        IAuthenticationResult result;
        long startNanos = System.nanoTime();
        try {
            logger.info(
                "Acquiring rides OBO token with tenantId={}, clientId={}, clientSecretFingerprint={}, ridesApiScope={}",
                tenantId,
                clientId,
                clientSecretFingerprint,
                ridesApiScope);

            OnBehalfOfParameters parameters = OnBehalfOfParameters
                    .builder(Collections.singleton(ridesApiScope), new UserAssertion(userAccessToken))
                    // If Redis token cache is enabled, MSAL cache must be enabled as well.
                    .skipCache((enableTokenCache || redisTokenCacheEnabled) ? Boolean.FALSE : Boolean.TRUE)
                    .build();

            if (redisTokenCacheEnabled) {
                String partitionKey = buildOboCachePartitionKey(userAccessToken);
                MsalRedisTokenCacheAspect.setPartitionKey(partitionKey);
            }
            try {
                result = confidentialClientApplication.acquireToken(parameters).join();
            } finally {
                if (redisTokenCacheEnabled) {
                    MsalRedisTokenCacheAspect.clearPartitionKey();
                }
            }
        } catch (Exception ex) {
            logger.error("Failed to acquire OBO token for rides API", ex);
            throw new IllegalStateException("Failed to acquire token for rides API", ex);
        } finally {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            telemetryClient.trackMetric("BackendRidesTokenFetchDurationMs", durationMs);
            telemetryClient.flush();
            logger.info("Rides API token acquisition took {} ms", durationMs);
        }

        String oboAccessToken = result.accessToken();
        logger.info("Successfully acquired OBO token for rides API, scopes: {}", result.scopes());
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(oboAccessToken);

        HttpEntity<Void> entity = new HttpEntity<>(headers);

        String url = ridesApiBaseUrl.endsWith("/") ? ridesApiBaseUrl + "rides" : ridesApiBaseUrl + "/rides";

        ResponseEntity<Ride[]> response = restTemplate.exchange(url, HttpMethod.GET, entity, Ride[].class);

        Ride[] body = response.getBody();
        logger.info("Received response from rides API with status code {}, body length {}", response.getStatusCode(), body != null ? body.length : "null");
        if (body == null) {
            return Collections.emptyList();
        }
        return Arrays.asList(body);
    }

    private static String clientSecretSafeValue(String value) {
        if (value == null || value.isBlank()) {
            return "<empty>";
        }
        return value;
    }

    private static String fingerprintSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            return "<empty>";
        }

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(secret.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (int index = 0; index < 6; index++) {
                builder.append(String.format("%02x", hash[index]));
            }
            return builder.toString();
        } catch (Exception ex) {
            return "<unavailable>";
        }
    }

    private String buildOboCachePartitionKey(String userAccessToken) {
        // Cache key: tenant + user oid/sub + scope hash
        String oidOrSub = tryGetJwtClaim(userAccessToken, "oid");
        if (oidOrSub == null) {
            oidOrSub = tryGetJwtClaim(userAccessToken, "sub");
        }
        if (oidOrSub == null) {
            oidOrSub = "unknown";
        }

        String scopeHash = fingerprintSecret(ridesApiScope);
        return tenantId + ":" + oidOrSub + ":" + scopeHash;
    }

    private static String tryGetJwtClaim(String jwt, String claimName) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) {
                return null;
            }
            byte[] decoded = Base64.getUrlDecoder().decode(parts[1]);
            String json = new String(decoded, StandardCharsets.UTF_8);

            String needle = "\"" + claimName + "\"";
            int idx = json.indexOf(needle);
            if (idx < 0) {
                return null;
            }
            int colon = json.indexOf(':', idx);
            if (colon < 0) {
                return null;
            }
            int i = colon + 1;
            while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
                i++;
            }
            if (i >= json.length() || json.charAt(i) != '"') {
                return null;
            }
            int start = i + 1;
            int end = json.indexOf('"', start);
            if (end < 0) {
                return null;
            }
            String value = json.substring(start, end);
            return value.isBlank() ? null : value;
        } catch (Exception ex) {
            return null;
        }
    }
}
