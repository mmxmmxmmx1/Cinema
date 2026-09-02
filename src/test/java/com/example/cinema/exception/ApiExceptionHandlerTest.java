package com.example.cinema.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import com.example.cinema.filter.TraceIdFilter;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("API 未知例外處理")
class ApiExceptionHandlerTest {

    @Test
    @DisplayName("回應不得洩漏例外內容，但日誌應保留 trace ID 與 stack trace")
    void shouldLogUnhandledExceptionWithoutLeakingItToClient(CapturedOutput output) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/movies/broken");
        request.setAttribute(TraceIdFilter.TRACE_ID_ATTR, "trace-123");
        ApiExceptionHandler handler = new ApiExceptionHandler();

        ResponseEntity<ApiError> response = handler.unknown(new IllegalStateException("database secret"), request);

        assertEquals(500, response.getStatusCode().value());
        assertEquals("Internal server error", response.getBody().message());
        assertFalse(response.getBody().message().contains("database secret"));
        assertTrue(output.getOut().contains("trace-123") || output.getErr().contains("trace-123"));
        assertTrue(output.getOut().contains("database secret") || output.getErr().contains("database secret"));
    }

    @Test
    @DisplayName("資料來源不可用時應回傳 503")
    void shouldReturnServiceUnavailable() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/movies");
        ApiExceptionHandler handler = new ApiExceptionHandler();

        ResponseEntity<ApiError> response = handler.serviceUnavailable(
                new ServiceUnavailableException("電影目錄暫時無法讀取。"),
                request);

        assertEquals(503, response.getStatusCode().value());
        assertEquals("SERVICE_UNAVAILABLE", response.getBody().code());
    }
}
