package com.example.dynamicdbconnector.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

// path mapping (host <-> container)
@Service
public class PathMappingService {

    @Value("${app.log.path.mapping.enabled:false}")
    private boolean pathMappingEnabled;

    @Value("${app.log.path.mapping.host-prefix:}")
    private String hostPrefix;

    @Value("${app.log.path.mapping.container-prefix:}")
    private String containerPrefix;

    // translate host -> container
    public String translatePath(String hostPath) {
        if (!pathMappingEnabled || hostPath == null || hostPath.isBlank()) {
            return hostPath;
        }

        if (hostPrefix.isEmpty() || containerPrefix.isEmpty()) {
            return hostPath;
        }

    // normalize slashes
        String normalizedPath = hostPath.replace("\\", "/");
        String normalizedHostPrefix = hostPrefix.replace("\\", "/");

        if (normalizedPath.startsWith(normalizedHostPrefix)) {
            String relativePath = normalizedPath.substring(normalizedHostPrefix.length());
            // ensure leading /
            if (!relativePath.startsWith("/")) {
                relativePath = "/" + relativePath;
            }
            return containerPrefix + relativePath;
        }

        return hostPath;
    }

    // enabled?
    public boolean isPathMappingEnabled() {
        return pathMappingEnabled;
    }
}
