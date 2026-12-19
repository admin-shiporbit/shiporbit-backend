package com.shiporbit.backend.event;

import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.logging.Mask;
import com.shiporbit.backend.notification.channel.EmailChannel;
import com.shiporbit.backend.notification.config.NotificationExecutorConfig;
import com.shiporbit.backend.notification.constants.Channel;
import com.shiporbit.backend.notification.constants.NotificationPurpose;
import com.shiporbit.backend.notification.dto.NotificationRequest;
import com.shiporbit.backend.notification.dto.NotificationResponse;
import com.shiporbit.backend.service.EmailVerificationTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

/**
 * Sends the EMAIL_VERIFICATION email after a registration commits (TECH-5).
 * Runs on the notification executor so a slow mail server never delays the 201 response.
 * A failed email does not undo the registration; the user can ask for a new link (resend ticket).
 */
@Component
public class RegistrationEmailListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegistrationEmailListener.class);

    private final ObjectProvider<EmailChannel> emailChannel;   // absent when notification.email.enabled=false
    private final TaskExecutor executor;
    private final EmailVerificationTokenService tokenService;
    private final String verifyEmailUrl;

    public RegistrationEmailListener(ObjectProvider<EmailChannel> emailChannel,
                                     @Qualifier(NotificationExecutorConfig.NOTIFICATION_EXECUTOR) TaskExecutor executor,
                                     EmailVerificationTokenService tokenService,
                                     @Value("${auth.verify-email-url}") String verifyEmailUrl) {
        this.emailChannel = emailChannel;
        this.executor = executor;
        this.tokenService = tokenService;
        this.verifyEmailUrl = verifyEmailUrl;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRegistered(UserRegisteredEvent event) {
        executor.execute(() -> send(event));
    }

    void send(UserRegisteredEvent event) {
        EmailChannel channel = emailChannel.getIfAvailable();
        if (channel == null) {
            LOGGER.warn("Register: email disabled (notification.email.enabled=false), no verification email for user {}",
                    event.userId());
            return;
        }
        Map<String, String> vars = Map.of(
                "name", event.name(),
                "verifyUrl", verifyLink(event.verificationToken()),
                "expiryHours", String.valueOf(tokenService.lifetimeHours()));
        try {
            NotificationResponse response = channel.send(new NotificationRequest(event.userId(), event.email(),
                    Channel.EMAIL, NotificationPurpose.EMAIL_VERIFICATION, vars,
                    "EMAIL_VERIFICATION:" + event.tokenId() + ":EMAIL"));
            if (response.isSuccess()) {
                Flow.step(LOGGER, "Register: verification email sent to {}", Mask.email(event.email()));
            } else {
                LOGGER.warn("Register: verification email to {} failed: {}", Mask.email(event.email()), response.error());
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Register: verification email to {} failed: {}", Mask.email(event.email()), e.getMessage());
        }
    }

    String verifyLink(String rawToken) {
        return verifyEmailUrl + (verifyEmailUrl.contains("?") ? "&" : "?") + "token=" + rawToken;
    }
}
