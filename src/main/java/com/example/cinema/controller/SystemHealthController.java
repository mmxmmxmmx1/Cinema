package com.example.cinema.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

import com.example.cinema.config.AppClock;
import com.example.cinema.filter.TraceIdFilter;
import com.example.cinema.service.SystemHealthService;

@RestController
public class SystemHealthController {

    private final SystemHealthService systemHealthService;

    public SystemHealthController(SystemHealthService systemHealthService) {
        this.systemHealthService = systemHealthService;
    }

    @GetMapping({ "/live", "/api/live", "/api/v1/live" })
    public ResponseEntity<Map<String, Object>> live(
            @RequestAttribute(name = TraceIdFilter.TRACE_ID_ATTR, required = false) String traceId) {
        return ResponseEntity.ok(baseBody("UP", traceId));
    }

    @GetMapping({ "/ready", "/api/ready", "/api/v1/ready", "/api/health", "/api/v1/health" })
    public ResponseEntity<Map<String, Object>> ready(
            @RequestAttribute(name = TraceIdFilter.TRACE_ID_ATTR, required = false) String traceId) {
        String databaseStatus = systemHealthService.databaseStatus();
        boolean healthy = "UP".equals(databaseStatus);
        Map<String, Object> body = baseBody(healthy ? "UP" : "DOWN", traceId);
        body.put("db", databaseStatus);
        return ResponseEntity.status(healthy ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    private static Map<String, Object> baseBody(String status, String traceId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("time", AppClock.nowInstant().toString());
        body.put("zone", AppClock.zoneId().toString());
        body.put("traceId", traceId);
        return body;
    }
}
