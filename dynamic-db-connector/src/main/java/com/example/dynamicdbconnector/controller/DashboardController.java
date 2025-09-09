package com.example.dynamicdbconnector.controller;

import com.example.dynamicdbconnector.service.DashboardService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {
    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<?> summary() {
        return ResponseEntity.ok(dashboardService.getSummary());
    }

    @GetMapping("/time-series")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<?> timeSeries(
            @RequestParam(required = false) String severity,
            @RequestParam(required = false, defaultValue = "30") Integer days,
            @RequestParam(required = false) String server
    ) {
        return ResponseEntity.ok(dashboardService.getTimeSeries(severity, days, server));
    }

    @GetMapping("/top-topics")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<?> topTopics(@RequestParam(defaultValue = "10") Integer limit) {
        return ResponseEntity.ok(dashboardService.getTopTopics(limit));
    }

    @GetMapping("/top-servers")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<?> topServers(@RequestParam(defaultValue = "10") Integer limit) {
        return ResponseEntity.ok(dashboardService.getTopServers(limit));
    }
}
