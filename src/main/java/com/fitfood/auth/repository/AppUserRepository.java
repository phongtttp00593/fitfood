package com.fitfood.auth.repository;

import com.fitfood.auth.model.AppUser;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {
    Optional<AppUser> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
    java.util.List<AppUser> findByRoleOrderByCreatedAtDesc(com.fitfood.auth.model.UserRole role);
    java.util.List<AppUser> findByRoleAndEnabledTrueOrderByCreatedAtDesc(com.fitfood.auth.model.UserRole role);
}
