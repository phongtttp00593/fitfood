package com.fitfood.auth.repository;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.PasswordResetToken;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {
    Optional<PasswordResetToken> findByTokenHash(String tokenHash);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PasswordResetToken> findTopByUserOrderByCreatedAtDesc(AppUser user);
    void deleteByUser(AppUser user);
}
