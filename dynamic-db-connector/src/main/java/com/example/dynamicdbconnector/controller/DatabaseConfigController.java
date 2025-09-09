// src/main/java/com/example/dynamicdbconnector/controller/DatabaseConfigController.java
package com.example.dynamicdbconnector.controller;

import com.example.dynamicdbconnector.dto.DatabaseConfig;
import com.example.dynamicdbconnector.dto.DatabaseStatusResponse;
import com.example.dynamicdbconnector.service.AuditService;
import com.example.dynamicdbconnector.service.DatabaseConnectionService;
import com.example.dynamicdbconnector.service.EmailService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/db-config")
public class DatabaseConfigController {

    private static final Logger logger = LoggerFactory.getLogger(DatabaseConfigController.class);

    @Autowired
    private DatabaseConnectionService dbConnectionService;

    @Autowired
    private EmailService emailService;

    @Autowired
    private AuditService auditService;

    @PostMapping("/test-connection")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<String> testDatabaseConnection(@Valid @RequestBody DatabaseConfig config) {
        logger.info("Received test connection request for config: {}", config);
        try {
            String result = dbConnectionService.testDatabaseConnection(config);
            auditService.logAction("N/A", config.getConnectorType(), "Tested a database connection successfully.");
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            logger.error("Test connection failed", e);
            // audit fail
            auditService.logFailedAction(
                "N/A",
                config.getConnectorType(),
                "Failed to test database connection",
                e.getMessage()
            );
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Test connection failed: " + e.getMessage());
        }
    }

    @PostMapping("/add-database/{identifier}")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<String> addDatabase(@PathVariable String identifier, @Valid @RequestBody DatabaseConfig config) {
        logger.info("Received add database request for identifier '{}'", identifier);
        try {
            if (dbConnectionService.getManagedConfigs().containsKey(identifier)) {
                String errorMessage = "Identifier '" + identifier + "' already exists.";
                // audit fail (conflict)
                auditService.logFailedAction(identifier, config.getConnectorType(), "Failed to add database connection", errorMessage);
                return ResponseEntity.status(HttpStatus.CONFLICT).body("Failed to add database: " + errorMessage);
            }
            dbConnectionService.addDataSource(identifier, config);
            // success audited in service
            return ResponseEntity.status(HttpStatus.CREATED).body(
                String.format("Database '%s' added successfully!", identifier));
        } catch (Exception e) {
            logger.error("Failed to add database '{}'", identifier, e);
            // audit fail (exception)
            auditService.logFailedAction(
                identifier,
                config.getConnectorType(),
                "Failed to add database connection",
                e.getMessage()
            );
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to add database: " + e.getMessage());
        }
    }

    @GetMapping("/list-databases")
    public ResponseEntity<List<DatabaseStatusResponse>> listManagedDatabases() {
        return ResponseEntity.ok(dbConnectionService.getDatabaseStatuses());
    }

    @PostMapping("/{identifier}/execute-update")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> executeUpdateQuery(@PathVariable String identifier, @RequestBody String sqlQuery) {
    // success audited in service
        try {
            int rowsAffected = dbConnectionService.executeUpdateQuery(identifier, sqlQuery);
            return ResponseEntity.ok("Query executed successfully. Rows affected: " + rowsAffected);
        } catch (Exception e) {
            logger.error("Failed to execute query on '{}'", identifier, e);
            // audit fail (update)
            String serverType = getServerTypeByIdentifier(identifier);
        String action = isPermissionDenied(e)
            ? "Permission denied executing SQL update"
            : "Failed to execute SQL update";
        auditService.logFailedAction(identifier, serverType, action, e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Query execution failed: " + e.getMessage());
        }
    }

    // read-only select
    @PostMapping("/{identifier}/execute-query")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<?> executeQuery(@PathVariable String identifier,
                                          @RequestBody String sqlQuery,
                                          @RequestParam(defaultValue = "1000") int limit) {
        try {
            // enforce read-only
        if (!isSafeSelect(sqlQuery)) {
        String serverType = getServerTypeByIdentifier(identifier);
        String msg = "Only single-statement SELECT queries are allowed on this endpoint";
    // snippet
        String compact = sqlQuery == null ? "" : sqlQuery.replaceAll("\\s+", " ").trim();
        String snippet = compact.length() > 160 ? compact.substring(0, 160) + "..." : compact;
    // audit fail
        auditService.logFailedAction(identifier, serverType,
            "Unauthorized query on read-only endpoint",
            "Non-SELECT statement attempted: [" + snippet + "]");
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
            "error", msg,
            "code", "READ_ONLY_ENFORCED"
        ));
        }
            List<Map<String, Object>> rows = dbConnectionService.executeQuery(identifier, sqlQuery, limit);
            return ResponseEntity.ok(rows);
        } catch (Exception e) {
            String serverType = getServerTypeByIdentifier(identifier);
            String action = isPermissionDenied(e)
                    ? "Permission denied executing read-only SQL query"
                    : "Failed to execute read-only SQL query";
            auditService.logFailedAction(identifier, serverType, action, e.getMessage());
            // enrich error
            String message = e.getMessage();
            String sqlState = null;
            Integer vendorCode = null;
            if (e instanceof java.sql.SQLException se) {
                sqlState = se.getSQLState();
                vendorCode = se.getErrorCode();
            } else {
                // unwrap cause
                Throwable cause = e.getCause();
                while (cause != null) {
                    if (cause instanceof java.sql.SQLException se2) {
                        sqlState = se2.getSQLState();
                        vendorCode = se2.getErrorCode();
                        if (message == null || message.isBlank()) message = se2.getMessage();
                        break;
                    }
                    cause = cause.getCause();
                }
            }
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("error", message);
            if (sqlState != null) body.put("sqlState", sqlState);
            if (vendorCode != null) body.put("errorCode", vendorCode);
            body.put("db", serverType);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
        }
    }

    // heuristic: permission denied
    private boolean isPermissionDenied(Throwable e) {
        if (e == null) return false;
        Throwable t = e;
        while (t != null) {
            String msg = t.getMessage();
            if (msg != null) {
                String m = msg.toLowerCase();
                if (m.contains("permission denied") || m.contains("insufficient privileges") ||
                    m.contains("not authorized") || m.contains("access denied") ||
                    m.contains("ora-01031") || m.contains("sqlstate 42501")) {
                    return true;
                }
            }
            if (t instanceof java.sql.SQLException se) {
                String state = se.getSQLState();
                if (state != null) {
                    // Common SQLState classes for privilege: 28000 (invalid auth), 42000/42501 (insufficient privilege)
                    if (state.startsWith("28") || state.startsWith("42")) return true;
                }
                int code = se.getErrorCode();
                // vendor codes
                if (code == 229 || code == 1031) { // Oracle ORA-01031, generic insufficient privilege
                    return true;
                }
            }
            t = t.getCause();
        }
        return false;
    }

    // transfer A -> B
    @PostMapping("/transfer")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> transfer(@RequestBody Map<String, Object> body) {
        try {
            String source = String.valueOf(body.get("source"));
            String target = String.valueOf(body.get("target"));
            String selectSql = String.valueOf(body.get("selectSql"));
            String targetTable = String.valueOf(body.get("targetTable"));
            String modeStr = String.valueOf(body.getOrDefault("mode", "APPEND"));
            int batchSize = 1000;
            Object bs = body.get("batchSize");
            if (bs instanceof Number n) batchSize = n.intValue();
            DatabaseConnectionService.WriteMode mode =
                    "TRUNCATE".equalsIgnoreCase(modeStr) || "TRUNCATE_INSERT".equalsIgnoreCase(modeStr)
                            ? DatabaseConnectionService.WriteMode.TRUNCATE_INSERT
                            : DatabaseConnectionService.WriteMode.APPEND;

            if (source == null || target == null || source.isBlank() || target.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "source and target identifiers are required"));
            }
            if (source.equals(target)) {
                return ResponseEntity.badRequest().body(Map.of("error", "source and target must be different"));
            }
            int inserted = dbConnectionService.transferData(source, target, selectSql, targetTable, mode, batchSize);
            return ResponseEntity.ok(Map.of("inserted", inserted));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    // generate DDL from SELECT
    @PostMapping("/ddl")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> generateDdl(@RequestBody Map<String, Object> body) {
        try {
            String source = String.valueOf(body.get("source"));
            String selectSql = String.valueOf(body.get("selectSql"));
            String targetEngine = String.valueOf(body.get("targetEngine"));
            String tableName = String.valueOf(body.get("tableName"));
            String ddl = dbConnectionService.generateCreateTableDDL(source, selectSql, targetEngine, tableName);
            return ResponseEntity.ok(Map.of("ddl", ddl));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    // table exists?
    @GetMapping("/{identifier}/table-exists")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> tableExists(@PathVariable String identifier, @RequestParam("table") String table) {
        try {
            boolean exists = dbConnectionService.tableExists(identifier, table);
            return ResponseEntity.ok(Map.of("exists", exists));
        } catch (Exception e) {
            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logFailedAction(identifier, serverType, "Failed to check table existence", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    // execute DDL
    @PostMapping("/{identifier}/execute-ddl")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> executeDdl(@PathVariable String identifier, @RequestBody Map<String, String> body) {
        String ddl = String.valueOf(body.getOrDefault("ddl", "")).trim();
        if (ddl.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "DDL is required"));
        }
        try {
            int count = dbConnectionService.executeUpdateQuery(identifier, ddl);
            return ResponseEntity.ok(Map.of("applied", true, "updateCount", count));
        } catch (Exception e) {
            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logFailedAction(identifier, serverType, "Failed to execute DDL", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    // start async transfer
    @PostMapping("/transfer/start")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> startTransfer(@RequestBody Map<String, Object> body) {
        try {
            String source = String.valueOf(body.get("source"));
            String target = String.valueOf(body.get("target"));
            String selectSql = String.valueOf(body.get("selectSql"));
            String targetTable = String.valueOf(body.get("targetTable"));
            String modeStr = String.valueOf(body.getOrDefault("mode", "APPEND"));
            int batchSize = body.get("batchSize") instanceof Number n ? n.intValue() : 1000;

            @SuppressWarnings("unchecked") List<Map<String, Object>> mappingRaw = (List<Map<String, Object>>) body.get("mapping");
            List<DatabaseConnectionService.ColumnMappingEntry> mapping = null;
            if (mappingRaw != null) {
                mapping = mappingRaw.stream().map(m -> {
                    DatabaseConnectionService.ColumnMappingEntry e = new DatabaseConnectionService.ColumnMappingEntry();
                    e.sourceIndex = ((Number) m.getOrDefault("sourceIndex", 1)).intValue();
                    e.targetName = String.valueOf(m.getOrDefault("targetName", "col" + e.sourceIndex));
                    Object inc = m.get("include");
                    e.include = !(inc instanceof Boolean) || (Boolean) inc;
                    return e;
                }).collect(java.util.stream.Collectors.toList());
            }

            DatabaseConnectionService.WriteMode mode =
                "TRUNCATE".equalsIgnoreCase(modeStr) || "TRUNCATE_INSERT".equalsIgnoreCase(modeStr)
                    ? DatabaseConnectionService.WriteMode.TRUNCATE_INSERT
                    : DatabaseConnectionService.WriteMode.APPEND;
            String id = dbConnectionService.startTransferAsync(source, target, selectSql, targetTable, mode, batchSize, mapping);
            return ResponseEntity.ok(Map.of("transferId", id));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
        }
    }

    // transfer status
    @GetMapping("/transfer/status/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> transferStatus(@PathVariable String id) {
        DatabaseConnectionService.TransferStatus st = dbConnectionService.getTransferStatus(id);
        if (st == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "not found"));
        return ResponseEntity.ok(Map.of(
            "state", st.state.toString(),
            "processed", st.processed,
            "inserted", st.inserted,
            "error", st.error,
            "id", st.id,
            "source", st.source,
            "target", st.target,
            "table", st.table
        ));
    }

    // cancel transfer
    @PostMapping("/transfer/cancel/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> cancelTransfer(@PathVariable String id) {
        boolean ok = dbConnectionService.cancelTransfer(id);
        if (!ok) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "not found"));
        return ResponseEntity.ok(Map.of("canceled", true));
    }

    @DeleteMapping("/remove-database/{identifier}")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<String> removeDatabase(@PathVariable String identifier) {
    // success audited in service
        if (!dbConnectionService.getManagedConfigs().containsKey(identifier)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Database '" + identifier + "' not found.");
        }
        dbConnectionService.removeDataSource(identifier);
        return ResponseEntity.ok("Database '" + identifier + "' removed successfully.");
    }

    @PostMapping("/{identifier}/send-alert")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<String> sendAlert(@PathVariable String identifier, @RequestBody Map<String, String> requestBody) {
        String recipientEmail = requestBody.get("recipientEmail");
        if (recipientEmail == null || recipientEmail.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Recipient email is required.");
        }

        try {
            emailService.sendSimpleMessage(recipientEmail,
                                           requestBody.getOrDefault("subject", "DB Alert: " + identifier),
                                           requestBody.getOrDefault("body", "Alert triggered for " + identifier));

            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logAction(identifier, serverType, "Sent an email alert to " + recipientEmail);

            return ResponseEntity.ok("Alert email sent successfully.");
        } catch (Exception e) {
            logger.error("Failed to send alert email for '{}'", identifier, e);
            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logFailedAction(identifier, serverType, "Failed to send email alert", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to send alert email: " + e.getMessage());
        }
    }

    @PostMapping("/{identifier}/restart")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<String> restartDatabase(@PathVariable String identifier) {
    // success audited in service
        try {
            if (dbConnectionService.restartDataSource(identifier)) {
                return ResponseEntity.ok("Restart successful for '" + identifier + "'.");
            } else {
                 // rare path
                String serverType = getServerTypeByIdentifier(identifier);
                auditService.logFailedAction(identifier, serverType, "Failed to restart connection pool", "Unknown reason.");
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Restart failed for unknown reasons.");
            }
        } catch (Exception e) {
            logger.error("Restart failed for '{}'", identifier, e);
            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logFailedAction(identifier, serverType, "Failed to restart connection pool", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Restart failed: " + e.getMessage());
        }
    }

    @PostMapping("/{identifier}/start-server")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> startDatabaseServer(@PathVariable String identifier) {
    // success audited in service
        String result = dbConnectionService.startDatabaseProcess(identifier);
        if (result.contains("successful")) {
            return ResponseEntity.ok(result);
        } else {
            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logFailedAction(identifier, serverType, "Failed to start server process", result);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(result);
        }
    }

    @GetMapping("/{identifier}/server-log")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<String> getServerLog(@PathVariable String identifier) {
        try {
            String logContent = dbConnectionService.getServerLog(identifier);
            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logAction(identifier, serverType, "Retrieved server log.");
            return ResponseEntity.ok(logContent);
        } catch (Exception e) {
            logger.error("API error retrieving log for {}: {}", identifier, e.getMessage());
            String serverType = getServerTypeByIdentifier(identifier);
            auditService.logFailedAction(identifier, serverType, "Failed to retrieve server log", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to retrieve log: " + e.getMessage());
        }
    }

    @GetMapping("/all-server-logs")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, String>> getAllServerLogs() {
        auditService.logAction("ALL_SERVERS", "N/A", "Retrieved all server logs.");
        return ResponseEntity.ok(dbConnectionService.getAllServerLogs());
    }

    // server type for logs
    private String getServerTypeByIdentifier(String identifier) {
        return Optional.ofNullable(dbConnectionService.getManagedConfigs().get(identifier))
                       .map(DatabaseConfig::getConnectorType)
                       .orElse("Unknown");
    }

    // guard: single SELECT only
    private boolean isSafeSelect(String sql) {
        if (sql == null) return false;
        String s = sql.trim();
        if (s.isEmpty()) return false;
        // no multiple statements / tx
        String lower = s.toLowerCase();
        if (lower.contains(";") || lower.contains("\n;")) return false;
        String[] forbidden = new String[]{
                "insert ", "update ", "delete ", "merge ", "alter ", "drop ", "truncate ",
                "create ", "grant ", "revoke ", "commit", "rollback", "execute ", "exec "
        };
        for (String f : forbidden) {
            if (lower.contains(f)) return false;
        }
        // must start with SELECT (allow CTE)
        String noLead = lower.replaceAll("^/\\*.*?\\*/", "").trim(); // strip leading comment
        if (noLead.startsWith("with ")) return true; // allow CTE
        return noLead.startsWith("select ") || noLead.startsWith("select\n") || noLead.equals("select");
    }
}
