package com.example.dynamicdbconnector.security;

import com.example.dynamicdbconnector.service.AuditService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class CustomAccessDeniedHandler implements AccessDeniedHandler {

    private static final Logger logger = LoggerFactory.getLogger(CustomAccessDeniedHandler.class);

    @Autowired
    private AuditService auditService;

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException accessDeniedException) throws IOException, ServletException {
        String path = request.getRequestURI();
        String method = request.getMethod();
        String msg = "Access denied to " + method + " " + path;
        logger.warn(msg);

    // audit fail
        try {
            auditService.logFailedAction("SYSTEM", "AUTHORIZATION", msg, accessDeniedException.getMessage());
        } catch (Exception e) {
            logger.error("Failed to publish access denied audit log: {}", e.getMessage());
        }

        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String body = String.format("{\"error\":\"Access Denied\",\"message\":\"%s\"}", msg.replace("\"", "\\\""));
        response.getWriter().write(body);
    }
}
