package com.fitfood;

import com.fitfood.auth.model.AppUser;
import com.fitfood.auth.repository.AppUserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String EMPLOYEE_WELCOME_SESSION_KEY = "EMPLOYEE_WELCOME_NAME";

    private final AppUserRepository appUserRepository;

    public SecurityConfig(AppUserRepository appUserRepository) {
        this.appUserRepository = appUserRepository;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        // VO HIEU HOA CHUC NANG GOI AN
                        .requestMatchers(
                                "/admin/meal-plans",
                                "/admin/meal-plans/**",
                                "/admin/customers/*/meal-plan",
                                "/admin/customers/*/meal-plan/**",
                                "/meal-plan",
                                "/meal-plan/**",
                                "/meal-plans",
                                "/meal-plans/**",
                                "/cart/add-meal-plan",
                                "/tai-khoan/goi-an",
                                "/tai-khoan/goi-an/**")
                        .denyAll()
                        .requestMatchers("/admin/points", "/admin/points/**")
                        .hasRole("ADMIN")
                        .requestMatchers("/admin/employees", "/admin/employees/**", "/admin/permissions")
                        .hasRole("ADMIN")
                        .requestMatchers("/admin")
                        .authenticated()
                        .requestMatchers("/admin/**")
                        .authenticated()
                        .requestMatchers(
                                "/payment/vnpay/ipn",
                                "/payment/vnpay/return")
                        .permitAll()
                        .requestMatchers(
                                "/",
                                "/menu",
                                "/combos",
                                "/lien-he",
                                "/chung-toi",
                                "/product",
                                "/product/variants",
                                "/cart",
                                "/api/shipping/calculate",
                                "/dang-nhap",
                                "/dang-ky",
                                "/quen-mat-khau",
                                "/dat-lai-mat-khau",
                                "/dat-lai-mat-khau/ma",
                                "/403",
                                "/css/**",
                                "/images/**",
                                "/js/**",
                                "/favicon.ico",
                                "/error")
                        .permitAll()
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage("/dang-nhap")
                        .loginProcessingUrl("/dang-nhap")
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .successHandler((request, response, authentication) -> {
                            boolean admin = authentication.getAuthorities().stream()
                                    .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));

                            boolean employee = authentication.getAuthorities().stream()
                                    .anyMatch(a -> a.getAuthority().equals("ROLE_EMPLOYEE"));

                            if (employee && !admin) {
                                String displayName = resolveEmployeeDisplayName(authentication.getPrincipal(), authentication.getName());
                                request.getSession().setAttribute(EMPLOYEE_WELCOME_SESSION_KEY, displayName);
                            }

                            String target = admin || employee ? "/admin" : "/";
                            if (!admin && !employee && request.getSession(false) != null) {
                                Object savedNext = request.getSession(false).getAttribute("FITFOOD_LOGIN_REDIRECT");
                                if (savedNext instanceof String nextPath && nextPath.startsWith("/") && !nextPath.startsWith("//")) {
                                    request.getSession(false).removeAttribute("FITFOOD_LOGIN_REDIRECT");
                                    target = nextPath;
                                }
                            }
                            response.sendRedirect(request.getContextPath() + target);
                        })
                        .failureHandler((request, response, failure) -> response.sendRedirect(request.getContextPath()
                                + (failure instanceof org.springframework.security.authentication.DisabledException
                                ? "/dang-nhap?locked" : "/dang-nhap?error")))
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/dang-nhap?logout")
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID")
                        .permitAll())
                .headers(headers -> headers
                        .frameOptions(frame -> frame.sameOrigin()))
                .exceptionHandling(ex -> ex
                        .accessDeniedHandler((request, response, exception) -> {
                            String apiPrefix = request.getContextPath() + "/api/";
                            if (request.getRequestURI().startsWith(apiPrefix)) {
                                response.sendError(403);
                            } else {
                                response.sendRedirect(request.getContextPath() + "/403");
                            }
                        }));

        // Giữ nguyên callback VNPAY
        http.csrf(csrf -> csrf.ignoringRequestMatchers("/payment/vnpay/ipn"));

        // Khởi tạo CSRF token trước khi render giao diện
        http.addFilterBefore(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
                if (request.getUserPrincipal() instanceof org.springframework.security.core.Authentication login
                        && !appUserRepository.findByEmailIgnoreCase(login.getName()).map(AppUser::isEnabled).orElse(false)) {
                    new org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler()
                            .logout(request, response, login);
                    response.sendRedirect(request.getContextPath() + "/dang-nhap?locked");
                    return;
                }
                chain.doFilter(request, response);
            }
        }, org.springframework.security.web.access.intercept.AuthorizationFilter.class);

        http.addFilterAfter(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    FilterChain filterChain) throws ServletException, IOException {
                CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
                if (csrfToken != null) {
                    csrfToken.getToken();
                }
                filterChain.doFilter(request, response);
            }
        }, CsrfFilter.class);

        // Tài khoản ADMIN / EMPLOYEE chỉ làm việc trong trang quản trị, không vào trang chủ bán hàng
        http.addFilterAfter(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    FilterChain filterChain) throws ServletException, IOException {
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
                    boolean isStaff = auth.getAuthorities().stream().anyMatch(a ->
                            "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_EMPLOYEE".equals(a.getAuthority()));
                    if (isStaff && ("GET".equalsIgnoreCase(request.getMethod()) || "HEAD".equalsIgnoreCase(request.getMethod()))) {
                        String ctx = request.getContextPath();
                        String path = request.getRequestURI().substring(ctx.length());
                        if (path.equals("/")
                                || path.equals("/menu")
                                || path.equals("/combos")
                                || path.equals("/product") || path.startsWith("/product/")
                                || path.equals("/cart") || path.startsWith("/cart/")
                                || path.equals("/lien-he")
                                || path.equals("/chung-toi")
                                || path.equals("/ho-tro")) {
                            response.sendRedirect(ctx + "/admin");
                            return;
                        }
                    }
                }
                filterChain.doFilter(request, response);
            }
        }, CsrfFilter.class);

        return http.build();
    }

    private String resolveEmployeeDisplayName(Object principal, String fallbackEmail) {
        if (principal instanceof AppUser appUser
                && appUser.getFullName() != null
                && !appUser.getFullName().isBlank()) {
            return appUser.getFullName().trim();
        }

        if (fallbackEmail != null && !fallbackEmail.isBlank()) {
            return appUserRepository.findByEmailIgnoreCase(fallbackEmail)
                    .map(AppUser::getFullName)
                    .filter(name -> name != null && !name.isBlank())
                    .map(String::trim)
                    .orElse(fallbackEmail);
        }

        return fallbackEmail;
    }
}
