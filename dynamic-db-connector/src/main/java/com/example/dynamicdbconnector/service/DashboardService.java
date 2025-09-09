package com.example.dynamicdbconnector.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class DashboardService {
    private static final Logger logger = LoggerFactory.getLogger(DashboardService.class);
    private final JdbcTemplate jdbc;

    public DashboardService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> getSummary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("timestamp", java.time.Instant.now().toString());

        out.put("total_logs", queryForLong("SELECT COUNT(*) FROM fact_logs"));
        out.put("error_logs", queryForLong("SELECT COUNT(*) FROM fact_logs WHERE UPPER(log_level) = 'ERROR'"));
        out.put("warn_logs", queryForLong("SELECT COUNT(*) FROM fact_logs WHERE UPPER(log_level) IN ('WARN','WARNING')"));

        String tsCol = detectFirstExistingColumn("fact_logs", List.of("event_time","timestamp","log_time","created_at"));
        if (tsCol != null) {
            out.put("errors_last_24h", queryForLong(
                    "SELECT COUNT(*) FROM fact_logs WHERE UPPER(log_level)='ERROR' AND " + tsCol + " >= DATEADD(day, -1, GETDATE())"));
        } else {
            out.put("errors_last_24h", 0L);
        }

        // server dimension/key detection
        String serverKey = detectFirstExistingColumn("fact_logs", List.of("server_id","server_key","server"));
        if (serverKey != null) {
            out.put("distinct_servers", queryForLong("SELECT COUNT(DISTINCT " + serverKey + ") FROM fact_logs"));
        } else {
            out.put("distinct_servers", 0L);
        }

        return out;
    }

    public List<Map<String, Object>> getTimeSeries(String severity, Integer days, String server) {
        String sev = severity != null ? severity.trim().toUpperCase() : null;
        int window = (days != null && days > 0 && days <= 3650) ? days : 30;
    String tsCol = detectFirstExistingColumn("fact_logs", List.of("event_time","timestamp","log_time","created_at"));
    if (tsCol == null) tsCol = "created_at"; // best-effort
        String serverCol = detectFirstExistingColumn("fact_logs", List.of("server_id","server","server_name","hostname"));

        StringBuilder sql = new StringBuilder();
        sql.append("SELECT CAST(").append(tsCol).append(" AS DATE) AS d, COUNT(*) AS c FROM fact_logs WHERE ")
           .append(tsCol).append(" >= DATEADD(day, -?, CAST(GETDATE() AS DATE))");
        List<Object> params = new ArrayList<>();
        params.add(window);
        if (sev != null && !sev.isEmpty()) {
            sql.append(" AND UPPER(log_level) = ?");
            params.add(sev);
        }
        if (server != null && !server.isBlank() && serverCol != null) {
            sql.append(" AND ").append(serverCol).append(" = ?");
            params.add(server);
        }
        sql.append(" GROUP BY CAST(").append(tsCol).append(" AS DATE) ORDER BY d");

        try {
            List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), params.toArray());
            return rows;
        } catch (DataAccessException e) {
            logger.error("Time series query failed: {}", e.getMessage());
            return List.of();
        }
    }

    public List<Map<String, Object>> getTopTopics(int limit) {
        int lim = (limit > 0 && limit <= 100) ? limit : 10;
    // join dim_topic -> fallback
        String labelExpr = "COALESCE(NULLIF(t.title,''), NULLIF(t.error_summary,''), CONCAT('Topic ', t.id))";
    String sqlJoin = "SELECT TOP " + lim + " " + labelExpr + " AS label, COUNT(*) AS cnt " +
                "FROM fact_logs f JOIN dim_topic t ON f.topic_id = t.id GROUP BY " + labelExpr + " ORDER BY cnt DESC";
        try {
            return jdbc.queryForList(sqlJoin);
        } catch (DataAccessException e) {
            logger.warn("Topic join failed, falling back to topic_id counts: {}", e.getMessage());
            try {
                return jdbc.queryForList("SELECT TOP " + lim + " topic_id AS label, COUNT(*) AS cnt FROM fact_logs WHERE topic_id IS NOT NULL GROUP BY topic_id ORDER BY cnt DESC");
            } catch (DataAccessException ex) {
                logger.error("Topic fallback failed: {}", ex.getMessage());
                return List.of();
            }
        }
    }

    public List<Map<String, Object>> getTopServers(int limit) {
        int lim = (limit > 0 && limit <= 100) ? limit : 10;
    // join dim_server
        String nameExpr = "COALESCE(NULLIF(s.name,''), NULLIF(s.server_name,''), NULLIF(s.hostname,''), CONCAT('Server ', s.id))";
    String sqlJoin = "SELECT TOP " + lim + " " + nameExpr + " AS label, COUNT(*) AS cnt " +
                "FROM fact_logs f JOIN dim_server s ON f.server_id = s.id GROUP BY " + nameExpr + " ORDER BY cnt DESC";
        try {
            return jdbc.queryForList(sqlJoin);
        } catch (DataAccessException e) {
            logger.warn("Server join failed, attempting fact_logs column fallback: {}", e.getMessage());
            String serverCol = detectFirstExistingColumn("fact_logs", List.of("server","server_name","hostname"));
            if (serverCol != null) {
                try {
                    return jdbc.queryForList("SELECT TOP " + lim + " " + serverCol + " AS label, COUNT(*) AS cnt FROM fact_logs WHERE " + serverCol + " IS NOT NULL GROUP BY " + serverCol + " ORDER BY cnt DESC");
                } catch (DataAccessException ex) {
                    logger.error("Server fallback failed: {}", ex.getMessage());
                }
            }
            return List.of();
        }
    }

    private Long queryForLong(String sql) {
        try {
            return jdbc.queryForObject(sql, Long.class);
        } catch (DataAccessException e) {
            logger.error("Query failed: {}", e.getMessage());
            return 0L;
        }
    }

    private String detectFirstExistingColumn(String table, List<String> candidates) {
        try {
            List<String> names = jdbc.queryForList(
                    "SELECT name FROM sys.columns WHERE object_id = OBJECT_ID(?)",
                    String.class,
                    table
            );
            for (String c : candidates) {
                for (String n : names) {
                    if (n.equalsIgnoreCase(c)) return n;
                }
            }
        } catch (DataAccessException e) {
            logger.warn("Column detection failed for {}: {}", table, e.getMessage());
        }
        return null;
    }
}
