package com.messaging.config;

import com.google.firebase.messaging.FirebaseMessaging;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class FirebaseConfigTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(FirebaseConfig.class);

    @Test
    void explicitDisableAllowsStartupWithoutCredentials() {
        runner.withPropertyValues("firebase.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(FirebaseMessaging.class);
        });
    }

    @Test
    void invalidCredentialsFailStartupInsteadOfPretendingToSend() {
        runner.withPropertyValues("firebase.service-account-json=invalid-json").run(context ->
                assertThat(context).hasFailed());
    }
}
