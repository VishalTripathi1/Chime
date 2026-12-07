package com.messaging.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Configuration
public class FirebaseConfig {
    @Bean
    @ConditionalOnProperty(name = "firebase.enabled", havingValue = "true", matchIfMissing = true)
    public FirebaseMessaging firebaseMessaging(
            @Value("${firebase.service-account-json:}") String serviceAccountJson) throws IOException {
        FirebaseApp app;
        try {
            app = FirebaseApp.getInstance();
        } catch (IllegalStateException notInitialized) {
            GoogleCredentials credentials;
            if (serviceAccountJson.isBlank()) {
                // Supports GOOGLE_APPLICATION_CREDENTIALS and workload-provided credentials.
                credentials = GoogleCredentials.getApplicationDefault();
            } else {
                try (var input = new ByteArrayInputStream(serviceAccountJson.getBytes(StandardCharsets.UTF_8))) {
                    credentials = GoogleCredentials.fromStream(input);
                }
            }
            app = FirebaseApp.initializeApp(FirebaseOptions.builder().setCredentials(credentials).build());
        }
        return FirebaseMessaging.getInstance(app);
    }
}
