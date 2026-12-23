package com.project.llmservice.controller;

import com.project.llmservice.dto.response.HealthResponse;
import com.project.llmservice.service.HealthService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
@RequiredArgsConstructor
public class SystemController {

    private final HealthService healthService;

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {

        HealthResponse health = healthService.getHealth();
        return ResponseEntity.status("UP".equals(health.getStatus())
                ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(health);

    }

}