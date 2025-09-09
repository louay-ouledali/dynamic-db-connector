// app
package com.example.dynamicdbconnector;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.cache.annotation.EnableCaching;

/** app entry */
@SpringBootApplication
@EnableScheduling // enables @Scheduled
@EnableCaching // cache
public class DynamicDbConnectorApplication {

    public static void main(String[] args) {
        SpringApplication.run(DynamicDbConnectorApplication.class, args);
    }

}
