package com.example.dynamicdbconnector.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.*;

@Service
public class ErrorQueryService {

    private static final Logger logger = LoggerFactory.getLogger(ErrorQueryService.class);
    private final JdbcTemplate jdbc;

    public ErrorQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> search(
            OffsetDateTime from,
            OffsetDateTime to,
            String level,
            Integer topicId,
            String search,
            String sortBy,
            String sortDir,
            int page,
            int pageSize
    ) {
        int safePage = Math.max(1, page);
        int safePageSize = Math.min(Math.max(1, pageSize), 200);
        int offset = (safePage - 1) * safePageSize;

    // where
        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        if (from != null) {
            where.append(" AND dd.full_datetime >= ? ");
            params.add(java.sql.Timestamp.from(from.toInstant()));
        }
        if (to != null) {
            where.append(" AND dd.full_datetime <= ? ");
            params.add(java.sql.Timestamp.from(to.toInstant()));
        }
        if (level != null && !level.isBlank()) {
            where.append(" AND UPPER(fl.log_level) = ? ");
            params.add(level.trim().toUpperCase());
        }
        if (topicId != null) {
            where.append(" AND fl.topic_id = ? ");
            params.add(topicId);
        }
        if (search != null && !search.isBlank()) {
            where.append(" AND fl.message LIKE ? ");
            params.add("%" + search + "%");
        }

        String baseFrom = " FROM fact_logs fl " +
                " JOIN dim_datetime dd ON dd.id = fl.datetime_id " +
                " LEFT JOIN dim_server ds ON ds.id = fl.server_id " +
                " LEFT JOIN dim_topic dt ON dt.id = fl.topic_id ";

    String select = "SELECT fl.id AS log_id, dd.full_datetime AS timestamp, fl.log_level, " +
        " ds.server_id AS component, ds.server_type, fl.topic_id, dt.mistral_title, dt.mistral_severity, " +
        " CAST(dt.lda_coherence AS FLOAT) AS confidence_score, fl.message, COUNT(*) OVER() AS total_count ";

    // sort whitelist
        String sortColumn;
        if (sortBy == null || sortBy.isBlank()) {
            sortColumn = "dd.full_datetime";
    } else {
            switch (sortBy.trim().toLowerCase()) {
                case "time":
                case "timestamp":
                    sortColumn = "dd.full_datetime"; break;
                case "level":
                    sortColumn = "fl.log_level"; break;
                case "component":
                    sortColumn = "ds.server_id"; break;
                case "servertype":
                case "server_type":
                    sortColumn = "ds.server_type"; break;
                case "title":
                    sortColumn = "dt.mistral_title"; break;
                case "confidence":
                    sortColumn = "fl.confidence_score"; break;
                case "topicid":
                case "topic_id":
                    sortColumn = "fl.topic_id"; break;
                default:
                    sortColumn = "dd.full_datetime"; // fallback
            }
        }
        String direction = (sortDir != null && sortDir.equalsIgnoreCase("asc")) ? "ASC" : "DESC";

    // order by + tiebreakers
        StringBuilder orderBy = new StringBuilder(" ORDER BY ").append(sortColumn).append(' ').append(direction);
        if (!"dd.full_datetime".equalsIgnoreCase(sortColumn)) {
            orderBy.append(", dd.full_datetime DESC, fl.id DESC");
        } else {
            // when timestamp primary
            orderBy.append(", fl.id DESC");
        }
        String orderAndPage = orderBy.toString() + " OFFSET " + offset + " ROWS FETCH NEXT " + safePageSize + " ROWS ONLY ";

    // params only (paging inlined)
    List<Object> pageParams = new ArrayList<>(params);

    String sql = select + baseFrom + where + orderAndPage;

        List<Map<String, Object>> items;
        try {
            items = jdbc.queryForList(sql, pageParams.toArray());
        } catch (DataAccessException e) {
            logger.error("Error query failed: {}", e.getMessage());
            items = List.of();
        }
        long total = 0L;
        if (!items.isEmpty()) {
            Object tc = items.get(0).get("total_count");
            if (tc instanceof Number) total = ((Number) tc).longValue();
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("page", safePage);
        out.put("pageSize", safePageSize);
        out.put("total", total);
        return out;
    }

    public List<Map<String, Object>> listTopics(int limit) {
        int lim = Math.min(Math.max(1, limit), 200);
        String sql = "SELECT TOP " + lim + " id AS topic_id, " +
                " COALESCE(NULLIF(mistral_title,''), topic_name) AS title, " +
                " mistral_severity, topic_keywords " +
                " FROM dim_topic ORDER BY id";
        try {
            return jdbc.queryForList(sql);
        } catch (DataAccessException e) {
            logger.error("List topics failed: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * Export rows as a list (no pagination) with the same filters; capped by limit to avoid huge responses.
     */
    public List<Map<String, Object>> export(
            OffsetDateTime from,
            OffsetDateTime to,
            String level,
            Integer topicId,
            String search,
            String sortBy,
            String sortDir,
            int limit
    ) {
        int lim = Math.min(Math.max(1, limit), 10000);

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        if (from != null) {
            where.append(" AND dd.full_datetime >= ? ");
            params.add(java.sql.Timestamp.from(from.toInstant()));
        }
        if (to != null) {
            where.append(" AND dd.full_datetime <= ? ");
            params.add(java.sql.Timestamp.from(to.toInstant()));
        }
        if (level != null && !level.isBlank()) {
            where.append(" AND UPPER(fl.log_level) = ? ");
            params.add(level.trim().toUpperCase());
        }
        if (topicId != null) {
            where.append(" AND fl.topic_id = ? ");
            params.add(topicId);
        }
        if (search != null && !search.isBlank()) {
            where.append(" AND fl.message LIKE ? ");
            params.add("%" + search + "%");
        }

        String baseFrom = " FROM fact_logs fl " +
                " JOIN dim_datetime dd ON dd.id = fl.datetime_id " +
                " LEFT JOIN dim_server ds ON ds.id = fl.server_id " +
                " LEFT JOIN dim_topic dt ON dt.topic_id = fl.topic_id ";

    String select = "SELECT TOP " + lim +
                " fl.id AS log_id, dd.full_datetime AS timestamp, fl.log_level, " +
                " ds.server_id AS component, ds.server_type, fl.topic_id, dt.mistral_title, dt.mistral_severity, " +
                " fl.confidence_score, fl.message ";

        String sortColumn;
        if (sortBy == null || sortBy.isBlank()) {
            sortColumn = "dd.full_datetime";
    } else {
            switch (sortBy.trim().toLowerCase()) {
                case "time":
                case "timestamp":
                    sortColumn = "dd.full_datetime"; break;
                case "component":
                    sortColumn = "ds.server_id"; break;
                case "servertype":
                case "server_type":
                    sortColumn = "ds.server_type"; break;
                case "title":
                    sortColumn = "dt.mistral_title"; break;
                case "confidence":
                    sortColumn = "fl.confidence_score"; break;
                case "topicid":
                case "topic_id":
                    sortColumn = "fl.topic_id"; break;
                default:
                    sortColumn = "dd.full_datetime";
            }
        }
        String direction = (sortDir != null && sortDir.equalsIgnoreCase("asc")) ? "ASC" : "DESC";
        StringBuilder orderBy = new StringBuilder(" ORDER BY ").append(sortColumn).append(' ').append(direction);
        if (!"dd.full_datetime".equalsIgnoreCase(sortColumn)) {
            orderBy.append(", dd.full_datetime DESC, fl.id DESC");
        } else {
            orderBy.append(", fl.id DESC");
        }

        String sql = select + baseFrom + where + orderBy;
        try {
            return jdbc.queryForList(sql, params.toArray());
        } catch (DataAccessException e) {
            logger.error("Export query failed: {}", e.getMessage());
            return List.of();
        }
    }
}
