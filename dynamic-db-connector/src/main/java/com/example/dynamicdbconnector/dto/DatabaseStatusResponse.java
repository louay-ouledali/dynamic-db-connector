// src/main/java/com/example/dynamicdbconnector/dto/DatabaseStatusResponse.java
package com.example.dynamicdbconnector.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data // Generates getters, setters, equals, hashCode, toString
@NoArgsConstructor // Generates a no-argument constructor
@AllArgsConstructor // Generates a constructor with all fields
public class DatabaseStatusResponse {
    private String identifier;
    private String connectorType;
    private String host;
    private Integer port;
    private String databaseName;
    private String sidOrServiceName;
    private String instanceName;
    private boolean useSshTunnel;
    private String status;
    private String lastCheckTime;
    private String lastErrorMessage;
}
