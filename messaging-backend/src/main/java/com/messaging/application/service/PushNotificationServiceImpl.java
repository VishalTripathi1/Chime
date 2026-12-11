package com.messaging.application.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.AndroidConfig;
import com.messaging.domain.entity.Device;
import com.messaging.infrastructure.repository.DeviceRepository;
import com.messaging.infrastructure.repository.UserSettingsRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * PushNotificationServiceImpl - Implements Firebase Cloud Messaging (FCM) dispatch
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PushNotificationServiceImpl implements PushNotificationService {

    private final ObjectProvider<FirebaseMessaging> firebaseMessaging;
    private final DeviceRepository deviceRepository;
    private final UserSettingsRepository userSettingsRepository;

    @Override
    public void sendPushNotification(Long recipientId, String title, String body, Map<String, String> data) {
        Map<String, String> payload = withNotificationText(data, title, body);
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        dispatch(recipientId, payload);
                    } catch (Exception e) {
                        // The message is already committed; a push failure must not make
                        // its HTTP request fail and cause the sender to retry it.
                        log.error("Push dispatch failed after commit for user {}", recipientId, e);
                    }
                }
            });
        } else {
            dispatch(recipientId, payload);
        }
    }

    private void dispatch(Long recipientId, Map<String, String> payload) {
        FirebaseMessaging messaging = firebaseMessaging.getIfAvailable();
        if (messaging == null) {
            log.warn("Push delivery disabled; skipping notification for user {}", recipientId);
            return;
        }
        // The recipient's own notificationsEnabled setting decides whether a push is sent at all.
        // Checked here rather than at the two MessageServiceImpl call sites so private-chat and
        // group pushes cannot drift apart, and so nothing is spent delivering an alert the device
        // is only going to discard. The client checks its cached copy too, which covers the window
        // where a setting was changed while the phone was offline.
        boolean notificationsEnabled = userSettingsRepository.findByUserId(recipientId)
                .map(settings -> !Boolean.FALSE.equals(settings.getNotificationsEnabled()))
                .orElse(true);
        if (!notificationsEnabled) {
            log.debug("User {} has notifications disabled. Skipping push notification.", recipientId);
            return;
        }

        List<Device> activeDevices = deviceRepository.findByUserIdAndIsActiveTrue(recipientId);
        
        if (activeDevices.isEmpty()) {
            log.info("No active devices found for user ID: {}. Skipping push notification.", recipientId);
            return;
        }


        for (Device device : activeDevices) {
            String token = device.getFcmToken();
            if (token == null || token.isBlank()) {
                continue;
            }

            try {
                com.google.firebase.messaging.Message fcmMessage = com.google.firebase.messaging.Message.builder()
                        .setToken(token)
                        // Data-only notifications ensure Android invokes
                        // MessagingFirebaseService in both foreground and background, where the
                        // app creates its own channel notification and deep link consistently.
                        .setAndroidConfig(AndroidConfig.builder()
                                .setPriority(AndroidConfig.Priority.HIGH)
                                .build())
                        .putAllData(payload)
                        .build();

                // The message has already committed. Do not hold its HTTP response open
                // while Firebase delivers the notification to another service.
                var delivery = messaging.sendAsync(fcmMessage);
                String deviceId = device.getDeviceId();
                com.google.api.core.ApiFutures.addCallback(delivery, new com.google.api.core.ApiFutureCallback<String>() {
                    @Override public void onSuccess(String response) {
                        log.info("Successfully sent FCM message to Device {}, response: {}", deviceId, response);
                    }
                    @Override public void onFailure(Throwable error) {
                        log.warn("FCM delivery failed for Device {}: {}", deviceId, error.getMessage());
                    }
                }, Runnable::run);
            } catch (Exception e) {
                log.error("Failed to send FCM message to Device {}: {}", device.getDeviceId(), e.getMessage());
            }
        }
    }

    private Map<String, String> withNotificationText(Map<String, String> data, String title, String body) {
        java.util.HashMap<String, String> payload = new java.util.HashMap<>(data == null ? Map.of() : data);
        payload.put("title", title == null ? "New Message" : title);
        payload.put("body", body == null ? "" : body);
        return payload;
    }
}
