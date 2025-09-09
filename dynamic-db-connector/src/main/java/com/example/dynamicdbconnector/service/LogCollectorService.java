// src/main/java/com/example/dynamicdbconnector/service/LogCollectorService.java
package com.example.dynamicdbconnector.service;

import com.example.dynamicdbconnector.dto.DatabaseConfig;
import com.example.dynamicdbconnector.dto.LogMessage;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class LogCollectorService {

    private static final Logger logger = LoggerFactory.getLogger(LogCollectorService.class);
    private final DateTimeFormatter formatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneOffset.UTC);

    // new event starts with YYYY-MM-DD
    private static final Pattern TIMESTAMP_PATTERN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}.*");

    @Autowired
    private DatabaseConnectionService dbConnectionService;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private PathMappingService pathMappingService;

    @Value("${app.rabbitmq.exchange-name}")
    private String exchangeName;

    @Value("${app.rabbitmq.routing-key}")
    private String routingKey;

    private final Map<String, Integer> lastReadLineCount = new ConcurrentHashMap<>();

    @Scheduled(fixedRateString = "${log.collection.interval}")
    public void collectAndPublishLogs() {
        logger.debug("Starting scheduled log collection job.");
        Map<String, DatabaseConfig> configs = dbConnectionService.getManagedConfigs();

        for (DatabaseConfig config : configs.values()) {
            if (config.getServerLogFilePath() != null && !config.getServerLogFilePath().isBlank()) {
                try {
                    List<String> newRawLines = readNewLogLines(config);
                    if (!newRawLines.isEmpty()) {
                        // group multi-line events
                        List<String> completeLogEvents = groupMultiLineEvents(newRawLines);

                        if (!completeLogEvents.isEmpty()) {
                            logger.info("Found {} new complete log events for server '{}'. Publishing to RabbitMQ.", completeLogEvents.size(), config.getIdentifier());
                            for (String event : completeLogEvents) {
                                LogMessage message = new LogMessage(
                                    config.getIdentifier(),
                                    config.getConnectorType(),
                                    formatter.format(Instant.now()), // This is now just a processing timestamp
                                    event, // Send the full, multi-line event
                                    "SYSTEM",
                                    "SERVER"
                                );
                                rabbitTemplate.convertAndSend(exchangeName, routingKey, message);
                            }
                        }
                    }
                } catch (Exception e) {
                    logger.error("Failed to collect logs for server '{}': {}", config.getIdentifier(), e.getMessage());
                }
            }
        }
        logger.debug("Finished scheduled log collection job.");
    }

    // group lines into events
    private List<String> groupMultiLineEvents(List<String> rawLines) {
        List<String> events = new ArrayList<>();
        StringBuilder currentEvent = new StringBuilder();

        for (String line : rawLines) {
            if (TIMESTAMP_PATTERN.matcher(line).matches()) {
        // new ts -> flush
                if (currentEvent.length() > 0) {
                    events.add(currentEvent.toString().trim());
                }
        // start new
                currentEvent = new StringBuilder(line).append("\n");
            } else {
        // append line
                if (currentEvent.length() > 0) {
                    currentEvent.append(line).append("\n");
                }
            }
        }

    // last one
        if (currentEvent.length() > 0) {
            events.add(currentEvent.toString().trim());
        }

        return events;
    }


    private List<String> readNewLogLines(DatabaseConfig config) throws Exception {
        if (config.isUseSshTunnel()) {
            return readNewLinesViaSsh(config);
        } else {
            return readNewLinesFromLocalFile(config);
        }
    }

    private List<String> readNewLinesFromLocalFile(DatabaseConfig config) throws IOException {
    // host -> container
        String originalPath = config.getServerLogFilePath();
        String translatedPath = pathMappingService.translatePath(originalPath);
        
        Path logPath = Paths.get(translatedPath);
        if (!Files.exists(logPath) || !Files.isReadable(logPath)) {
            logger.warn("Local log file for '{}' not found or not readable at: {} (translated from: {})", 
                       config.getIdentifier(), translatedPath, originalPath);
            return Collections.emptyList();
        }

        List<String> allLines;
        try (Stream<String> stream = Files.lines(logPath)) {
            allLines = stream.collect(Collectors.toList());
        }

        int currentLineCount = allLines.size();
        int lastRead = lastReadLineCount.getOrDefault(config.getIdentifier(), 0);

        if (currentLineCount > lastRead) {
            List<String> newLines = allLines.subList(lastRead, currentLineCount);
            lastReadLineCount.put(config.getIdentifier(), currentLineCount);
            return newLines;
        } else if (currentLineCount < lastRead) {
            logger.info("Log file for '{}' appears to have been rotated. Reading from the beginning.", config.getIdentifier());
            lastReadLineCount.put(config.getIdentifier(), currentLineCount);
            return allLines;
        }
        return Collections.emptyList();
    }

    private List<String> readNewLinesViaSsh(DatabaseConfig config) throws Exception {
        JSch jsch = new JSch();
        Session session = null;
        try {
            if (config.getSshPrivateKeyPath() != null && !config.getSshPrivateKeyPath().isEmpty()) {
                jsch.addIdentity(config.getSshPrivateKeyPath(), config.getSshPassphrase());
            }
            session = jsch.getSession(config.getSshUsername(), config.getSshHost(), config.getSshPort());
            session.setConfig("StrictHostKeyChecking", "no");
            if (config.getSshPassword() != null && !config.getSshPassword().isEmpty()) {
                session.setPassword(config.getSshPassword());
            }
            session.connect(30000);

            int currentLineCount = getRemoteFileLineCount(session, config.getServerLogFilePath());
            int lastRead = lastReadLineCount.getOrDefault(config.getIdentifier(), 0);

            List<String> newLines = Collections.emptyList();

            if (currentLineCount > lastRead) {
                String command = String.format("sed -n '%d,%dp' %s", lastRead + 1, currentLineCount, config.getServerLogFilePath()); // delta
                newLines = executeRemoteCommand(session, command);
                lastReadLineCount.put(config.getIdentifier(), currentLineCount);
            } else if (currentLineCount < lastRead) {
                logger.info("Log file for '{}' appears to have been rotated. Reading last 200 lines.", config.getIdentifier());
                String command = "tail -n 200 " + config.getServerLogFilePath();
                newLines = executeRemoteCommand(session, command);
                lastReadLineCount.put(config.getIdentifier(), currentLineCount);
            }
            return newLines;

        } finally {
            if (session != null) {
                session.disconnect();
            }
        }
    }

    private List<String> executeRemoteCommand(Session session, String command) throws Exception {
        ChannelExec channel = null;
        try {
            channel = (ChannelExec) session.openChannel("exec");
            channel.setCommand(command);
            InputStream in = channel.getInputStream();
            channel.connect();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in))) {
                return reader.lines().collect(Collectors.toList());
            }
        } finally {
            if (channel != null) {
                channel.disconnect();
            }
        }
    }

    private int getRemoteFileLineCount(Session session, String filePath) throws Exception {
        String command = "wc -l < " + filePath + " | awk '{print $1}'";
        List<String> result = executeRemoteCommand(session, command);
        if (result.isEmpty() || result.get(0).isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(result.get(0).trim());
        } catch (NumberFormatException e) {
            logger.error("Could not parse line count from remote server for file {}. Output was: {}", filePath, result.get(0));
            return 0;
        }
    }
}
