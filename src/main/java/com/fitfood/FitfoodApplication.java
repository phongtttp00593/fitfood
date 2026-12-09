package com.fitfood;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FitfoodApplication {

	public static void main(String[] args) {
		SpringApplication.run(FitfoodApplication.class, args);
	}

}
