package pl.diabetes.calculator;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DiabetesCalculatorApplication {

    public static void main(String[] args) {
        SpringApplication.run(DiabetesCalculatorApplication.class, args);
    }

}
