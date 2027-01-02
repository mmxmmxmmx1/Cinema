package com.example.cinema.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "spring.config.location=classpath:/application.properties",
        "SPRING_PROFILES_ACTIVE=demo",
        "spring.config.import=optional:classpath:/unused-demo-test-config.properties",
        "DB_URL=jdbc:mysql://127.0.0.1:1/cinema_demo?connectTimeout=500",
        "DB_USERNAME=",
        "DB_PASSWORD=",
        "DB_POOL_CONNECTION_TIMEOUT_MS=500",
        "DB_POOL_VALIDATION_TIMEOUT_MS=250"
})
@AutoConfigureMockMvc
@ActiveProfiles("demo")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DemoStartupIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Test
    @DisplayName("展示模式不依賴資料庫即可提供首頁及內建目錄")
    void shouldServePublicCatalogWithoutMysql() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/index.html")).andExpect(status().isOk());
        mvc.perform(get("/api/movies")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(10));
        mvc.perform(get("/live")).andExpect(status().isOk());
        mvc.perform(get("/ready")).andExpect(status().isServiceUnavailable());
    }
}
