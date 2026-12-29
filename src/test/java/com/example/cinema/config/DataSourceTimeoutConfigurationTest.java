package com.example.cinema.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("資料庫逾時設定")
class DataSourceTimeoutConfigurationTest {

    @ParameterizedTest(name = "{0} 應設定有限的資料庫逾時")
    @ValueSource(strings = { "dev", "prod" })
    void shouldBoundDatabaseTimeouts(String profile) throws IOException {
        String resource = "/application-" + profile + ".properties";
        Properties properties = new Properties();
        try (InputStream input = getClass().getResourceAsStream(resource)) {
            assertNotNull(input, "找不到設定檔：" + resource);
            properties.load(input);
        }

        assertEquals("${DB_POOL_CONNECTION_TIMEOUT_MS:5000}",
                properties.getProperty("spring.datasource.hikari.connection-timeout"));
        assertEquals("${DB_POOL_VALIDATION_TIMEOUT_MS:3000}",
                properties.getProperty("spring.datasource.hikari.validation-timeout"));
        assertEquals("${DB_CONNECT_TIMEOUT_MS:5000}",
                properties.getProperty("spring.datasource.hikari.data-source-properties.connectTimeout"));
        assertEquals("${DB_SOCKET_TIMEOUT_MS:5000}",
                properties.getProperty("spring.datasource.hikari.data-source-properties.socketTimeout"));
    }

    @ParameterizedTest(name = "{0} 的資料庫 fallback 應為 {1}")
    @CsvSource({
            "dev, false",
            "demo, true",
            "prod, false"
    })
    void shouldKeepFallbackLimitedToDemoProfile(String profile, boolean expected) throws IOException {
        Properties properties = new Properties();
        try (InputStream input = getClass().getResourceAsStream("/application-" + profile + ".properties")) {
            assertNotNull(input, "找不到設定檔：" + profile);
            properties.load(input);
        }

        assertEquals(String.valueOf(expected), properties.getProperty("app.data-access.fallback-enabled"));
    }
}
