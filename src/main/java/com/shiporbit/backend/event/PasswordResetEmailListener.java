package com.shiporbit.backend.event;

import com.shiporbit.backend.logging.Flow;
import com.shiporbit.backend.logging.Mask;
import com.shiporbit.backend.notification.channel.EmailChannel;
import com.shiporbit.backend.notification.config.NotificationExecutorConfig;
import com.shiporbit.backend.notification.constants.Channel;
import com.shiporbit.backend.notification.constants.NotificationPurpose;
import com.shiporbit.backend.notification.dto.NotificationRequest;
import com.shiporbit.backend.notification.dto.NotificationResponse;
import com.shiporbit.backend.service.PasswordResetTokenService;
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

/** TECH-9: sends the PASSWORD_RESET_LINK email after the token is committed, on the notification executor. */
@Component
public class PasswordResetEmailListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordResetEmailListener.class);

    private final ObjectProvider<EmailChannel> emailChannel;   // absent when notification.email.enabled=false
    private final TaskExecutor executor;
    private final PasswordResetTokenService tokenService;
    private final String resetPasswordUrl;

    public PasswordResetEmailListener(ObjectProvider<EmailChannel> emailChannel,
                                      @Qualifier(NotificationExecutorConfig.NOTIFICATION_EXECUTOR) TaskExecutor executor,
                                      PasswordResetTokenService tokenService,
                                      @Value("${auth.reset-password-url}") String resetPasswordUrl) {
        this.emailChannel = emailChannel;
        this.executor = executor;
        this.tokenService = tokenService;
        this.resetPasswordUrl = resetPasswordUrl;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onResetRequested(PasswordResetRequestedEvent event) {
        executor.execute(() -> send(event));
    }

    void send(PasswordResetRequestedEvent event) {
        EmailChannel channel = emailChannel.getIfAvailable();
        if (channel == null) {
            LOGGER.warn("Forgot password: email disabled (notification.email.enabled=false), no reset email for user {}",
                    event.userId());
            return;
        }
        Map<String, String> vars = Map.of(
                "name", event.name(),
                "resetUrl", resetLink(event.resetToken()),
                "expiryMinutes", String.valueOf(tokenService.lifetimeMinutes()));
        try {
            NotificationResponse response = channel.send(new NotificationRequest(event.userId(), event.email(),
                    Channel.EMAIL, NotificationPurpose.PASSWORD_RESET_LINK, vars,
                    "PASSWORD_RESET_LINK:" + event.tokenId() + ":EMAIL"));
            if (response.isSuccess()) {
                Flow.step(LOGGER, "Forgot password: reset email sent to {}", Mask.email(event.email()));
            } else {
                LOGGER.warn("Forgot password: reset email to {} failed: {}", Mask.email(event.email()), response.error());
            }
        } catch (RuntimeException e) {
            LOGGER.warn("Forgot password: reset email to {} failed: {}", Mask.email(event.email()), e.getMessage());
        }
    }

    String resetLink(String rawToken) {
        return resetPasswordUrl + (resetPasswordUrl.contains("?") ? "&" : "?") + "token=" + rawToken;
    }
}
