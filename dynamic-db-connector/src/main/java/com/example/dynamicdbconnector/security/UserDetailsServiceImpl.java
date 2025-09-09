// src/main/java/com/example/dynamicdbconnector/security/UserDetailsServiceImpl.java
package com.example.dynamicdbconnector.security;

import com.example.dynamicdbconnector.dto.UserResponse;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.FileCopyUtils;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class UserDetailsServiceImpl implements UserDetailsService {

    private static final Logger logger = LoggerFactory.getLogger(UserDetailsServiceImpl.class);
    private final PasswordEncoder passwordEncoder;
    private final Map<String, UserDetails> users = new HashMap<>();
    private final Properties userProperties = new Properties();
    private static final String USERS_PROPERTIES_FILENAME = "users.properties";
    private Path usersFilePath;

    @Autowired
    public UserDetailsServiceImpl(PasswordEncoder passwordEncoder) {
        this.passwordEncoder = passwordEncoder;
        this.usersFilePath = Paths.get(USERS_PROPERTIES_FILENAME).toAbsolutePath();
    }

    @PostConstruct
    public void initUsers() {
        try {
            if (!Files.exists(usersFilePath)) {
                logger.warn("External '{}' not found. Creating it from classpath resource.", USERS_PROPERTIES_FILENAME);
                try (InputStream is = new ClassPathResource(USERS_PROPERTIES_FILENAME).getInputStream()) {
                    Files.copy(is, usersFilePath);
                    logger.info("Successfully created external '{}'.", USERS_PROPERTIES_FILENAME);
                }
            }
            loadUsersFromFileAndSelfHeal(); // self-heal
        } catch (IOException e) {
            logger.error("Could not initialize or load users.properties file. No users will be available.", e);
        }
    }

    private synchronized void loadUsersFromFileAndSelfHeal() throws IOException {
        try (InputStream is = Files.newInputStream(usersFilePath)) {
            userProperties.load(is);
            users.clear();
            logger.info("Loading user definitions from external file: {}", usersFilePath);

            boolean needsSave = false; // re-save?

            for (String username : userProperties.stringPropertyNames()) {
                String value = userProperties.getProperty(username);
                String[] parts = value.split(",", 2);
                if (parts.length < 2) {
                    logger.warn("Invalid format for user '{}' in {}. Skipping.", username, USERS_PROPERTIES_FILENAME);
                    continue;
                }

                String password = parts[0].trim();
                String[] rolesArray = parts[1].trim().split(",");

                // self-heal: encode if not BCrypt
                if (!password.startsWith("$2a$")) {
                    logger.warn("Password for user '{}' is not encoded. Encoding and preparing to update file.", username);
                    String encodedPassword = passwordEncoder.encode(password);
                    // Update the property value with the new encoded password
                    userProperties.setProperty(username, encodedPassword + "," + parts[1]);
                    password = encodedPassword; // Use the new encoded password for the in-memory map
                    needsSave = true; // mark save
                }

                Set<GrantedAuthority> authorities = Arrays.stream(rolesArray)
                        .map(String::trim)
                        .map(SimpleGrantedAuthority::new)
                        .collect(Collectors.toSet());

                users.put(username, new User(username, password, authorities));
            }

            // save if changed
            if (needsSave) {
                logger.info("Saving updated user properties file with encoded passwords...");
                saveUsersToFile();
            }

            logger.info("Successfully loaded {} users.", users.size());
        }
    }


    private synchronized void saveUsersToFile() throws IOException {
        try (OutputStream os = Files.newOutputStream(usersFilePath)) {
            userProperties.store(os, "User definitions for Dynamic DB Connector");
            logger.info("Successfully saved user properties to file: {}", usersFilePath);
        }
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        UserDetails user = users.get(username);
        if (user == null) {
            throw new UsernameNotFoundException("User not found with username: " + username);
        }
        return new User(user.getUsername(), user.getPassword(), user.getAuthorities());
    }

    public List<UserResponse> getAllUsers() {
        return users.values().stream()
                .map(userDetails -> {
                    List<String> roles = userDetails.getAuthorities().stream()
                            .map(GrantedAuthority::getAuthority)
                            .collect(Collectors.toList());
                    return new UserResponse(userDetails.getUsername(), roles);
                })
                .collect(Collectors.toList());
    }

    public synchronized void addUser(String username, String password, List<String> roles) throws IOException {
        if (users.containsKey(username)) {
            throw new IllegalArgumentException("User '" + username + "' already exists.");
        }

        String encodedPassword = passwordEncoder.encode(password);
        String rolesString = String.join(",", roles);
        String propertyValue = encodedPassword + "," + rolesString;

        userProperties.setProperty(username, propertyValue);
        saveUsersToFile();
    // update in-memory
        users.put(username, new User(username, encodedPassword, Arrays.stream(rolesString.split(",")).map(SimpleGrantedAuthority::new).collect(Collectors.toSet())));
        logger.info("Added new user '{}' with roles {}", username, roles);
    }

    public synchronized void deleteUser(String username) throws IOException {
        if (!users.containsKey(username)) {
            throw new IllegalArgumentException("User '" + username + "' not found.");
        }
        userProperties.remove(username);
        saveUsersToFile();
    users.remove(username); // remove in-memory
        logger.info("Deleted user '{}'", username);
    }
}
