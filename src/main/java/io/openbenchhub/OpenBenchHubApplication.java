package io.openbenchhub;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class OpenBenchHubApplication {
    public static void main(String[] args) {
        SpringApplication.run(OpenBenchHubApplication.class, args);
    }
}
