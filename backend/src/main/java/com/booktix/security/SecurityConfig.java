package com.booktix.security;

import com.booktix.identity.ApiError;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;

@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new DelegatingPasswordEncoder("argon2id", java.util.Map.of(
            "argon2id", new Argon2PasswordEncoder(16, 32, 1, 19456, 2),
            "bcrypt", new BCryptPasswordEncoder()));
    }

    @Bean
    AuthenticationManager authenticationManager(
        AccountUserDetailsService userDetailsService,
        PasswordEncoder passwordEncoder
    ) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(
        HttpSecurity http,
        ActiveSessionFilter activeSessionFilter,
        MaintenanceModeFilter maintenanceModeFilter,
        ObjectMapper objectMapper,
        CsrfTokenRepository csrfTokenRepository
    ) throws Exception {
        http
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfTokenRepository)
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                .sessionFixation(fixation -> fixation.changeSessionId()))
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers(
                    "/api/v1/auth/csrf",
                    "/api/v1/auth/branch-invitations/accept",
                    "/api/v1/showtimes", "/api/v1/showtimes/*/seats",
                    "/api/v1/auth/register", "/api/v1/auth/email/request", "/api/v1/auth/email/complete",
                    "/api/v1/auth/login", "/api/v1/auth/staff/login",
                    "/api/v1/auth/totp/verify",
                    "/api/v1/auth/recovery/verify",
                    "/api/v1/service-status"
                ).permitAll()
                .requestMatchers("/api/v1/auth/me", "/api/v1/auth/logout").authenticated()
                .requestMatchers("/api/v1/movies", "/api/v1/movies/**").permitAll()
                .requestMatchers("/api/v1/admin/movies/**").hasRole("SUPER_ADMIN")
                .requestMatchers("/api/v1/holds/**", "/api/v1/showtimes/*/holds").hasRole("CUSTOMER")
                .requestMatchers("/api/v1/account/**").hasRole("CUSTOMER")
                .requestMatchers("/api/v1/admin/**")
                    .hasAnyRole("BRANCH_ADMIN", "SUPER_ADMIN")
                .anyRequest().denyAll())
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint((request, response, exception) -> {
                    response.setStatus(HttpStatus.UNAUTHORIZED.value());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    objectMapper.writeValue(response.getOutputStream(),
                        new ApiError(false, "Authentication is required", List.of()));
                })
                .accessDeniedHandler((request, response, exception) -> {
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    objectMapper.writeValue(response.getOutputStream(),
                        new ApiError(false, "You are not authorized to perform this action", List.of()));
                }))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .addFilterAfter(activeSessionFilter, SecurityContextHolderFilter.class)
            .addFilterAfter(maintenanceModeFilter, ActiveSessionFilter.class);

        return http.build();
    }
}
