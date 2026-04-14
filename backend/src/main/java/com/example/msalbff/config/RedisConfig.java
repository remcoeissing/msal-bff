package com.example.msalbff.config;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import com.azure.identity.ClientAssertionCredentialBuilder;
import com.azure.identity.DefaultAzureCredentialBuilder;

@Configuration
@ConditionalOnProperty(prefix = "app.token-cache.redis", name = "enabled", havingValue = "true")
public class RedisConfig {

    private static final String REDIS_AAD_SCOPE = "https://redis.azure.com/.default";

    @Bean
    public AzureRedisAccessTokenProvider azureRedisAccessTokenProvider() {
        TokenCredential credential = buildRedisTokenCredential();
        var tokenRequestContext = new TokenRequestContext().addScopes(REDIS_AAD_SCOPE);
        return new AzureRedisAccessTokenProvider(credential, tokenRequestContext);
    }

    private static TokenCredential buildRedisTokenCredential() {
        // Prefer Workload Identity / federated token on AKS when available.
        // This avoids DefaultAzureCredential falling back to credentials that can never work in a container.
        String tokenFile = System.getenv("AZURE_FEDERATED_TOKEN_FILE");
        String clientId = System.getenv("AZURE_CLIENT_ID");
        String tenantId = System.getenv("AZURE_TENANT_ID");

        if (isBlank(tokenFile) || isBlank(clientId) || isBlank(tenantId)) {
            return new DefaultAzureCredentialBuilder().build();
        }

        return new ClientAssertionCredentialBuilder()
            .tenantId(tenantId)
            .clientId(clientId)
            .clientAssertion(() -> readFederatedToken(tokenFile))
            .build();
    }

    private static String readFederatedToken(String tokenFile) {
        try {
            return Files.readString(Path.of(tokenFile)).trim();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read federated token file: " + tokenFile, ex);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Bean
    public LettuceConnectionFactory redisConnectionFactory(
            @Value("${spring.data.redis.host}") String host,
            @Value("${spring.data.redis.port}") int port,
            @Value("${spring.data.redis.username:}") String username,
            @Value("${spring.data.redis.ssl.enabled:true}") boolean sslEnabled,
            @Value("${spring.data.redis.timeout:5s}") Duration timeout,
            AzureRedisAccessTokenProvider tokenProvider) {

        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(host, port);
        if (username != null && !username.isBlank()) {
            standalone.setUsername(username);
        }

        LettuceClientConfiguration.LettuceClientConfigurationBuilder clientBuilder = LettuceClientConfiguration.builder()
            .commandTimeout(timeout);

        if (sslEnabled) {
            clientBuilder.useSsl();
        }

        LettuceClientConfiguration clientConfig = clientBuilder.build();

        LettuceConnectionFactory connectionFactory = new LettuceConnectionFactory(standalone, clientConfig);

        // Set an initial password so the first connection can AUTH.
        // For Azure Redis Enterprise with Entra auth, the password is the AAD access token.
        // Refresh is handled by MsalRedisTokenCacheAspect by updating the connection factory when needed.
        AccessToken token = tokenProvider.getToken();
        standalone.setPassword(RedisPassword.of(token.getToken()));

        return connectionFactory;
    }

    @Bean
    public StringRedisTemplate stringRedisTemplate(LettuceConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }

    public static class AzureRedisAccessTokenProvider {
        private final com.azure.core.credential.TokenCredential credential;
        private final TokenRequestContext requestContext;

        private volatile AccessToken cachedToken;

        public AzureRedisAccessTokenProvider(com.azure.core.credential.TokenCredential credential,
                TokenRequestContext requestContext) {
            this.credential = Objects.requireNonNull(credential);
            this.requestContext = Objects.requireNonNull(requestContext);
        }

        public AccessToken getToken() {
            AccessToken token = cachedToken;
            if (token != null && token.getExpiresAt() != null && token.getExpiresAt().isAfter(OffsetDateTime.now().plusMinutes(2))) {
                return token;
            }
            AccessToken newToken = credential.getToken(requestContext).block();
            if (newToken == null) {
                throw new IllegalStateException("Failed to acquire Azure Redis access token via DefaultAzureCredential");
            }
            cachedToken = newToken;
            return newToken;
        }
    }
}
