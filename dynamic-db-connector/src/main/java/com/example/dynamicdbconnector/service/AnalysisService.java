// src/main/java/com/example/dynamicdbconnector/service/AnalysisService.java
package com.example.dynamicdbconnector.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

@Service
public class AnalysisService {

    private static final Logger logger = LoggerFactory.getLogger(AnalysisService.class);

    @Value("${app.model.api.url}")
    private String modelApiUrl;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AnalysisService() {
    // timeouts
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(10_000); // 10s connect timeout
        rf.setReadTimeout(600_000);   // 600s read timeout
        this.restTemplate = new RestTemplate(rf);
    }

    // enhanced LDA (ERROR only)
    public String triggerEnhancedAnalysis(String logLevel, Integer limit, Double topicMargin) {
        String analysisEndpoint = modelApiUrl + "/api/analyze-logs";
        logger.info("Triggering enhanced analysis at: {}", analysisEndpoint);
        
    // fixed inputs
        String fixedLogLevel = "ERROR";  // Always ERROR logs only
        Integer fixedLimit = 1000;       // Fixed reasonable limit
        
        logger.info("Enhanced analysis FIXED to ERROR logs only (ignoring user parameters)");
        
        try {
            // body
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("log_level", fixedLogLevel);
            requestBody.put("limit", fixedLimit);
            // No topic_margin needed since it's hardcoded in backend
            
            // headers
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            // call
            ResponseEntity<String> response = restTemplate.exchange(
                analysisEndpoint, 
                HttpMethod.POST, 
                request, 
                String.class
            );
            
            if (response.getStatusCode() == HttpStatus.OK) {
                logger.info("Enhanced analysis completed successfully for ERROR logs only");
                return response.getBody();
            } else {
                logger.error("Analysis API returned status: {}", response.getStatusCode());
                return createErrorResponse("Analysis failed with status: " + response.getStatusCode());
            }
            
        } catch (Exception e) {
            logger.error("Failed to call enhanced analysis API: {}", e.getMessage(), e);
            return createErrorResponse("Failed to trigger analysis: " + e.getMessage());
        }
    }

    // topics/logs
    public String queryTopics(String type) {
        String url = modelApiUrl + "/api/query-topics?type=" + (type != null ? type : "all_topics");
        try {
            ResponseEntity<String> response = restTemplate.getForEntity(url, String.class);
            return response.getBody();
        } catch (Exception e) {
            logger.error("Failed to query topics: {}", e.getMessage());
            return createErrorResponse("Failed to query topics: " + e.getMessage());
        }
    }

    // LDA topics (ERROR only)
    public String enhancedAnalysis(String logLevel, Integer limit, Double topicMargin) {
        String analysisEndpoint = modelApiUrl + "/api/analyze-logs";
        logger.info("Calling LDA topic analysis endpoint: {}", analysisEndpoint);
        
        // Fixed parameters - ignore user input, always use ERROR logs only
        String fixedLogLevel = "ERROR";  // Always ERROR logs only
        Integer fixedLimit = 1000;       // Fixed reasonable limit
        
        logger.info("Enhanced analysis FIXED to ERROR logs only (ignoring user parameters)");
        
        try {
            // empty body
            Map<String, Object> requestBody = new HashMap<>();
            
            // headers
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            // call
            ResponseEntity<String> response = restTemplate.exchange(
                analysisEndpoint, 
                HttpMethod.POST, 
                request, 
                String.class
            );
            
            if (response.getStatusCode() == HttpStatus.OK) {
                logger.info("LDA topic analysis completed successfully for ERROR logs only");
                return response.getBody();
            } else {
                logger.error("LDA topic analysis API returned status: {}", response.getStatusCode());
                return createErrorResponse("LDA topic analysis failed with status: " + response.getStatusCode());
            }
            
        } catch (Exception e) {
            logger.error("Failed to call LDA topic analysis API: {}", e.getMessage(), e);
            return createErrorResponse("Failed to call LDA topic analysis: " + e.getMessage());
        }
    }

    // chat proxy
    public String chatWithMistral(String[] messages, String context) {
        String url = modelApiUrl + "/api/chat";
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("messages", messages);
            if (context != null) body.put("context", context);
            // hint
            body.put("max_tokens", 200);
            body.put("style", "concise");
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON));
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.POST, request, String.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                return response.getBody();
            }
            logger.error("Chat proxy non-200: {} body: {}", response.getStatusCode(), response.getBody());
            return createErrorResponse("Chat failed with status: " + response.getStatusCode());
        } catch (Exception e) {
            logger.error("Chat call failed: {}", e.getMessage());
            return createErrorResponse("Chat failed: " + e.getMessage());
        }
    }

    // SSE proxy
    public StreamingResponseBody chatStreamSse(String[] messages, String context) {
        return outputStream -> {
            HttpURLConnection conn = null;
            try {
                // build
                Map<String, Object> body = new HashMap<>();
                body.put("messages", messages);
                if (context != null) body.put("context", context);
                body.put("max_tokens", 200);
                body.put("style", "concise");
                String payload = objectMapper.writeValueAsString(body);

                URL url = new URL(modelApiUrl + "/api/chat/stream");
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Accept", "text/event-stream");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(600_000);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    os.flush();
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                if (is == null) {
                    String err = "data: {\"error\":\"LLM unavailable\"}\n\n";
                    outputStream.write(err.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    outputStream.flush();
                    return;
                }
                byte[] buf = new byte[8192];
                int len;
                while ((len = is.read(buf)) != -1) {
                    outputStream.write(buf, 0, len);
                    outputStream.flush();
                }
            } catch (Exception ex) {
                logger.error("SSE proxy error: {}", ex.getMessage());
                try {
                    String err = "data: {\"error\":\"stream error\"}\n\n";
                    outputStream.write(err.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    outputStream.flush();
                } catch (Exception ignore) {}
            } finally {
                if (conn != null) conn.disconnect();
            }
        };
    }

    // classify
    public String classifyMessage(String message) {
        String classifyEndpoint = modelApiUrl + "/api/classify-message";
        logger.info("Classifying message at: {}", classifyEndpoint);
        
        try {
            Map<String, String> requestBody = new HashMap<>();
            requestBody.put("message", message);
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            
            HttpEntity<Map<String, String>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<String> response = restTemplate.exchange(
                classifyEndpoint, 
                HttpMethod.POST, 
                request, 
                String.class
            );
            
            return response.getBody();
            
        } catch (Exception e) {
            logger.error("Failed to classify message: {}", e.getMessage());
            return createErrorResponse("Failed to classify message: " + e.getMessage());
        }
    }

    // health check
    public boolean isModelApiHealthy() {
        String healthEndpoint = modelApiUrl + "/health";
        
        try {
            ResponseEntity<String> response = restTemplate.getForEntity(healthEndpoint, String.class);
            
            if (response.getStatusCode() == HttpStatus.OK) {
                JsonNode healthStatus = objectMapper.readTree(response.getBody());
                return "healthy".equals(healthStatus.path("status").asText());
            }
            
            return false;
            
        } catch (Exception e) {
            logger.warn("Model API health check failed: {}", e.getMessage());
            return false;
        }
    }

    // legacy
    public String triggerNlpAnalysis() {
        return triggerEnhancedAnalysis("ERROR", 1000, null);
    }

    private String createErrorResponse(String message) {
        try {
            Map<String, String> error = new HashMap<>();
            error.put("error", message);
            error.put("timestamp", java.time.Instant.now().toString());
            return objectMapper.writeValueAsString(error);
        } catch (Exception e) {
            return "{\"error\":\"" + message + "\"}";
        }
    }
}
