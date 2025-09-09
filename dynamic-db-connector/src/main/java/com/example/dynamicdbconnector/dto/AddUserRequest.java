// src/main/java/com/example/dynamicdbconnector/dto/AddUserRequest.java
package com.example.dynamicdbconnector.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;
import java.util.List;

@Data
public class AddUserRequest {

    @NotBlank(message = "Username cannot be blank")
    private String username;

    @NotBlank(message = "Password cannot be blank")
    private String password;

    @NotEmpty(message = "User must have at least one role")
    private List<String> roles;
}
