package com.example.candidates.config.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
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
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.multipart.MultipartResolver;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Stateless RBAC configuration using JWT Bearer tokens.
 * Configured credentials are verified with BCrypt ONLY once at {@code POST /api/v1/auth/token};
 * all API calls validate the signed HS256 JWT in microseconds without sessions or per-request BCrypt.
 * 401/403 failures route into {@code GlobalExceptionHandler} via {@link HandlerExceptionResolver}.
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
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            PhotoSecurityValidator photoValidator
    ) throws Exception {
        MultipartResolver multipartResolver = new StandardServletMultipartResolver();
        PhotoUploadSecurityFilter photoUploadSecurityFilter = new PhotoUploadSecurityFilter(
                photoValidator, multipartResolver, exceptionResolver
        );

        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/token").permitAll()
                        .requestMatchers(
                                HttpMethod.GET,
                                "/",
                                "/index.html",
                                "/styles.css",
                                "/app.js",
                                "/favicon.ico",
                                "/candidates/list",
                                "/candidates/*/details"
                        ).permitAll()
                        .requestMatchers(
                                "/actuator/health",
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/v3/api-docs/**",
                                "/error"
                        ).permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/candidates/*/photo").hasAnyRole("HR", "ADMIN", "RECRUITER")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/candidates/*/photo").hasAnyRole("HR", "ADMIN", "RECRUITER")
                        .requestMatchers("/api/v1/**").authenticated()
                        .requestMatchers("/actuator/**").authenticated()
                        // Allow unknown non-API paths to reach Spring MVC so they return 404 instead of 401.
                        .anyRequest().permitAll()
                )
                .addFilterAfter(photoUploadSecurityFilter, AuthorizationFilter.class)
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint((req, res, authEx) ->
                                exceptionResolver.resolveException(req, res, null, authEx))
                        .accessDeniedHandler((req, res, deniedEx) ->
                                exceptionResolver.resolveException(req, res, null, deniedEx))
                )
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
    public AuthenticationManager authenticationManager(
            UserDetailsService userDetailsService,
            PasswordEncoder passwordEncoder
    ) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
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
