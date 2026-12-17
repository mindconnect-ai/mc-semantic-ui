package ai.mindconnect.sui.demo.statefulspring;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Stateful views under Spring Boot; every piece of wiring is in {@link StatefulViewConfiguration}. See README.md. */
@SpringBootApplication
public class StatefulSpringDemoApplication {

    public static void main(String[] args) {
        SpringApplication.run(StatefulSpringDemoApplication.class, args);
    }
}
