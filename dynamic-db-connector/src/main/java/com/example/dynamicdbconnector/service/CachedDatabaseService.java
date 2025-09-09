package com.example.dynamicdbconnector.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.stereotype.Service;
import org.springframework.data.redis.core.RedisTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.dynamicdbconnector.dto.DatabaseStatusResponse;
import com.example.dynamicdbconnector.dto.DatabaseConfig;
import com.example.dynamicdbconnector.dto.UserSession;
import com.example.dynamicdbconnector.dto.DashboardStats;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Enhanced Database Service with Redis Caching
 */
@Service
public class CachedDatabaseService {

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;
    
    @Autowired
    private DatabaseConnectionService databaseConnectionService;
    
    @Autowired
    private ObjectMapper objectMapper;

    /**
     * Cache database statuses for 30 seconds to reduce SQL Server load
     */
    @Cacheable(value = "database-statuses", key = "'all-databases'")
    public List<DatabaseStatusResponse> getCachedDatabaseStatuses() {
        // This will only hit the database if cache is empty or expired
        return databaseConnectionService.getDatabaseStatuses();
    }

    /**
     * Cache individual database configuration for 10 minutes
     */
    @Cacheable(value = "database-configs", key = "#identifier")
    public DatabaseConfig getCachedDatabaseConfig(String identifier) {
        return databaseConnectionService.getManagedConfigs().get(identifier);
    }

    /**
     * Cache log analysis results for 5 minutes
     */
    @Cacheable(value = "log-analysis", key = "#serverId + '-' + #logLevel + '-' + #limit")
    public String getCachedLogAnalysis(String serverId, String logLevel, int limit) {
        // Expensive AI analysis - cache the results
        return performExpensiveLogAnalysis(serverId, logLevel, limit);
    }

    /**
     * Cache dashboard statistics for 1 minute
     */
    @Cacheable(value = "dashboard-stats", key = "'dashboard-' + #timeRange")
    public DashboardStats getCachedDashboardStats(String timeRange) {
        return calculateDashboardStatistics(timeRange);
    }

    /**
     * Invalidate cache when database configuration changes
     */
    @CacheEvict(value = {"database-statuses", "database-configs"}, allEntries = true)
    public void clearDatabaseCache() {
        // Called when database configurations are updated
    }

    /**
     * Update cache with new data
     */
    @CachePut(value = "database-statuses", key = "'all-databases'")
    public List<DatabaseStatusResponse> updateDatabaseStatusCache() {
        return databaseConnectionService.getDatabaseStatuses();
    }

    /**
     * Custom caching for complex queries with TTL
     */
    public String getCachedQueryResult(String queryKey, String sqlQuery) {
        String cacheKey = "query-result:" + queryKey;
        
        // Try to get from cache first
        String cachedResult = (String) redisTemplate.opsForValue().get(cacheKey);
        if (cachedResult != null) {
            return cachedResult;
        }

        // Execute expensive query
        String result = executeExpensiveQuery(sqlQuery);
        
        // Cache for 5 minutes
        redisTemplate.opsForValue().set(cacheKey, result, Duration.ofMinutes(5));
        
        return result;
    }

    /**
     * Cache user sessions and permissions
     */
    public void cacheUserSession(String userId, UserSession session) {
        String cacheKey = "user-session:" + userId;
        redisTemplate.opsForValue().set(cacheKey, session, Duration.ofHours(1));
    }

    public UserSession getCachedUserSession(String userId) {
        String cacheKey = "user-session:" + userId;
        return (UserSession) redisTemplate.opsForValue().get(cacheKey);
    }

    /**
     * Cache log aggregations for reports
     */
    public void cacheLogAggregation(String aggregationKey, Object data) {
        String cacheKey = "log-aggregation:" + aggregationKey;
        redisTemplate.opsForValue().set(cacheKey, data, Duration.ofMinutes(10));
    }

    // Private helper methods
    private String performExpensiveLogAnalysis(String serverId, String logLevel, int limit) {
        // This would normally take 5-10 seconds with AI processing
        // With caching, subsequent calls return instantly
        return "AI Analysis Results...";
    }

    private DashboardStats calculateDashboardStatistics(String timeRange) {
        // Complex aggregation queries that take time
        return new DashboardStats();
    }

    private String executeExpensiveQuery(String sqlQuery) {
        // Execute complex SQL query
        return "Query Results...";
    }
}
