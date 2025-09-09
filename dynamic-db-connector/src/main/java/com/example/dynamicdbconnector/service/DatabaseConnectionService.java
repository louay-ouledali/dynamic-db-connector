// src/main/java/com/example/dynamicdbconnector/service/DatabaseConnectionService.java
package com.example.dynamicdbconnector.service;

import com.example.dynamicdbconnector.dto.DatabaseConfig;
import com.example.dynamicdbconnector.dto.DatabaseStatusResponse;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.DatabaseMetaData;
import java.sql.Statement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class DatabaseConnectionService {

    private static final Logger logger = LoggerFactory.getLogger(DatabaseConnectionService.class);
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Map<String, DatabaseConfig> managedConfigs = new ConcurrentHashMap<>();
    private final Map<String, DataSource> managedDataSources = new ConcurrentHashMap<>();
    private final Map<String, Session> sshSessions = new ConcurrentHashMap<>();
    private final AtomicInteger lastAssignedPort = new AtomicInteger(10000);

    // Async transfer support
    public static class TransferStatus {
        public enum State { RUNNING, COMPLETED, FAILED, CANCELED }
        public volatile State state = State.RUNNING;
        public volatile long processed = 0;
        public volatile long inserted = 0;
        public volatile String error = null;
        public volatile boolean cancelRequested = false;
        public final String id;
        public final String source;
        public final String target;
        public final String table;
        public TransferStatus(String id, String source, String target, String table) {
            this.id = id; this.source = source; this.target = target; this.table = table;
        }
    }
    private final Map<String, TransferStatus> transfers = new ConcurrentHashMap<>();
    private final Map<String, Future<?>> transferFutures = new ConcurrentHashMap<>();
    private final ExecutorService transferExecutor = Executors.newFixedThreadPool(2);

    @Autowired
    private AuditService auditService;

    @Autowired
    private PathMappingService pathMappingService;

    public Map<String, DatabaseConfig> getManagedConfigs() {
        return Collections.unmodifiableMap(managedConfigs);
    }

    public boolean addDataSource(String identifier, DatabaseConfig config) throws Exception {
        config.setIdentifier(identifier);
        managedConfigs.put(identifier, config);
        logger.info("Configuration for database '{}' stored/updated in managedConfigs.", identifier);
        establishConnectionPool(identifier, config);

        auditService.logAction(identifier, config.getConnectorType(), "Added new database connection.");

        return true;
    }

    private void establishConnectionPool(String identifier, DatabaseConfig config) throws Exception {
        closeConnection(identifier);

        if (config.isUseSshTunnel()) {
            int localPort = getNextAvailablePort();
            config.setAssignedLocalPort(localPort);
            Session session = createSshTunnel(config, localPort, config.getHost(), config.getPort());
            sshSessions.put(identifier, session);
            logger.info("SSH tunnel established for '{}'", identifier);
        }

        HikariDataSource dataSource = null;
        try {
            HikariConfig hikariConfig = createHikariConfig(config);
            dataSource = new HikariDataSource(hikariConfig);
            try (Connection connection = dataSource.getConnection()) {
                logger.info("Successfully established and tested connection for database: {}", identifier);
            }
            managedDataSources.put(identifier, dataSource);
        } catch (Exception e) {
            logger.error("Failed to establish connection pool for {}: {}", identifier, e.getMessage());
            if (dataSource != null) {
                dataSource.close();
            }
            closeSshSession(identifier);
            throw e;
        }
    }

    public String testDatabaseConnection(DatabaseConfig config) throws Exception {
        String tempIdentifier = "temp_test_" + System.currentTimeMillis();
        config.setIdentifier(tempIdentifier);
        managedConfigs.put(tempIdentifier, config);
        try {
            establishConnectionPool(tempIdentifier, config);
            return String.format("Test connection to %s at %s:%d successful!",
                                 config.getConnectorType(), config.getHost(), config.getPort());
        } finally {
            // temp cleanup
            cleanupTempDataSource(tempIdentifier);
        }
    }

    // temp clean (no audit)
    private void cleanupTempDataSource(String identifier) {
        managedConfigs.remove(identifier);
        closeConnection(identifier); // This already closes DataSource and SSH session
        logger.info("Temporary test database configuration and connection pool for '{}' removed.", identifier);
    }


    public List<DatabaseStatusResponse> getDatabaseStatuses() {
        return managedConfigs.values().stream().map(config -> {
            String identifier = config.getIdentifier();
            DatabaseStatusResponse statusResponse = new DatabaseStatusResponse();
            statusResponse.setIdentifier(identifier);
            statusResponse.setConnectorType(config.getConnectorType());
            statusResponse.setHost(config.getHost());
            statusResponse.setPort(config.getPort());
            statusResponse.setDatabaseName(config.getDatabaseName());
            statusResponse.setSidOrServiceName(config.getSidOrServiceName());
            statusResponse.setInstanceName(config.getInstanceName());
            statusResponse.setUseSshTunnel(config.isUseSshTunnel());
            statusResponse.setLastCheckTime(LocalDateTime.now().format(DATE_TIME_FORMATTER));

            DataSource dataSource = managedDataSources.get(identifier);
            if (dataSource != null) {
                try (Connection connection = dataSource.getConnection()) {
                    if (connection.isValid(2)) {
                        statusResponse.setStatus("CONNECTED");
                    } else {
                        statusResponse.setStatus("DISCONNECTED");
                        statusResponse.setLastErrorMessage("Connection in pool is no longer valid.");
                    }
                } catch (SQLException e) {
                    statusResponse.setStatus("DISCONNECTED");
                    statusResponse.setLastErrorMessage("Connection test failed: " + e.getMessage());
                }
            } else {
                statusResponse.setStatus("DISCONNECTED");
                statusResponse.setLastErrorMessage("Connection pool not active or failed to initialize.");
            }
            return statusResponse;
        }).collect(Collectors.toList());
    }

    public int executeUpdateQuery(String identifier, String sqlQuery) throws SQLException {
        DataSource dataSource = managedDataSources.get(identifier);
        DatabaseConfig config = managedConfigs.get(identifier);

        if (dataSource == null || config == null) {
            throw new IllegalArgumentException("Database with identifier '" + identifier + "' not found or inactive.");
        }

        String finalQuery = sqlQuery.trim();

        if ("oracle".equalsIgnoreCase(config.getConnectorType())) {
            if (finalQuery.endsWith(";")) {
                finalQuery = finalQuery.substring(0, finalQuery.length() - 1);
                logger.debug("Removed trailing semicolon from Oracle query.");
            }
        }

        int rowsAffected = 0;
        try {
            try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
                // timeout
                try { statement.setQueryTimeout(300); } catch (Throwable ignored) {}
                logger.info("Executing query on '{}': {}", identifier, finalQuery);
                statement.execute(finalQuery);
                rowsAffected = statement.getUpdateCount();
                logger.info("Query execution successful. Update count: {}", rowsAffected);
            }
            logger.debug("Attempting to log audit event for query execution...");
            auditService.logQueryExecution(identifier, config.getConnectorType(), finalQuery);
            logger.debug("Audit event for query execution logged successfully.");

            return rowsAffected;
        } catch (SQLException e) {
            logger.error("SQL execution failed for identifier '{}'", identifier, e);
            throw e;
        }
    }

    // read-only select (limit rows)
    public List<Map<String, Object>> executeQuery(String identifier, String sqlQuery, int limit) throws SQLException {
        DataSource dataSource = managedDataSources.get(identifier);
        DatabaseConfig config = managedConfigs.get(identifier);

        if (dataSource == null || config == null) {
            throw new IllegalArgumentException("Database with identifier '" + identifier + "' not found or inactive.");
        }

        String finalQuery = sqlQuery.trim();
        if (finalQuery.isEmpty()) {
            throw new IllegalArgumentException("SQL query cannot be empty");
        }

        List<Map<String, Object>> rows = new ArrayList<>();
    try (Connection connection = dataSource.getConnection();
         Statement statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
    // streaming fetch
    try { statement.setFetchSize(Math.max(1, Math.min(1000, limit > 0 ? limit : 1000))); } catch (Throwable ignored) {}
        try { statement.setQueryTimeout(300); } catch (Throwable ignored) {}
        ResultSet rs = statement.executeQuery(finalQuery);
            ResultSetMetaData meta = rs.getMetaData();
            int colCount = meta.getColumnCount();
            int count = 0;
            while (rs.next() && (limit <= 0 || count < limit)) {
                Map<String, Object> row = new java.util.LinkedHashMap<>();
                for (int i = 1; i <= colCount; i++) {
                    String name = meta.getColumnLabel(i);
                    if (name == null || name.isBlank()) name = meta.getColumnName(i);
                    Object val = rs.getObject(i);
                    row.put(name, val);
                }
                rows.add(row);
                count++;
            }
            auditService.logQueryExecution(identifier, config.getConnectorType(), finalQuery);
            return rows;
        } catch (SQLException e) {
            logger.error("SQL select failed for identifier '{}'", identifier, e);
            throw e;
        }
    }

    // table/view exists?
    public boolean tableExists(String identifier, String tableName) throws SQLException {
        DataSource dataSource = managedDataSources.get(identifier);
        DatabaseConfig config = managedConfigs.get(identifier);

        if (dataSource == null || config == null) {
            throw new IllegalArgumentException("Database with identifier '" + identifier + "' not found or inactive.");
        }
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("Table name is required");
        }

        String raw = tableName.trim();
        String schema = null;
        String name = raw;
    // schema.table
        int dot = raw.indexOf('.');
        if (dot > 0 && dot < raw.length() - 1) {
            schema = raw.substring(0, dot);
            name = raw.substring(dot + 1);
        }
    // unquote
    java.util.function.Function<String, String> unquote = s -> s == null ? null : s.replaceAll("^[`\\\"\\[]|[`\\\"\\]]$", "");
        schema = unquote.apply(schema);
        name = unquote.apply(name);

        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String currentSchema = null;
            try { currentSchema = conn.getSchema(); } catch (Throwable ignored) {}
            String user = null;
            try { user = meta.getUserName(); } catch (Throwable ignored) {}

            java.util.List<String> schemaCandidates = new java.util.ArrayList<>();
            if (schema != null && !schema.isBlank()) schemaCandidates.add(schema);
            if (currentSchema != null && !currentSchema.isBlank()) schemaCandidates.add(currentSchema);
            if (user != null && !user.isBlank()) schemaCandidates.add(user);
            schemaCandidates.add(null); // driver default

            String[] types = new String[]{"TABLE", "VIEW"};

            for (String sch : schemaCandidates) {
                // original | UPPER | lower
                String[] nameVariants = new String[]{ name, name != null ? name.toUpperCase() : null, name != null ? name.toLowerCase() : null };
                for (String nv : nameVariants) {
                    if (nv == null || nv.isBlank()) continue;
                    try (ResultSet trs = meta.getTables(null, sch, nv, types)) {
                        if (trs != null && trs.next()) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    public enum WriteMode { APPEND, TRUNCATE_INSERT }

    /**
     * Transfer data from source (selectSql) to target table.
     * - APPEND: insert rows into targetTable
     * - TRUNCATE_INSERT: TRUNCATE/DELETE targetTable then insert
     * Returns number of rows inserted.
     */
    public int transferData(String sourceIdentifier,
                            String targetIdentifier,
                            String selectSql,
                            String targetTable,
                            WriteMode mode,
                            int batchSize) throws SQLException {
        return transferData(sourceIdentifier, targetIdentifier, selectSql, targetTable, mode, batchSize, null, null);
    }

    /**
     * Column mapping entry used to specify source column index and target column name, and inclusion flag.
     */
    public static class ColumnMappingEntry {
        public int sourceIndex; // 1-based index into ResultSet
        public String targetName;
        public boolean include = true;
    }

    /**
     * Transfer with optional column mapping and progress callback.
     */
    public int transferData(String sourceIdentifier,
                            String targetIdentifier,
                            String selectSql,
                            String targetTable,
                            WriteMode mode,
                            int batchSize,
                            List<ColumnMappingEntry> mapping,
                            TransferStatus status) throws SQLException {
        DataSource sourceDs = managedDataSources.get(sourceIdentifier);
        DataSource targetDs = managedDataSources.get(targetIdentifier);
        DatabaseConfig sourceCfg = managedConfigs.get(sourceIdentifier);
        DatabaseConfig targetCfg = managedConfigs.get(targetIdentifier);

        if (sourceDs == null || sourceCfg == null) {
            throw new IllegalArgumentException("Source database '" + sourceIdentifier + "' not found or inactive.");
        }
        if (targetDs == null || targetCfg == null) {
            throw new IllegalArgumentException("Target database '" + targetIdentifier + "' not found or inactive.");
        }
        if (targetTable == null || targetTable.isBlank()) {
            throw new IllegalArgumentException("Target table name is required");
        }
        String finalSelect = selectSql.trim();
        if (finalSelect.isEmpty()) {
            throw new IllegalArgumentException("Source SELECT query cannot be empty");
        }

        int totalInserted = 0;
        try (Connection srcConn = sourceDs.getConnection();
             Statement srcStmt = srcConn.createStatement();
             ResultSet rs = srcStmt.executeQuery(finalSelect);
             Connection tgtConn = targetDs.getConnection()) {

            // Prepare target table state
            // Resolve target table name for the target connector (handles PostgreSQL schema/case/quoting)
            ResolvedTable resolved = resolveTargetTable(tgtConn, targetCfg.getConnectorType(), targetTable);
            String targetTableSql = resolved.sqlName;

            if (mode == WriteMode.TRUNCATE_INSERT) {
                try (Statement s = tgtConn.createStatement()) {
                    try {
                        s.execute("TRUNCATE TABLE " + targetTableSql);
                    } catch (SQLException ex) {
                        logger.info("TRUNCATE failed, falling back to DELETE FROM {}: {}", targetTableSql, ex.getMessage());
                        s.execute("DELETE FROM " + targetTableSql);
                    }
                }
            }

            ResultSetMetaData meta = rs.getMetaData();
            int metaColCount = meta.getColumnCount();

            // Build mapping if not provided
            List<ColumnMappingEntry> effectiveMapping = new ArrayList<>();
            if (mapping == null || mapping.isEmpty()) {
                for (int i = 1; i <= metaColCount; i++) {
                    ColumnMappingEntry e = new ColumnMappingEntry();
                    e.sourceIndex = i;
                    String name = meta.getColumnLabel(i);
                    if (name == null || name.isBlank()) name = meta.getColumnName(i);
                    e.targetName = name;
                    e.include = true;
                    effectiveMapping.add(e);
                }
            } else {
                // filter included and sort by natural order provided
                for (ColumnMappingEntry e : mapping) {
                    if (e != null && e.include) effectiveMapping.add(e);
                }
            }
            if (effectiveMapping.isEmpty()) {
                throw new IllegalArgumentException("No columns selected for transfer");
            }

            StringBuilder cols = new StringBuilder();
            StringBuilder qs = new StringBuilder();
            // If target is PostgreSQL, normalize/quote column names against actual table definition
            if ("postgresql".equalsIgnoreCase(targetCfg.getConnectorType())) {
                Map<String, String> actualCols = loadPostgresColumns(tgtConn, resolved.schema, resolved.table);
                for (int idx = 0; idx < effectiveMapping.size(); idx++) {
                    ColumnMappingEntry e = effectiveMapping.get(idx);
                    String desired = e.targetName;
                    String exact = actualCols.getOrDefault(desired, actualCols.get(desired.toLowerCase()));
                    String sqlCol = exact != null ? quotePgIdentifier(exact) : quotePgIdentifier(desired);
                    cols.append(idx > 0 ? "," : "").append(sqlCol);
                    qs.append(idx > 0 ? "," : "").append("?");
                }
            } else {
                for (int idx = 0; idx < effectiveMapping.size(); idx++) {
                    ColumnMappingEntry e = effectiveMapping.get(idx);
                    cols.append(idx > 0 ? "," : "").append(e.targetName);
                    qs.append(idx > 0 ? "," : "").append("?");
                }
            }
            String insertSql = "INSERT INTO " + targetTableSql + " (" + cols + ") VALUES (" + qs + ")";

            try (PreparedStatement ps = tgtConn.prepareStatement(insertSql)) {
                int batch = 0;
                while (rs.next()) {
                    for (int i = 0; i < effectiveMapping.size(); i++) {
                        int srcIdx = effectiveMapping.get(i).sourceIndex;
                        Object val = rs.getObject(srcIdx);
                        ps.setObject(i + 1, val);
                    }
                    ps.addBatch();
                    batch++;
                    if (status != null) status.processed++;
                    if (status != null && status.cancelRequested) {
                        status.state = TransferStatus.State.CANCELED;
                        return totalInserted;
                    }
                    if (batchSize > 0 && batch >= batchSize) {
                        int[] res = ps.executeBatch();
                        totalInserted += java.util.Arrays.stream(res).map(r -> r < 0 ? 0 : r).sum();
                        batch = 0;
                        if (status != null) status.inserted = totalInserted;
                    }
                }
                if (batch > 0) {
                    int[] res = ps.executeBatch();
                    totalInserted += java.util.Arrays.stream(res).map(r -> r < 0 ? 0 : r).sum();
                    if (status != null) status.inserted = totalInserted;
                }
            }

            auditService.logAction(sourceIdentifier + "->" + targetIdentifier,
                    targetCfg.getConnectorType(),
                    String.format("Transferred data to %s (%s rows)", targetTable, totalInserted));
            return totalInserted;
        } catch (SQLException e) {
            logger.error("Data transfer failed from '{}' to '{}'", sourceIdentifier, targetIdentifier, e);
            throw e;
        }
    }

    // --- Helper types and methods for identifier resolution/quoting (focused on PostgreSQL) ---
    private static class ResolvedTable {
        final String schema; // exact-case schema as stored or null
        final String table;  // exact-case table as stored or provided
        final String sqlName; // qualified SQL name with proper quoting for the target
        ResolvedTable(String schema, String table, String sqlName) {
            this.schema = schema; this.table = table; this.sqlName = sqlName;
        }
    }

    private ResolvedTable resolveTargetTable(Connection conn, String connectorType, String input) throws SQLException {
        if (!"postgresql".equalsIgnoreCase(connectorType)) {
            // For non-Postgres, return as-is
            String schema = null;
            String name = input;
            int dot = input.indexOf('.');
            if (dot > 0 && dot < input.length() - 1) {
                schema = input.substring(0, dot);
                name = input.substring(dot + 1);
            }
            String qualified = (schema != null) ? (schema + "." + name) : name;
            return new ResolvedTable(schema, name, qualified);
        }

        // PostgreSQL: try to discover exact schema/name and build quoted SQL identifier
        String raw = input.trim();
        String schema = null;
        String name = raw;
        int dot = raw.indexOf('.');
        if (dot > 0 && dot < raw.length() - 1) {
            schema = raw.substring(0, dot);
            name = raw.substring(dot + 1);
        }
        // Strip surrounding quotes if present
        java.util.function.Function<String, String> unquote = s -> s == null ? null : s.replaceAll("^[`\\\"\\[]|[`\\\"\\]]$", "");
        schema = unquote.apply(schema);
        name = unquote.apply(name);

        String foundSchema = null;
        String foundName = null;
        try {
            DatabaseMetaData meta = conn.getMetaData();
            java.util.List<String> schemaCandidates = new java.util.ArrayList<>();
            if (schema != null && !schema.isBlank()) schemaCandidates.add(schema);
            // Try common defaults
            try { String current = conn.getSchema(); if (current != null && !current.isBlank()) schemaCandidates.add(current); } catch (Throwable ignored) {}
            schemaCandidates.add("public");
            schemaCandidates.add(null);

            String[] types = new String[]{"TABLE", "VIEW"};
            String[] nameVariants = new String[]{ name, name != null ? name.toLowerCase() : null, name != null ? name.toUpperCase() : null };
            outer:
            for (String sch : schemaCandidates) {
                for (String nv : nameVariants) {
                    if (nv == null || nv.isBlank()) continue;
                    try (ResultSet trs = meta.getTables(null, sch, nv, types)) {
                        if (trs != null && trs.next()) {
                            foundSchema = trs.getString("TABLE_SCHEM");
                            foundName = trs.getString("TABLE_NAME");
                            break outer;
                        }
                    }
                }
            }
        } catch (SQLException e) {
            // fall back silently
        }

        String useSchema = foundSchema != null ? foundSchema : schema;
        String useName = foundName != null ? foundName : name;
        String sqlName;
        if (useSchema != null && !useSchema.isBlank()) {
            sqlName = quotePgIdentifier(useSchema) + "." + quotePgIdentifier(useName);
        } else {
            sqlName = quotePgIdentifier(useName);
        }
        return new ResolvedTable(useSchema, useName, sqlName);
    }

    private Map<String, String> loadPostgresColumns(Connection conn, String schema, String table) throws SQLException {
        Map<String, String> map = new java.util.HashMap<>();
        if (table == null || table.isBlank()) return map;
        DatabaseMetaData meta = conn.getMetaData();
        try (ResultSet rs = meta.getColumns(null, schema, table, null)) {
            while (rs.next()) {
                String col = rs.getString("COLUMN_NAME");
                if (col != null) {
                    map.put(col, col); // exact
                    map.put(col.toLowerCase(), col); // case-insensitive lookup
                }
            }
        }
        return map;
    }

    private String quotePgIdentifier(String name) {
        if (name == null) return null;
        // If safe (all lowercase + digits + underscore and not starting with digit), leave unquoted
        if (name.matches("[a-z_][a-z0-9_]*")) return name;
        // Otherwise, double-quote and escape inner quotes
        return '"' + name.replace("\"", "\"\"") + '"';
    }

    public String startTransferAsync(String source,
                                     String target,
                                     String selectSql,
                                     String targetTable,
                                     WriteMode mode,
                                     int batchSize,
                                     List<ColumnMappingEntry> mapping) {
        String id = java.util.UUID.randomUUID().toString();
        TransferStatus status = new TransferStatus(id, source, target, targetTable);
        transfers.put(id, status);
        Future<?> future = transferExecutor.submit(() -> {
            try {
                transferData(source, target, selectSql, targetTable, mode, batchSize, mapping, status);
                if (status.state != TransferStatus.State.CANCELED) {
                    status.state = TransferStatus.State.COMPLETED;
                }
            } catch (Exception ex) {
                status.state = TransferStatus.State.FAILED;
                status.error = ex.getMessage();
            }
        });
        transferFutures.put(id, future);
        return id;
    }

    public TransferStatus getTransferStatus(String id) {
        return transfers.get(id);
    }

    public boolean cancelTransfer(String id) {
        TransferStatus st = transfers.get(id);
        if (st == null) return false;
        st.cancelRequested = true;
        Future<?> f = transferFutures.get(id);
        if (f != null) {
            f.cancel(true);
        }
        return true;
    }

    @PreDestroy
    public void shutdownExecutors() {
        transferExecutor.shutdownNow();
    }

    // ---------------------------------------------
    // DDL generation based on metadata and target DB
    // ---------------------------------------------
    public String generateCreateTableDDL(String sourceIdentifier, String selectSql, String targetConnectorType, String tableName) throws SQLException {
        DataSource sourceDs = managedDataSources.get(sourceIdentifier);
        if (sourceDs == null) {
            throw new IllegalArgumentException("Source database '" + sourceIdentifier + "' not found or inactive.");
        }
        String finalSelect = selectSql.trim();
        if (finalSelect.isEmpty()) {
            throw new IllegalArgumentException("Source SELECT query cannot be empty");
        }
        try (Connection conn = sourceDs.getConnection(); Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(finalSelect)) {
            ResultSetMetaData meta = rs.getMetaData();
            int colCount = meta.getColumnCount();
            StringBuilder sb = new StringBuilder();
            String t = targetConnectorType == null ? "" : targetConnectorType.toLowerCase();
            sb.append("CREATE TABLE ").append(tableName).append(" (\n");
            for (int i = 1; i <= colCount; i++) {
                String name = meta.getColumnLabel(i);
                if (name == null || name.isBlank()) name = meta.getColumnName(i);
                int jdbcType = meta.getColumnType(i);
                int precision = meta.getPrecision(i);
                int scale = meta.getScale(i);
                String typeStr = mapJdbcToTargetType(t, jdbcType, precision, scale);
                sb.append("  ").append(name).append(" ").append(typeStr);
                if (i < colCount) sb.append(",");
                sb.append("\n");
            }
            sb.append(")");
            return sb.toString();
        }
    }

    private String mapJdbcToTargetType(String target, int jdbcType, int precision, int scale) {
        // Basic mapping; can be extended for more fidelity
        switch (target) {
            case "mysql":
                return mapMySql(jdbcType, precision, scale);
            case "postgresql":
                return mapPostgres(jdbcType, precision, scale);
            case "sqlserver":
                return mapSqlServer(jdbcType, precision, scale);
            case "oracle":
                return mapOracle(jdbcType, precision, scale);
            case "h2":
                return mapH2(jdbcType, precision, scale);
            default:
                return mapPostgres(jdbcType, precision, scale);
        }
    }

    private String mapMySql(int t, int p, int s) {
        return switch (t) {
            case Types.VARCHAR, Types.LONGVARCHAR, Types.NVARCHAR -> "VARCHAR(" + Math.max(1, Math.min(p > 0 ? p : 255, 65535)) + ")";
            case Types.CHAR, Types.NCHAR -> "CHAR(" + Math.max(1, p > 0 ? p : 1) + ")";
            case Types.INTEGER -> "INT";
            case Types.BIGINT -> "BIGINT";
            case Types.SMALLINT, Types.TINYINT -> "SMALLINT";
            case Types.DECIMAL, Types.NUMERIC -> "DECIMAL(" + Math.max(1, p > 0 ? p : 18) + "," + Math.max(0, s) + ")";
            case Types.FLOAT, Types.REAL, Types.DOUBLE -> "DOUBLE";
            case Types.DATE -> "DATE";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "DATETIME";
            case Types.BOOLEAN, Types.BIT -> "TINYINT(1)";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "BLOB";
            default -> "TEXT";
        };
    }

    private String mapPostgres(int t, int p, int s) {
        return switch (t) {
            case Types.VARCHAR, Types.LONGVARCHAR, Types.NVARCHAR -> (p > 0 && p < 10485760) ? ("VARCHAR(" + p + ")") : "TEXT";
            case Types.CHAR, Types.NCHAR -> "CHAR(" + Math.max(1, p > 0 ? p : 1) + ")";
            case Types.INTEGER -> "INTEGER";
            case Types.BIGINT -> "BIGINT";
            case Types.SMALLINT, Types.TINYINT -> "SMALLINT";
            case Types.DECIMAL, Types.NUMERIC -> "NUMERIC(" + Math.max(1, p > 0 ? p : 18) + "," + Math.max(0, s) + ")";
            case Types.FLOAT, Types.REAL, Types.DOUBLE -> "DOUBLE PRECISION";
            case Types.DATE -> "DATE";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "TIMESTAMP";
            case Types.BOOLEAN, Types.BIT -> "BOOLEAN";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "BYTEA";
            default -> "TEXT";
        };
    }

    private String mapSqlServer(int t, int p, int s) {
        return switch (t) {
            case Types.VARCHAR, Types.LONGVARCHAR, Types.NVARCHAR -> (p > 0 && p <= 4000) ? ("NVARCHAR(" + p + ")") : "NVARCHAR(MAX)";
            case Types.CHAR, Types.NCHAR -> "NCHAR(" + Math.max(1, p > 0 ? p : 1) + ")";
            case Types.INTEGER -> "INT";
            case Types.BIGINT -> "BIGINT";
            case Types.SMALLINT, Types.TINYINT -> "SMALLINT";
            case Types.DECIMAL, Types.NUMERIC -> "DECIMAL(" + Math.max(1, p > 0 ? p : 18) + "," + Math.max(0, s) + ")";
            case Types.FLOAT, Types.REAL, Types.DOUBLE -> "FLOAT";
            case Types.DATE -> "DATE";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "DATETIME2";
            case Types.BOOLEAN, Types.BIT -> "BIT";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "VARBINARY(MAX)";
            default -> "NVARCHAR(MAX)";
        };
    }

    private String mapOracle(int t, int p, int s) {
        return switch (t) {
            case Types.VARCHAR, Types.LONGVARCHAR, Types.NVARCHAR, Types.CHAR, Types.NCHAR -> "VARCHAR2(" + Math.max(1, p > 0 ? p : 255) + ")";
            case Types.INTEGER, Types.BIGINT, Types.SMALLINT, Types.TINYINT -> "NUMBER(38)";
            case Types.DECIMAL, Types.NUMERIC -> "NUMBER(" + Math.max(1, p > 0 ? p : 18) + "," + Math.max(0, s) + ")";
            case Types.FLOAT, Types.REAL, Types.DOUBLE -> "BINARY_DOUBLE";
            case Types.DATE -> "DATE";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "TIMESTAMP";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "BLOB";
            default -> "CLOB";
        };
    }

    private String mapH2(int t, int p, int s) {
        return switch (t) {
            case Types.VARCHAR, Types.LONGVARCHAR, Types.NVARCHAR -> "VARCHAR(" + Math.max(1, p > 0 ? p : 255) + ")";
            case Types.CHAR, Types.NCHAR -> "CHAR(" + Math.max(1, p > 0 ? p : 1) + ")";
            case Types.INTEGER -> "INT";
            case Types.BIGINT -> "BIGINT";
            case Types.SMALLINT, Types.TINYINT -> "SMALLINT";
            case Types.DECIMAL, Types.NUMERIC -> "DECIMAL(" + Math.max(1, p > 0 ? p : 18) + "," + Math.max(0, s) + ")";
            case Types.FLOAT, Types.REAL, Types.DOUBLE -> "DOUBLE";
            case Types.DATE -> "DATE";
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> "TIMESTAMP";
            case Types.BOOLEAN, Types.BIT -> "BOOLEAN";
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> "BLOB";
            default -> "VARCHAR(255)";
        };
    }

    public void removeDataSource(String identifier) {
        DatabaseConfig config = managedConfigs.get(identifier);
        if (config != null) {
            // This is the correct place for this log.
            auditService.logAction(identifier, config.getConnectorType(), "Removed database connection.");
        }

        managedConfigs.remove(identifier);
        closeConnection(identifier);
        logger.info("Database configuration and connection pool for '{}' removed.", identifier);
    }

    public boolean restartDataSource(String identifier) throws Exception {
        DatabaseConfig config = managedConfigs.get(identifier);
        if (config == null) {
            throw new IllegalArgumentException("Database with identifier '" + identifier + "' not found.");
        }
        establishConnectionPool(identifier, config);

        auditService.logAction(identifier, config.getConnectorType(), "Restarted connection pool.");

        return true;
    }

    public String startDatabaseProcess(String identifier) {
        DatabaseConfig config = managedConfigs.get(identifier);
        if (config == null) {
            return "Database with identifier '" + identifier + "' not found in managed configurations.";
        }

        auditService.logAction(identifier, config.getConnectorType(), "Attempted to start server process.");

        String connectorType = config.getConnectorType().toLowerCase();
        String[] commandArray;

        try {
            switch (connectorType) {
                case "mysql":
                    commandArray = new String[]{"cmd.exe", "/c", "echo 'Simulating MySQL server start for " + identifier + "'"};
                    break;
                case "postgresql":
                    commandArray = new String[]{"cmd.exe", "/c", "echo 'Simulating PostgreSQL server start for " + identifier + "'"};
                    break;
                case "oracle":
                    commandArray = new String[]{"cmd.exe", "/c", "net start OracleServiceXE"};
                    logger.info("Attempting to execute actual Oracle server start command: net start OracleServiceXE");
                    break;
                case "sqlserver":
                    commandArray = new String[]{"cmd.exe", "/c", "echo 'Simulating SQL Server start for " + identifier + "'"};
                    break;
                default:
                    return "Database server start not supported for connector type: " + connectorType;
            }

            Process process = Runtime.getRuntime().exec(commandArray);

            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }

            int exitCode = process.waitFor();

            if (exitCode == 0) {
                logger.info("Database server start command executed successfully for {}. Output: {}", identifier, output.toString().trim());
                return "Database server start command executed successfully for " + identifier + ". Output: " + output.toString().trim();
            } else {
                StringBuilder errorOutput = new StringBuilder();
                 try (BufferedReader errorReader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                    String line;
                    while ((line = errorReader.readLine()) != null) {
                        errorOutput.append(line).append("\n");
                    }
                }
                logger.error("Database server start command failed for {}. Exit code: {}. Error: {}", identifier, exitCode, errorOutput.toString().trim());
                return "Database server start command failed for " + identifier + ". Exit code: " + exitCode + ". Error: " + errorOutput.toString().trim();
            }
        } catch (Exception e) {
            logger.error("Error attempting to start database server for {}: {}", identifier, e.getMessage());
            return "Error attempting to start database server for " + identifier + ": " + e.getMessage();
        }
    }

    public String getServerLog(String identifier) throws Exception {
        DatabaseConfig config = managedConfigs.get(identifier);
        if (config == null) {
            throw new IllegalArgumentException("Log Retrieval Failed: Configuration '" + identifier + "' not found.");
        }
        if (config.getServerLogFilePath() == null || config.getServerLogFilePath().isBlank()) {
            return "Log Retrieval Failed: Server log file path is not configured for '" + identifier + "'.";
        }

        if (config.isUseSshTunnel()) {
            return getServerLogViaSsh(config);
        } else {
            return getServerLogFromLocalFile(config);
        }
    }

    private String getServerLogViaSsh(DatabaseConfig config) throws Exception {
        JSch jsch = new JSch();
        Session session = null;
        ChannelExec channel = null;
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

            channel = (ChannelExec) session.openChannel("exec");
            String command = "tail -n 200 " + config.getServerLogFilePath();
            channel.setCommand(command);
            InputStream in = channel.getInputStream();
            channel.connect();

            String logContent = new String(in.readAllBytes());
            logger.info("Successfully retrieved server log for '{}' via SSH", config.getIdentifier());
            return logContent.isBlank() ? "Log file is empty or could not be read." : logContent;
        } finally {
            if (channel != null) channel.disconnect();
            if (session != null) session.disconnect();
        }
    }

    private String getServerLogFromLocalFile(DatabaseConfig config) throws IOException {
        // Translate host path to container path if running in Docker
        String originalPath = config.getServerLogFilePath();
        String translatedPath = pathMappingService.translatePath(originalPath);
        
        Path logPath = Paths.get(translatedPath);
        if (!Files.exists(logPath) || !Files.isReadable(logPath)) {
            return "Log Retrieval Failed: File does not exist or is not readable at: " + translatedPath + " (original: " + originalPath + ")";
        }

        List<String> allLines;
        try (Stream<String> stream = Files.lines(logPath)) {
            allLines = stream.collect(Collectors.toList());
        }

        int lineCount = allLines.size();
        int linesToRead = Math.min(lineCount, 200);
        List<String> lastLines = allLines.subList(lineCount - linesToRead, lineCount);
        String logContent = String.join("\n", lastLines);

        logger.info("Successfully retrieved server log for '{}' from local file", config.getIdentifier());
        return logContent.isBlank() ? "Log file is empty." : logContent;
    }

    public Map<String, String> getAllServerLogs() {
        return managedConfigs.keySet().stream()
            .collect(Collectors.toConcurrentMap(
                identifier -> identifier,
                identifier -> {
                    try {
                        return getServerLog(identifier);
                    } catch (Exception e) {
                        logger.error("Failed to retrieve log for {}: {}", identifier, e.getMessage());
                        return "Log Retrieval Failed: " + e.getMessage();
                    }
                }
            ));
    }

    private void closeConnection(String identifier) {
        DataSource dataSource = managedDataSources.remove(identifier);
        if (dataSource instanceof HikariDataSource) {
            ((HikariDataSource) dataSource).close();
            logger.info("Closed HikariDataSource for database: {}", identifier);
        }
        closeSshSession(identifier);
    }

    private void closeSshSession(String identifier) {
        Session session = sshSessions.remove(identifier);
        if (session != null && session.isConnected()) {
            session.disconnect();
            logger.info("Disconnected SSH session for database: {}", identifier);
        }
    }

    private String getDriverClassName(String connectorType) {
        return switch (connectorType.toLowerCase()) {
            case "mysql" -> "com.mysql.cj.jdbc.Driver";
            case "postgresql" -> "org.postgresql.Driver";
            case "oracle" -> "oracle.jdbc.OracleDriver";
            case "h2" -> "org.h2.Driver";
            case "sqlserver" -> "com.microsoft.sqlserver.jdbc.SQLServerDriver";
            default -> throw new IllegalArgumentException("Unsupported connector type: " + connectorType);
        };
    }

    private Session createSshTunnel(DatabaseConfig config, int localPort, String remoteHost, int remotePort) throws Exception {
        JSch jsch = new JSch();
        if (config.getSshPrivateKeyPath() != null && !config.getSshPrivateKeyPath().isEmpty()) {
            jsch.addIdentity(config.getSshPrivateKeyPath(), config.getSshPassphrase());
        }
        Session session = jsch.getSession(config.getSshUsername(), config.getSshHost(), config.getSshPort());
        session.setConfig("StrictHostKeyChecking", "no");
        if (config.getSshPassword() != null && !config.getSshPassword().isEmpty()) {
            session.setPassword(config.getSshPassword());
        }
        session.connect(30000);
        session.setPortForwardingL(localPort, remoteHost, remotePort);
        return session;
    }

    private int getNextAvailablePort() {
        return lastAssignedPort.incrementAndGet();
    }

    private HikariConfig createHikariConfig(DatabaseConfig config) {
        HikariConfig hikariConfig = new HikariConfig();
        hikariConfig.setJdbcUrl(config.getJdbcUrl());
        hikariConfig.setUsername(config.getUsername());
        hikariConfig.setPassword(config.getPassword());
        hikariConfig.setPoolName("HikariPool-" + config.getIdentifier());
        hikariConfig.setMaximumPoolSize(10);
        hikariConfig.setConnectionTimeout(30000);
        try {
            hikariConfig.setDriverClassName(getDriverClassName(config.getConnectorType()));
        } catch (IllegalArgumentException e) {
            logger.warn("Could not set driver class name for {}: {}", config.getConnectorType(), e.getMessage());
        }
        return hikariConfig;
    }
}
