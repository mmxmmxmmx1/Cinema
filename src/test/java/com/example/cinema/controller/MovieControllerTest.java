package com.example.cinema.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.example.cinema.exception.ApiExceptionHandler;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.service.MovieService;

@ExtendWith(MockitoExtension.class)
@DisplayName("電影 API 控制器")
class MovieControllerTest {

    @Mock
    private MovieService movieService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new MovieController(movieService))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("座位資料來源不可用時應回傳 503 而非可選座位")
    void shouldReturnServiceUnavailableWhenSeatLookupFails() throws Exception {
        when(movieService.isShowtimeOpenForPurchase("mv-01", "mv-01-st1")).thenReturn(true);
        when(movieService.getShowtimeDetails("mv-01", "mv-01-st1"))
                .thenThrow(new ServiceUnavailableException("座位狀態暫時無法讀取。"));

        mockMvc.perform(get("/api/movies/mv-01/showtimes/mv-01-st1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("座位狀態暫時無法讀取。"))
                .andExpect(jsonPath("$.seatLayout").doesNotExist());
    }
}
