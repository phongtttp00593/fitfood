package com.fitfood.auth.service;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.PasswordResetToken;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.PasswordResetTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordResetService {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final Duration TTL = Duration.ofMinutes(15);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private final AppUserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final PasswordEncoder encoder;
    private final JavaMailSender mailSender;
    private final String mailUser;
    private final String baseUrl;

    public PasswordResetService(AppUserRepository users,
        PasswordResetTokenRepository tokens,
        PasswordEncoder encoder,
        JavaMailSender mailSender,
        @Value("${spring.mail.username:}") String mailUser,
        @Value("${fitfood.base-url:http://localhost:8081}") String baseUrl) {
        this.users = users;
        this.tokens = tokens;
        this.encoder = encoder;
        this.mailSender = mailSender;
        this.mailUser = mailUser;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    @Transactional
    public void requestReset(String emailInput) {
        String email = AccountService.normalizeEmail(emailInput);
        if (!AccountService.validEmail(email)) return;
        Optional<AppUser> found = users.findByEmailIgnoreCase(email);
        if (found.isEmpty() || !found.get().isEnabled()) return;
        AppUser user = found.get();
        Instant now = Instant.now();
        Optional<PasswordResetToken> last = tokens.findTopByUserOrderByCreatedAtDesc(user);
        if (last.isPresent() && last.get().getCreatedAt().isAfter(now.minusSeconds(60))) return;
        byte[] random = new byte[32];
        SECURE_RANDOM.nextBytes(random);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        PasswordResetToken entry = new PasswordResetToken();
        entry.setUser(user);
        entry.setTokenHash(sha256(rawToken)); // Chỉ lưu hash, không lưu token gốc
        entry.setCreatedAt(now);
        entry.setExpiresAt(now.plus(TTL));
        tokens.saveAndFlush(entry);
        String url = baseUrl + "/dat-lai-mat-khau?token=" + rawToken;
        SimpleMailMessage emailMessage = new SimpleMailMessage();
        emailMessage.setTo(user.getEmail());
        emailMessage.setFrom(mailUser);
        emailMessage.setSubject("FITFOOD - Dat lai mat khau");
        emailMessage.setText("Xin chao " + user.getFullName() + ",\n\n"
            + "Ban da yeu cau dat lai mat khau FITFOOD. Truy cap lien ket sau:\n"
            + url + "\n\nLien ket co hieu luc 15 phut va chi dung duoc mot lan. "
            + "Neu ban khong yeu cau, hay bo qua email nay.\nFITFOOD");
        try {
            mailSender.send(emailMessage);
        } catch (RuntimeException e) {
            log.error("Khong gui duoc email dat lai mat khau; kiem tra cau hinh SMTP", e);
            // Không tiết lộ tài khoản có tồn tại hay không qua UI.
        }
    }

    @Transactional
    public void requestCode(String emailInput) {
        String email = AccountService.normalizeEmail(emailInput);
        if (!AccountService.validEmail(email)) return;
        Optional<AppUser> found = users.findByEmailIgnoreCase(email);
        if (found.isEmpty() || !found.get().isEnabled()) return;
        AppUser user = found.get();
        Instant now = Instant.now();
        Optional<PasswordResetToken> last = tokens.findTopByUserOrderByCreatedAtDesc(user);
        if (last.isPresent() && last.get().getCreatedAt().isAfter(now.minusSeconds(60))) return;

        String code = String.format(Locale.ROOT, "%06d", SECURE_RANDOM.nextInt(1_000_000));
        tokens.deleteByUser(user);
        PasswordResetToken entry = new PasswordResetToken();
        entry.setUser(user);
        entry.setTokenHash(encoder.encode(code));
        entry.setCreatedAt(now);
        entry.setExpiresAt(now.plus(TTL));
        entry.setFailedAttempts(0);
        tokens.saveAndFlush(entry);

        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(user.getEmail());
        if (mailUser != null && !mailUser.isBlank()) message.setFrom(mailUser);
        message.setSubject("FITFOOD - Mã xác minh đặt lại mật khẩu");
        message.setText("Xin chào " + user.getFullName() + ",\n\nMã xác minh của bạn là: " + code
                + "\nMã có hiệu lực trong 15 phút và chỉ sử dụng một lần."
                + "\nNếu bạn không yêu cầu đặt lại mật khẩu, hãy bỏ qua email này.\n\nFITFOOD");
        try {
            mailSender.send(message);
        } catch (RuntimeException e) {
            log.error("Không gửi được mã đặt lại mật khẩu; kiểm tra cấu hình SMTP", e);
        }
    }

    @Transactional
    public boolean resetWithCode(String emailInput, String code, String password, String confirm) {
        String email = AccountService.normalizeEmail(emailInput);
        if (!AccountService.validEmail(email) || !AccountService.validPassword(password)
                || !password.equals(confirm)) return false;
        Optional<AppUser> found = users.findByEmailIgnoreCase(email);
        if (found.isEmpty() || !found.get().isEnabled()) return false;
        AppUser user = found.get();
        Optional<PasswordResetToken> latest = tokens.findTopByUserOrderByCreatedAtDesc(user);
        if (latest.isEmpty()) return false;
        PasswordResetToken entry = latest.get();
        if (entry.getUsedAt() != null || !entry.getExpiresAt().isAfter(Instant.now())
                || entry.getFailedAttempts() >= 5 || !entry.getTokenHash().startsWith("$2")) return false;
        if (code == null || !code.matches("[0-9]{6}") || !encoder.matches(code, entry.getTokenHash())) {
            entry.setFailedAttempts(entry.getFailedAttempts() + 1);
            tokens.save(entry);
            return false;
        }
        user.setPasswordHash(encoder.encode(password));
        users.save(user);
        tokens.deleteByUser(user);
        return true;
    }

    @Transactional(readOnly = true)
    public boolean isValidToken(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 200) return false;
        return tokens.findByTokenHash(sha256(raw))
                .filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(Instant.now()))
                .isPresent();
    }

    @Transactional
    public boolean resetPassword(String raw, String password, String confirm) {
        if (!AccountService.validPassword(password) || !password.equals(confirm)) return false;
        if (raw == null || raw.isBlank() || raw.length() > 200) return false;
        Optional<PasswordResetToken> found = tokens.findByTokenHash(sha256(raw));
        if (found.isEmpty()) return false;
        PasswordResetToken token = found.get();
        if (token.getUsedAt() != null || !token.getExpiresAt().isAfter(Instant.now())) return false;
        AppUser user = token.getUser();
        user.setPasswordHash(encoder.encode(password));
        users.save(user);
        // Vô hiệu toàn bộ các link đặt lại mật khẩu cũ của tài khoản này.
        tokens.deleteByUser(user);
        return true;
    }

    private static String sha256(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
