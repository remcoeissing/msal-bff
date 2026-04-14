package com.example.msalbff.config;

import com.microsoft.applicationinsights.TelemetryClient;
import com.microsoft.applicationinsights.TelemetryConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Application Insights telemetry configuration.
 *
 * Uses the Application Insights Java SDK 2.x which works standalone
 * (no Java agent required). Configures the instrumentation key so that
 * custom metrics/events sent via {@link TelemetryClient} reach Azure.
 */
@Configuration
public class TelemetryConfig {

    private static final Logger logger = LoggerFactory.getLogger(TelemetryConfig.class);

    @Value("${azure.application-insights.instrumentation-key:${AZURE_APPLICATION_INSIGHTS_INSTRUMENTATION_KEY:${APPINSIGHTS_INSTRUMENTATION_KEY:${APPINSIGHTS_INSTRUMENTATIONKEY:}}}}")
    private String instrumentationKey;

    @Bean
    public TelemetryClient telemetryClient() {
        TelemetryConfiguration configuration = TelemetryConfiguration.getActive();

        if (hasText(instrumentationKey)) {
            configuration.setInstrumentationKey(instrumentationKey.trim());
            logger.info("Application Insights instrumentation key configured.");
        } else {
            logger.warn("Application Insights is not configured (no instrumentation key found). Custom telemetry will not be sent.");
        }

        return new TelemetryClient(configuration);
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
