package com.garbigo.messenger;

import com.garbigo.messenger.settings.RuntimeSettingsBootListener;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableAsync;

import io.github.cdimascio.dotenv.Dotenv;


@SpringBootApplication
@EnableFeignClients
@EnableAsync
public class GarbigoMessengerServiceApplication {

	public static void main(String[] args) {
		Dotenv dotenv = Dotenv.configure()
                .ignoreIfMissing()
                .load();

        dotenv.entries().forEach(entry ->
                System.setProperty(entry.getKey(), entry.getValue()));
		SpringApplication application = new SpringApplication(GarbigoMessengerServiceApplication.class);
		// Puts the settings saved from the admin screens in front of .env before any bean is built.
		application.addListeners(new RuntimeSettingsBootListener());
		application.run(args);
		System.out.println("Garbigo Messenger Service started successfully!");
	}

}
