package com.fitfood.auth.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.PasswordResetToken;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.PasswordResetTokenRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class PasswordResetCodeTest {
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final JavaMailSender mail = mock(JavaMailSender.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final PasswordResetService service = new PasswordResetService(users, tokens, encoder, mail, "sender@example.com", "http://localhost");
    private final AppUser user = new AppUser();

    @BeforeEach
    void setup() {
        user.setEmail("customer@example.com");
        user.setFullName("Khách hàng");
        user.setPasswordHash(encoder.encode("old-password"));
        when(users.findByEmailIgnoreCase("customer@example.com")).thenReturn(Optional.of(user));
    }

    @Test
    void sendsCodeAndResetsPasswordOnce() {
        when(tokens.findTopByUserOrderByCreatedAtDesc(user)).thenReturn(Optional.empty());
        service.requestCode("customer@example.com");
        ArgumentCaptor<PasswordResetToken> tokenCaptor = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokens).saveAndFlush(tokenCaptor.capture());
        PasswordResetToken token = tokenCaptor.getValue();
        ArgumentCaptor<SimpleMailMessage> messageCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(messageCaptor.capture());
        var match = Pattern.compile("\\b[0-9]{6}\\b").matcher(messageCaptor.getValue().getText());
        assertTrue(match.find());
        String code = match.group();
        assertTrue(encoder.matches(code, token.getTokenHash()));
        when(tokens.findTopByUserOrderByCreatedAtDesc(user)).thenReturn(Optional.of(token));
        assertTrue(service.resetWithCode("customer@example.com", code, "new-password", "new-password"));
        assertTrue(encoder.matches("new-password", user.getPasswordHash()));
        verify(tokens, times(2)).deleteByUser(user);
    }

    @Test
    void locksAfterFiveWrongCodesAndRejectsExpiredCode() {
        PasswordResetToken token = new PasswordResetToken();
        token.setTokenHash(encoder.encode("123456"));
        token.setExpiresAt(Instant.now().plusSeconds(60));
        when(tokens.findTopByUserOrderByCreatedAtDesc(user)).thenReturn(Optional.of(token));
        for (int i = 0; i < 5; i++) {
            assertFalse(service.resetWithCode("customer@example.com", "000000", "new-password", "new-password"));
        }
        assertEquals(5, token.getFailedAttempts());
        assertFalse(service.resetWithCode("customer@example.com", "123456", "new-password", "new-password"));
        token.setFailedAttempts(0);
        token.setExpiresAt(Instant.now().minusSeconds(1));
        assertFalse(service.resetWithCode("customer@example.com", "123456", "new-password", "new-password"));
        verify(users, never()).save(any());
    }

    @Test
    void limitsResendingForOneMinute() {
        PasswordResetToken token = new PasswordResetToken();
        token.setCreatedAt(Instant.now());
        when(tokens.findTopByUserOrderByCreatedAtDesc(user)).thenReturn(Optional.of(token));
        service.requestCode("customer@example.com");
        verifyNoInteractions(mail);
        verify(tokens, never()).saveAndFlush(any());
    }
}
