// src/main/java/com/example/dynamicdbconnector/dto/LoginRequest.java
package com.example.dynamicdbconnector.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LoginRequest {
    @NotBlank
    private String username;

    @NotBlank
    private String password;
}
