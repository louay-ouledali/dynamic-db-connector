package com.example.dynamicdbconnector.controller;

import com.example.dynamicdbconnector.service.ErrorQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/errors")
public class ErrorController {

    private final ErrorQueryService svc;

    public ErrorController(ErrorQueryService svc) {
        this.svc = svc;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<?> search(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,

            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,

            @RequestParam(required = false, defaultValue = "ERROR") String level,
            @RequestParam(required = false) Integer topicId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false, defaultValue = "time") String sortBy,
            @RequestParam(required = false, defaultValue = "desc") String sortDir,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int pageSize
    ) {
        return ResponseEntity.ok(svc.search(from, to, level, topicId, q, sortBy, sortDir, page, pageSize));
    }

    @GetMapping("/topics")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<?> topics(@RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(svc.listTopics(limit));
    }

    @GetMapping(value = "/export", produces = "text/csv")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ResponseEntity<String> export(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,

            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,

            @RequestParam(required = false, defaultValue = "ERROR") String level,
            @RequestParam(required = false) Integer topicId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false, defaultValue = "time") String sortBy,
            @RequestParam(required = false, defaultValue = "desc") String sortDir,
            @RequestParam(required = false, defaultValue = "1000") int limit
    ) {
        List<Map<String, Object>> rows = svc.export(from, to, level, topicId, q, sortBy, sortDir, limit);
        StringBuilder sb = new StringBuilder();
        sb.append("log_id,timestamp,log_level,component,server_type,topic_id,mistral_title,mistral_severity,confidence_score,message\n");
        for (Map<String, Object> r : rows) {
            sb.append(safeCsv(r.get("log_id"))).append(',')
              .append(safeCsv(r.get("timestamp"))).append(',')
              .append(safeCsv(r.get("log_level"))).append(',')
              .append(safeCsv(r.get("component"))).append(',')
              .append(safeCsv(r.get("server_type"))).append(',')
              .append(safeCsv(r.get("topic_id"))).append(',')
              .append(safeCsv(r.get("mistral_title"))).append(',')
              .append(safeCsv(r.get("mistral_severity"))).append(',')
              .append(safeCsv(r.get("confidence_score"))).append(',')
              .append(safeCsv(r.get("message"))).append('\n');
        }
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=errors.csv")
                .body(sb.toString());
    }

    private String safeCsv(Object v) {
        if (v == null) return "";
        String s = String.valueOf(v);
        if (s.contains(",") || s.contains("\n") || s.contains("\"")) {
            s = '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
