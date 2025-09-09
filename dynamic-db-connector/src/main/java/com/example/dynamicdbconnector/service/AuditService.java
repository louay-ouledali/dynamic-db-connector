// src/main/java/com/example/dynamicdbconnector/service/AuditService.java
package com.example.dynamicdbconnector.service;

import com.example.dynamicdbconnector.dto.LogMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AuditService {

    private static final Logger logger = LoggerFactory.getLogger(AuditService.class);

    private final DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC);

    private final Map<String, Integer> failureTracker = new ConcurrentHashMap<>();
    private static final int FAILURE_THRESHOLD = 3;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Value("${app.rabbitmq.exchange-name}")
    private String exchangeName;

    @Value("${app.rabbitmq.routing-key}")
    private String routingKey;

    public void logAction(String serverId, String serverType, String actionMessage) {
        String actor = getCurrentUsername();
        resetFailureCount(actor);

        String timestamp = formatter.format(Instant.now());
        LogMessage logMessage = new LogMessage(serverId, serverType, timestamp, actionMessage, actor, "AUDIT");

        try {
            rabbitTemplate.convertAndSend(exchangeName, routingKey, logMessage);
            logger.info("AUDIT LOG: Actor='{}', Target='{}', Action='{}'", actor, serverId, actionMessage);
        } catch (Exception e) {
            logger.error("Failed to publish audit log to RabbitMQ for actor '{}': {}", actor, e.getMessage());
        }
    }

    public void logFailedAction(String serverId, String serverType, String actionMessage, String errorMessage) {
        String actor = getCurrentUsername();
        String fullMessage = String.format("%s. Reason: %s", actionMessage, errorMessage);

        String timestamp = formatter.format(Instant.now());
        LogMessage logMessage = new LogMessage(serverId, serverType, timestamp, fullMessage, actor, "AUDIT_FAIL");

        try {
            rabbitTemplate.convertAndSend(exchangeName, routingKey, logMessage);
            logger.warn("AUDIT FAIL LOG: Actor='{}', Target='{}', Action='{}'", actor, serverId, fullMessage);
        } catch (Exception e) {
            logger.error("Failed to publish audit failure log to RabbitMQ for actor '{}': {}", actor, e.getMessage());
        }

        int currentFailures = failureTracker.getOrDefault(actor, 0) + 1;
        failureTracker.put(actor, currentFailures);

        if (currentFailures >= FAILURE_THRESHOLD) {
            String warningMessage = String.format("User '%s' has triggered %d consecutive failed actions.", actor, currentFailures);

            LogMessage warningLog = new LogMessage("SYSTEM", "APPLICATION", timestamp, warningMessage, actor, "AUDIT_WARN");
            try {
                rabbitTemplate.convertAndSend(exchangeName, routingKey, warningLog);
                logger.warn("AUDIT WARN LOG: Actor='{}' has reached the failure threshold of {}.", actor, FAILURE_THRESHOLD);
            } catch (Exception e) {
                logger.error("Failed to publish audit warning log to RabbitMQ for actor '{}': {}", actor, e.getMessage());
            }
        }
    }

    // login fail (unauth)
    public void logLoginFailure(String username, String reason) {
        String fullMessage = String.format("User login failed. Reason: %s", reason);
        String timestamp = formatter.format(Instant.now());
    // unauth user
        LogMessage logMessage = new LogMessage("SYSTEM", "AUTHENTICATION", timestamp, fullMessage, username, "AUDIT_FAIL");

        try {
            rabbitTemplate.convertAndSend(exchangeName, routingKey, logMessage);
            logger.warn("AUDIT FAIL LOG: Actor='{}', Target='SYSTEM', Action='{}'", username, fullMessage);
        } catch (Exception e) {
            logger.error("Failed to publish audit failure log to RabbitMQ for actor '{}': {}", username, e.getMessage());
        }

    // track
        int currentFailures = failureTracker.getOrDefault(username, 0) + 1;
        failureTracker.put(username, currentFailures);

        if (currentFailures >= FAILURE_THRESHOLD) {
            String warningMessage = String.format("User '%s' has triggered %d consecutive failed actions.", username, currentFailures);
            LogMessage warningLog = new LogMessage("SYSTEM", "APPLICATION", timestamp, warningMessage, username, "AUDIT_WARN");
            try {
                rabbitTemplate.convertAndSend(exchangeName, routingKey, warningLog);
                logger.warn("AUDIT WARN LOG: Actor='{}' has reached the failure threshold of {}.", username, FAILURE_THRESHOLD);
            } catch (Exception e) {
                logger.error("Failed to publish audit warning log to RabbitMQ for actor '{}': {}", username, e.getMessage());
            }
        }
    }

    // logout
    public void logLogout() {
        logAction("SYSTEM", "AUTHENTICATION", "User logged out successfully.");
    }

    private void resetFailureCount(String username) {
        if (failureTracker.containsKey(username)) {
            logger.debug("Resetting failure count for user '{}'.", username);
            failureTracker.remove(username);
        }
    }

    public void logQueryExecution(String serverId, String serverType, String query) {
        String actionMessage = String.format("Executed SQL query: [%.100s...]", query);
        logAction(serverId, serverType, actionMessage);
    }

    private String getCurrentUsername() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof UserDetails) {
            UserDetails userDetails = (UserDetails) authentication.getPrincipal();
            return userDetails.getUsername();
        }
        return "anonymousUser";
    }
}
