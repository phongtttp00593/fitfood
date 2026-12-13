package com.fitfood.auth.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.PasswordResetTokenRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class PasswordChangeServiceTest {
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final PasswordChangeService service = new PasswordChangeService(users, tokens, encoder);
    private final AppUser user = new AppUser();

    @BeforeEach
    void setUp() {
        user.setPasswordHash(encoder.encode("old-password"));
        when(users.findByEmailIgnoreCase("user@example.com")).thenReturn(Optional.of(user));
    }

    @Test
    void updatesHashAndInvalidatesResetLinks() {
        service.changePassword("user@example.com", "old-password", "new-password", "new-password");
        assertTrue(encoder.matches("new-password", user.getPasswordHash()));
        assertFalse(encoder.matches("old-password", user.getPasswordHash()));
        verify(users).save(user);
        verify(tokens).deleteByUser(user);
    }

    @Test
    void rejectsIncorrectCurrentPasswordWithoutUpdating() {
        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("user@example.com", "wrong", "new-password", "new-password"));
        verify(users, never()).save(any());
        verifyNoInteractions(tokens);
        assertTrue(encoder.matches("old-password", user.getPasswordHash()));
    }

    @Test
    void rejectsInvalidOrUnconfirmedNewPassword() {
        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("user@example.com", "old-password", "short", "short"));
        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("user@example.com", "old-password", "new-password", "different"));
        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("user@example.com", "old-password", "old-password", "old-password"));
        verify(users, never()).save(any());
        verifyNoInteractions(tokens);
    }

    @Test
    void bootstrapDoesNotOverwriteExistingAdminPassword() throws Exception {
        when(users.findByEmailIgnoreCase("admin@fitfood.local")).thenReturn(Optional.of(user));
        String previousHash = user.getPasswordHash();
        new AdminBootstrap().createOrUpdateAdmin(users, encoder).run();
        assertEquals(previousHash, user.getPasswordHash());
    }
}
