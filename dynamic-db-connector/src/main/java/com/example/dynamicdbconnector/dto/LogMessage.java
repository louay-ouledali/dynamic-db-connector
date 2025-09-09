// src/main/java/com/example/dynamicdbconnector/dto/LogMessage.java
package com.example.dynamicdbconnector.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * Represents the structure of a log message sent to the RabbitMQ queue.
 * Implements Serializable to allow it to be sent over the network.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LogMessage implements Serializable {
    private String serverId;
    private String serverType;
    private String timestamp; // The time the event was processed
    private String logLine;

    // NEW FIELDS FOR ACTOR TRACKING
    private String actor; // e.g., "admin", "user1", "SYSTEM"
    private String logType; // e.g., "AUDIT", "SERVER"
}
