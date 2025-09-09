// src/main/java/com/example/dynamicdbconnector/controller/UserController.java
package com.example.dynamicdbconnector.controller;

import com.example.dynamicdbconnector.dto.AddUserRequest;
import com.example.dynamicdbconnector.dto.UserResponse;
import com.example.dynamicdbconnector.security.UserDetailsServiceImpl;
import com.example.dynamicdbconnector.service.AuditService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('ADMIN')") // Secures all methods in this controller for ADMIN role only
public class UserController {

    @Autowired
    private UserDetailsServiceImpl userDetailsService;

    @Autowired
    private AuditService auditService;

    @GetMapping
    public ResponseEntity<List<UserResponse>> getAllUsers() {
        return ResponseEntity.ok(userDetailsService.getAllUsers());
    }

    @PostMapping
    public ResponseEntity<?> addUser(@Valid @RequestBody AddUserRequest addUserRequest) {
        try {
            userDetailsService.addUser(addUserRequest.getUsername(), addUserRequest.getPassword(), addUserRequest.getRoles());
            auditService.logAction("SYSTEM", "USER_MANAGEMENT", "Added new user: " + addUserRequest.getUsername());
            return ResponseEntity.status(HttpStatus.CREATED).body("User '" + addUserRequest.getUsername() + "' created successfully.");
        } catch (Exception e) { // Catch broader exceptions for file I/O
            auditService.logFailedAction("SYSTEM", "USER_MANAGEMENT", "Failed to add user", e.getMessage());
            // Use CONFLICT for user already exists, INTERNAL_SERVER_ERROR for file issues
            if (e instanceof IllegalArgumentException) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
            }
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to save user: " + e.getMessage());
        }
    }

    @DeleteMapping("/{username}")
    public ResponseEntity<?> deleteUser(@PathVariable String username) {
        if ("admin".equalsIgnoreCase(username)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Cannot delete the primary admin account.");
        }
        try {
            userDetailsService.deleteUser(username);
            auditService.logAction("SYSTEM", "USER_MANAGEMENT", "Deleted user: " + username);
            return ResponseEntity.ok("User '" + username + "' deleted successfully.");
        } catch (Exception e) { // Catch broader exceptions for file I/O
            auditService.logFailedAction("SYSTEM", "USER_MANAGEMENT", "Failed to delete user", e.getMessage());
            if (e instanceof IllegalArgumentException) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
            }
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Failed to delete user: " + e.getMessage());
        }
    }
}
