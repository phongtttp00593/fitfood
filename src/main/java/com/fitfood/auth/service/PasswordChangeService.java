package com.fitfood.auth.service;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.PasswordResetTokenRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordChangeService {
    private final AppUserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final PasswordEncoder encoder;

    public PasswordChangeService(AppUserRepository users, PasswordResetTokenRepository tokens, PasswordEncoder encoder) {
        this.users = users;
        this.tokens = tokens;
        this.encoder = encoder;
    }

    @Transactional
    public void changePassword(String email, String currentPassword, String newPassword, String confirmation) {
        AppUser user = users.findByEmailIgnoreCase(email).orElseThrow();
        if (currentPassword == null || !encoder.matches(currentPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Mật khẩu hiện tại không đúng.");
        }
        if (!AccountService.validPassword(newPassword)) {
            throw new IllegalArgumentException("Mật khẩu mới phải có từ 8 đến 64 ký tự và không quá 72 byte UTF-8.");
        }
        if (!newPassword.equals(confirmation)) {
            throw new IllegalArgumentException("Mật khẩu xác nhận không khớp.");
        }
        if (encoder.matches(newPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Mật khẩu mới phải khác mật khẩu hiện tại.");
        }
        user.setPasswordHash(encoder.encode(newPassword));
        users.save(user);
        tokens.deleteByUser(user);
    }
}
