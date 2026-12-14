package com.fitfood.controller;

import java.time.LocalDate;
import java.util.Optional;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RewardReportMvcTest {
    private final RewardReportService reports = mock(RewardReportService.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        var user = User.withUsername("member@example.com")
                .password("unused")
                .roles("USER")
                .build();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                user, null, user.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(authentication);
        var repository = mock(AppUserRepository.class);
        var member = mock(AppUser.class);
        when(member.getId()).thenReturn(41L);
        when(member.isEnabled()).thenReturn(true);
        when(repository.findByEmailIgnoreCase(user.getUsername())).thenReturn(Optional.of(member));
        mvc = MockMvcBuilders.standaloneSetup(new RewardReportController(repository, reports))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void opensWithNoParameters() throws Exception {
        mvc.perform(get(RewardReportController.PERSONAL))
                .andExpect(status().isOk())
                .andExpect(view().name("reward-report"));
        verify(reports).report(41L, RewardFilter.all());
    }

    @Test
    void emptyOptionalFieldsDoNotRestrictReport() throws Exception {
        mvc.perform(get(RewardReportController.PERSONAL)
                        .param("kind", "")
                        .param("direction", "")
                        .param("orderId", "")
                        .param("from", "")
                        .param("to", "")
                        .param("oldest", "false"))
                .andExpect(status().isOk());
        verify(reports).report(41L, RewardFilter.all());
    }

    @Test
    void acceptsIsoDatesAndIgnoresUserIdParameter() throws Exception {
        mvc.perform(get(RewardReportController.PERSONAL)
                        .param("userId", "52")
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-31")
                        .param("direction", "OUT")
                        .param("kind", "REDEEM")
                        .param("page", "2"))
                .andExpect(status().isOk());
        verify(reports).report(41L, new RewardFilter(
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31),
                RewardFilter.Kind.REDEEM,
                null,
                RewardFilter.Direction.OUT,
                false,
                2));
    }
}
