// src/main/java/com/example/dynamicdbconnector/dto/DatabaseConfig.java
package com.example.dynamicdbconnector.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class DatabaseConfig {

    private String identifier;
    @NotBlank(message = "Username cannot be empty")
    private String username;
    private String password;
    @NotNull(message = "Port cannot be empty")
    @Min(value = 1, message = "Port must be a positive number")
    private Integer port;
    private String connectorType;
    private String host = "localhost";
    private String databaseName;
    private String instanceName;
    private String sidOrServiceName;
    private String connectionType = "service";
    private boolean useSshTunnel = false;
    private String sshHost;
    private Integer sshPort = 22;
    private String sshUsername;
    private String sshPassword;
    private String sshPrivateKeyPath;
    private String sshPassphrase;
    private Integer assignedLocalPort;
    private String serverLogFilePath; // RENAMED from sshLogFilePath

    public String getJdbcUrl() {
        String actualHost = this.useSshTunnel ? "localhost" : this.host;
        Integer actualPort = this.useSshTunnel ? this.assignedLocalPort : this.port;

        if (this.useSshTunnel && this.assignedLocalPort == null) {
            throw new IllegalStateException("Assigned local port not set for SSH tunnel. " +
                                            "Ensure SSH tunnel is established before calling getJdbcUrl().");
        }
        if (!this.useSshTunnel && this.port == null) {
             throw new IllegalStateException("Port not set for direct database connection.");
        }

        switch (this.connectorType.toLowerCase()) {
            case "mysql":
                return "jdbc:mysql://" + actualHost + ":" + actualPort + "/" + (this.databaseName != null ? this.databaseName : "");
            case "postgresql":
                return "jdbc:postgresql://" + actualHost + ":" + actualPort + "/" + (this.databaseName != null ? this.databaseName : "");
            case "oracle":
                if ("sid".equalsIgnoreCase(this.connectionType)) {
                    return "jdbc:oracle:thin:@" + actualHost + ":" + actualPort + ":" + (this.sidOrServiceName != null ? this.sidOrServiceName : "");
                } else if ("service".equalsIgnoreCase(this.connectionType)) {
                    return "jdbc:oracle:thin:@" + actualHost + ":" + actualPort + "/" + (this.sidOrServiceName != null ? this.sidOrServiceName : "");
                } else {
                    throw new IllegalArgumentException("Unsupported Oracle connection type: " + this.connectionType + ". Use 'sid' or 'service'.");
                }
            case "h2":
                return "jdbc:h2:mem:" + (this.databaseName != null && !this.databaseName.isEmpty() ? this.databaseName : "testdb");
            case "sqlserver":
                StringBuilder urlBuilder = new StringBuilder("jdbc:sqlserver://")
                                                .append(actualHost)
                                                .append(":")
                                                .append(actualPort);
                if (this.instanceName != null && !this.instanceName.isEmpty()) {
                    urlBuilder.append(";instanceName=").append(this.instanceName);
                }
                if (this.databaseName != null && !this.databaseName.isEmpty()) {
                    urlBuilder.append(";databaseName=").append(this.databaseName);
                }
                urlBuilder.append(";encrypt=true;trustServerCertificate=true");
                return urlBuilder.toString();
            default:
                throw new IllegalArgumentException("Unsupported connector type: " + this.connectorType);
        }
    }
}
