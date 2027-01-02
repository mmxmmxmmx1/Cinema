package com.example.cinema.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.support.GenericApplicationContext;

@DisplayName("資料庫逾時設定")
class DataSourceTimeoutConfigurationTest {

    @ParameterizedTest(name = "{0} 載入後的 fallback 應為 {1}，Flyway 應為 {2}")
    @CsvSource({
            "dev, false, true",
            "demo, true, false",
            "prod, false, true"
    })
    void shouldLoadProfileWithBoundedTimeouts(String profile, boolean fallback, boolean flyway) {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.getEnvironment().setActiveProfiles(profile);
            TestPropertyValues.of(
                    "spring.config.location=classpath:/application-" + profile + ".properties",
                    "DB_POOL_CONNECTION_TIMEOUT_MS=5100",
                    "DB_POOL_VALIDATION_TIMEOUT_MS=3100",
                    "DB_CONNECT_TIMEOUT_MS=5200",
                    "DB_SOCKET_TIMEOUT_MS=5300").applyTo(context);
            new ConfigDataApplicationContextInitializer().initialize(context);

            var environment = context.getEnvironment();
            assertEquals("5100", environment.getProperty("spring.datasource.hikari.connection-timeout"));
            assertEquals("3100", environment.getProperty("spring.datasource.hikari.validation-timeout"));
            assertEquals("5200", environment.getProperty("spring.datasource.hikari.data-source-properties.connectTimeout"));
            assertEquals("5300", environment.getProperty("spring.datasource.hikari.data-source-properties.socketTimeout"));
            assertEquals(fallback, environment.getProperty("app.data-access.fallback-enabled", Boolean.class));
            assertEquals(flyway, environment.getProperty("spring.flyway.enabled", Boolean.class));
        }
    }
}
