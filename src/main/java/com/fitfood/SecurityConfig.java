
package com.fitfood;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http)
            throws Exception {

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
                                "/product",
                                "/cart",
                                "/api/shipping/calculate",
                                "/dang-nhap",
                                "/dang-ky",
                                "/quen-mat-khau",
                                "/dat-lai-mat-khau",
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

                            boolean admin = authentication
                                    .getAuthorities()
                                    .stream()
                                    .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));

                            boolean employee = authentication.getAuthorities().stream()
                                    .anyMatch(a -> a.getAuthority().equals("ROLE_EMPLOYEE"));
                            response.sendRedirect(request.getContextPath()
                                    + (admin || employee ? "/admin" : "/"));

                        })

                        .failureUrl("/dang-nhap?error")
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

                                response.sendRedirect(
                                        request.getContextPath() + "/403");

                            }

                        }));

        // Giữ nguyên callback VNPAY
        http.csrf(csrf -> csrf.ignoringRequestMatchers("/payment/vnpay/ipn"));

        // Khởi tạo CSRF token trước khi render giao diện
        http.addFilterAfter(
                new org.springframework.web.filter.OncePerRequestFilter() {

                    @Override
                    protected void doFilterInternal(
                            jakarta.servlet.http.HttpServletRequest request,
                            jakarta.servlet.http.HttpServletResponse response,
                            jakarta.servlet.FilterChain filterChain)
                            throws jakarta.servlet.ServletException,
                            java.io.IOException {

                        org.springframework.security.web.csrf.CsrfToken csrfToken = (org.springframework.security.web.csrf.CsrfToken) request
                                .getAttribute(
                                        org.springframework.security.web.csrf.CsrfToken.class.getName());

                        if (csrfToken != null) {
                            csrfToken.getToken();
                        }

                        filterChain.doFilter(request, response);
                    }

                },
                org.springframework.security.web.csrf.CsrfFilter.class);

        return http.build();
    }
}
