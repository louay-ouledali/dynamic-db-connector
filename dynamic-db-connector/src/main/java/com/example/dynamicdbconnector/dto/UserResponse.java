// src/main/java/com/example/dynamicdbconnector/dto/UserResponse.java
package com.example.dynamicdbconnector.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserResponse {
    private String username;
    private List<String> roles;
}
