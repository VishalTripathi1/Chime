package com.messaging.application.service;
public interface RecoveryMailer {
    boolean enabled();
    void sendCode(String email, String code) throws Exception;
}
