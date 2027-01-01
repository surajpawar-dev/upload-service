package com.suraj.groundly.upload;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class GroundlyUploadServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(GroundlyUploadServiceApplication.class, args);
    }
}
