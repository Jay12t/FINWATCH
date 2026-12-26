package com.finwatch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FinwatchApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinwatchApplication.class, args);
    }
}
