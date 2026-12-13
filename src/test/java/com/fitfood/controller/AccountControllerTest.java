package com.fitfood.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.model.CustomerProfile;
import com.fitfood.auth.repository.AppUserRepository;
import com.fitfood.auth.repository.CustomerProfileRepository;
import com.fitfood.auth.service.PasswordChangeService;
import com.fitfood.meal.CustomerMealPlanRepository;
import com.fitfood.meal.MealPlanRepository;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

class AccountControllerTest {
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final CustomerProfileRepository profiles = mock(CustomerProfileRepository.class);
    private final AccountController controller = new AccountController(users, mock(MealPlanRepository.class),
            mock(CustomerMealPlanRepository.class), mock(JdbcTemplate.class), profiles, mock(PasswordChangeService.class));
    private final Authentication auth = mock(Authentication.class);

    @Test
    void updatesOnlyCurrentCustomerAndPreservesOtherProfileFields() {
        AppUser user = new AppUser();
        ReflectionTestUtils.setField(user, "id", 7L);
        CustomerProfile profile = new CustomerProfile();
        profile.setUserId(7L);
        profile.setBirthday(LocalDate.of(2000, 1, 1));
        when(auth.getName()).thenReturn("customer@example.com");
        when(users.findByEmailIgnoreCase("customer@example.com")).thenReturn(Optional.of(user));
        when(profiles.findById(7L)).thenReturn(Optional.of(profile));

        String result = controller.updateAccount(auth, "  Nguyễn An  ", " 0912345678 ", " Hà Nội ",
                new RedirectAttributesModelMap());

        assertEquals("redirect:/tai-khoan", result);
        assertEquals("Nguyễn An", user.getFullName());
        assertEquals("0912345678", profile.getPhone());
        assertEquals("Hà Nội", profile.getAddress());
        assertEquals(LocalDate.of(2000, 1, 1), profile.getBirthday());
        verify(profiles).save(profile);
    }

    @Test
    void rejectsInvalidPhoneWithoutSaving() {
        AppUser user = new AppUser();
        when(auth.getName()).thenReturn("customer@example.com");
        when(users.findByEmailIgnoreCase("customer@example.com")).thenReturn(Optional.of(user));
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();

        assertEquals("redirect:/tai-khoan#chinh-sua",
                controller.updateAccount(auth, "Nguyễn An", "123", "Hà Nội", redirect));
        assertNotNull(redirect.getFlashAttributes().get("accountError"));
        verify(users, never()).save(any());
        verifyNoInteractions(profiles);
    }
}
