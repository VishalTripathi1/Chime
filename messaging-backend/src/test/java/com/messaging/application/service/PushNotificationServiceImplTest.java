package com.messaging.application.service;

import com.google.firebase.messaging.FirebaseMessaging;
import com.messaging.infrastructure.repository.DeviceRepository;
import com.messaging.infrastructure.repository.UserSettingsRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Map;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class PushNotificationServiceImplTest {
    @AfterEach
    void cleanup() {
        TransactionSynchronizationManager.clear();
    }

    @Test
    void doesNotDispatchBeforeCommitOrAfterRollback() {
        ObjectProvider<FirebaseMessaging> provider = mock(ObjectProvider.class);
        var service = new PushNotificationServiceImpl(provider, mock(DeviceRepository.class), mock(UserSettingsRepository.class));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        service.sendPushNotification(1L, "title", "body", Map.of("chatId", "2"));
        verifyNoInteractions(provider);
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }
        verifyNoInteractions(provider);
    }

    @Test
    void dispatchesAfterCommitAndDoesNotFailCommittedMessageOnPushFailure() {
        ObjectProvider<FirebaseMessaging> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenThrow(new IllegalStateException("unavailable"));
        var service = new PushNotificationServiceImpl(provider, mock(DeviceRepository.class), mock(UserSettingsRepository.class));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        service.sendPushNotification(1L, null, null, null);
        verifyNoInteractions(provider);
        assertDoesNotThrow(() -> TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit());
        verify(provider).getIfAvailable();
    }

    @Test
    void committedPushUsesConfiguredFirebaseAndSkipsBlankTokens() throws Exception {
        ObjectProvider<FirebaseMessaging> provider = mock(ObjectProvider.class);
        FirebaseMessaging messaging = mock(FirebaseMessaging.class);
        DeviceRepository devices = mock(DeviceRepository.class);
        UserSettingsRepository settings = mock(UserSettingsRepository.class);
        when(provider.getIfAvailable()).thenReturn(messaging);
        when(devices.findByUserIdAndIsActiveTrue(1L)).thenReturn(java.util.List.of(
                com.messaging.domain.entity.Device.builder().deviceId("phone").fcmToken("token").build(),
                com.messaging.domain.entity.Device.builder().deviceId("empty").fcmToken(" ").build()));
        var delivery = com.google.api.core.SettableApiFuture.<String>create();
        when(messaging.sendAsync(any(com.google.firebase.messaging.Message.class))).thenReturn(delivery);
        var service = new PushNotificationServiceImpl(provider, devices, settings);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        service.sendPushNotification(1L, "title", "body", Map.of("chatId", "2"));
        verifyNoInteractions(messaging, devices, settings);
        TransactionSynchronizationManager.getSynchronizations().get(0).afterCommit();
        verify(messaging, times(1)).sendAsync(any(com.google.firebase.messaging.Message.class));
        verify(messaging, never()).send(any(com.google.firebase.messaging.Message.class));
        assertFalse(delivery.isDone(), "HTTP completion must not wait for push delivery");
        assertDoesNotThrow(() -> delivery.setException(new IllegalStateException("late delivery failure")));
    }

    @Test
    void explicitlyDisabledPushDoesNotQueryRecipients() {
        ObjectProvider<FirebaseMessaging> provider = mock(ObjectProvider.class);
        DeviceRepository devices = mock(DeviceRepository.class);
        UserSettingsRepository settings = mock(UserSettingsRepository.class);
        new PushNotificationServiceImpl(provider, devices, settings).sendPushNotification(1L, "title", "body", Map.of());
        verifyNoInteractions(devices, settings);
    }
}
