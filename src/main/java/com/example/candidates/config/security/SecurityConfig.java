package com.example.candidates.config.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Stateless RBAC configuration using HTTP Basic for local evaluation.
 * Routes 401/403 failures into {@code GlobalExceptionHandler} via {@link HandlerExceptionResolver}
 * so every error response shares one single formatting and logging pipeline.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final HandlerExceptionResolver exceptionResolver;

    public SecurityConfig(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.exceptionResolver = exceptionResolver;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/actuator/health",
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/v3/api-docs/**",
                                "/error"
                        ).permitAll()
                        .requestMatchers("/api/v1/**").authenticated()
                        .anyRequest().authenticated()
                )
                .httpBasic(Customizer.withDefaults())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, authEx) ->
                                exceptionResolver.resolveException(req, res, null, authEx))
                        .accessDeniedHandler((req, res, deniedEx) ->
                                exceptionResolver.resolveException(req, res, null, deniedEx))
                )
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(
            PasswordEncoder encoder,
            @Value("${app.security.admin.password}") String adminPassword,
            @Value("${app.security.hr.password}") String hrPassword,
            @Value("${app.security.recruiter.password}") String recruiterPassword,
            @Value("${app.security.interviewer.password}") String interviewerPassword
    ) {
        UserDetails admin = User.builder()
                .username("admin")
                .password(encoder.encode(adminPassword))
                .roles("ADMIN")
                .build();
        UserDetails hr = User.builder()
                .username("hr")
                .password(encoder.encode(hrPassword))
                .roles("HR")
                .build();
        UserDetails recruiter = User.builder()
                .username("recruiter")
                .password(encoder.encode(recruiterPassword))
                .roles("RECRUITER")
                .build();
        UserDetails interviewer = User.builder()
                .username("interviewer")
                .password(encoder.encode(interviewerPassword))
                .roles("INTERVIEWER")
                .build();
        return new InMemoryUserDetailsManager(admin, hr, recruiter, interviewer);
    }
}
