// src/main/java/com/example/dynamicdbconnector/controller/AuthController.java
package com.example.dynamicdbconnector.controller;

import com.example.dynamicdbconnector.dto.JwtResponse;
import com.example.dynamicdbconnector.dto.LoginRequest;
import com.example.dynamicdbconnector.security.JwtUtil;
import com.example.dynamicdbconnector.service.AuditService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger logger = LoggerFactory.getLogger(AuthController.class);

    @Autowired
    private AuthenticationManager authenticationManager;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private AuditService auditService; // audit

    @PostMapping("/login")
    public ResponseEntity<?> authenticateUser(@Valid @RequestBody LoginRequest loginRequest) {
        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(loginRequest.getUsername(), loginRequest.getPassword()));

            SecurityContextHolder.getContext().setAuthentication(authentication);
            String jwt = jwtUtil.generateJwtToken(authentication);

            User userDetails = (User) authentication.getPrincipal();
            List<String> roles = userDetails.getAuthorities().stream()
                    .map(item -> item.getAuthority())
                    .collect(Collectors.toList());

            // audit login
            auditService.logAction("SYSTEM", "AUTHENTICATION", String.format("User '%s' logged in successfully.", userDetails.getUsername()));


            return ResponseEntity.ok(new JwtResponse(jwt, "Bearer", userDetails.getUsername(), roles));

        } catch (AuthenticationException e) {
            logger.warn("Login failed for user '{}': {}", loginRequest.getUsername(), e.getMessage());
            // audit fail login
            auditService.logLoginFailure(loginRequest.getUsername(), e.getMessage());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Error: Invalid credentials");
        }
    }

    // logout
    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> logoutUser() {
        auditService.logLogout();
        return ResponseEntity.ok("Logout successful.");
    }
}
