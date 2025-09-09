// src/main/java/com/example/dynamicdbconnector/controller/AnalysisController.java
package com.example.dynamicdbconnector.controller;

import com.example.dynamicdbconnector.service.AnalysisService;
import com.example.dynamicdbconnector.service.AuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/analysis")
public class AnalysisController {

    @Autowired
    private AnalysisService analysisService;

    @Autowired(required = false)
    private AuditService auditService; // optional: present in project, but not strictly required

    // chat -> model-api
    @PostMapping("/chat")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<?> chat(@RequestBody Map<String, Object> request) {
        try {
            Object msgs = request.get("messages");
            String[] messages;
            if (msgs instanceof java.util.List<?> list) {
                messages = list.stream().map(String::valueOf).toArray(String[]::new);
            } else if (msgs instanceof String s) {
                messages = new String[]{ s };
            } else {
                return ResponseEntity.badRequest().body(createErrorResponse("messages must be an array of strings or string"));
            }
            String context = request.get("context") != null ? String.valueOf(request.get("context")) : null;
            String response = analysisService.chatWithMistral(messages, context);
            if (auditService != null) {
                auditService.logAction("SYSTEM", "MISTRAL_CHAT", "Handled chat (non-streaming)");
            }
            // JSON content type
            return ResponseEntity
                .ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
        } catch (Exception e) {
            if (auditService != null) {
                auditService.logFailedAction("SYSTEM", "MISTRAL_CHAT", "Chat failed", e.getMessage());
            }
            return ResponseEntity.internalServerError().body(createErrorResponse(e.getMessage()));
        }
    }

    // SSE chat proxy
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<StreamingResponseBody> chatStream(@RequestBody Map<String, Object> request) {
        Object msgs = request.get("messages");
        String[] messages;
        if (msgs instanceof java.util.List<?> list) {
            messages = list.stream().map(String::valueOf).toArray(String[]::new);
        } else if (msgs instanceof String s) {
            messages = new String[]{ s };
        } else {
            return ResponseEntity.badRequest().build();
        }
        String context = request.get("context") != null ? String.valueOf(request.get("context")) : null;
        StreamingResponseBody body = analysisService.chatStreamSse(messages, context);
        if (auditService != null) {
            auditService.logAction("SYSTEM", "MISTRAL_CHAT", "Handled chat (streaming)");
        }
        return ResponseEntity.ok()
            .contentType(MediaType.TEXT_EVENT_STREAM)
            .header("Cache-Control", "no-cache")
            .header("X-Accel-Buffering", "no")
            .header("Connection", "keep-alive")
            .body(body);
    }

    // enhanced analysis -> model-api
    @PostMapping("/enhanced")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<?> enhancedAnalysis(@RequestBody Map<String, Object> request) {
        try {
            String logLevel = request.get("logLevel") != null ? String.valueOf(request.get("logLevel")) : "all";
            Integer limit = request.get("limit") != null ? Integer.valueOf(String.valueOf(request.get("limit"))) : 100;
            Double topicMargin = request.get("topicMargin") != null ? Double.valueOf(String.valueOf(request.get("topicMargin"))) : 0.3;
            
            String response = analysisService.enhancedAnalysis(logLevel, limit, topicMargin);
            if (auditService != null) {
                auditService.logAction("SYSTEM", "ENHANCED_ANALYSIS", "Performed enhanced analysis with parameters: " + 
                    "logLevel=" + logLevel + ", limit=" + limit + ", topicMargin=" + topicMargin);
            }
            
            return ResponseEntity
                .ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(response);
        } catch (Exception e) {
            if (auditService != null) {
                auditService.logFailedAction("SYSTEM", "ENHANCED_ANALYSIS", "Enhanced analysis failed", e.getMessage());
            }
            return ResponseEntity.internalServerError().body(createErrorResponse(e.getMessage()));
        }
    }

    private Map<String, String> createErrorResponse(String message) {
        Map<String, String> error = new HashMap<>();
        error.put("error", message);
        error.put("timestamp", java.time.Instant.now().toString());
        return error;
    }
}
