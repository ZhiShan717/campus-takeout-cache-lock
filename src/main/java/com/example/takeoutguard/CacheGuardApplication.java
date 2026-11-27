package com.example.takeoutguard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Arrays;

@SpringBootApplication
public class CacheGuardApplication {
    public static void main(String[] args) {
        boolean lockDemo = Arrays.asList(args).contains("--demo.lock=true");
        SpringApplication application = new SpringApplication(CacheGuardApplication.class);
        if (lockDemo) {
            application.setWebApplicationType(WebApplicationType.NONE);
        }
        ConfigurableApplicationContext context = application.run(args);
        if (lockDemo) {
            context.close();
        }
    }
}
