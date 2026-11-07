package com.mockwallet.infrastructure.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.config.Customizer;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.REPLAYED_HEADER;

@Configuration
@EnableMethodSecurity // enables @PreAuthorize on controllers/services
public class SecurityConfig {

    /**
     * BCrypt cost. Measured on the dev machine: 10 = ~53 ms, 12 = ~215 ms per hash.
     * Default 10 (OWASP minimum) keeps load tests meaningful; raise via BCRYPT_STRENGTH.
     */
    /** Anonymous POST endpoints (no user yet, or the token being presented is the credential). */
    public static final String[] PUBLIC_POST_ENDPOINTS = {
            "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout"};

    @Bean
    public PasswordEncoder passwordEncoder(@Value("${security.bcrypt.strength:10}") int strength) {
        return new BCryptPasswordEncoder(strength);
    }

    /**
     * Bearer tokens, no cookies: allowCredentials(false). Browsers only; curl/Postman ignore CORS,
     * so this is not an authentication layer.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(properties.origins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", IDEMPOTENCY_HEADER));
        config.setExposedHeaders(List.of("Retry-After", REPLAYED_HEADER));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwtService,
                                                   JsonSecurityErrorHandler errorHandler,
                                                   @Value("${springdoc.api-docs.enabled:false}") boolean openApiEnabled)
            throws Exception {
        http
                // CSRF abuses credentials the BROWSER attaches automatically (cookies). We use no
                // cookies or sessions; the token travels in the Authorization header, which a
                // cross-site page cannot make the browser add. So CSRF protection is unnecessary.
                .cors(Customizer.withDefaults())   // uses the corsConfigurationSource bean; preflights handled before auth
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.POST, PUBLIC_POST_ENDPOINTS).permitAll()
                            .requestMatchers("/error").permitAll()
                            // Container probes: status only (show-details: never); no other actuator endpoint exists.
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
                                    "/actuator/health/readiness").permitAll();
                    if (openApiEnabled) {
                        // Dev profile only: the spec and Swagger UI. Off (and not even routed) in production.
                        auth.requestMatchers(HttpMethod.GET, "/v3/api-docs", "/v3/api-docs/**",
                                "/swagger-ui.html", "/swagger-ui/**").permitAll();
                    }
                    // Layer 1 of 3 for admin APIs (by URL). Layers 2 and 3: @PreAuthorize(AdminAccess.EXPRESSION)
                    auth.requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                            // Same 3 layers for merchant APIs (MerchantOnly.EXPRESSION re-checks the DB)
                            .requestMatchers("/api/v1/merchant/**").hasRole("MERCHANT")
                            .anyRequest().authenticated();
                })
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(errorHandler)
                        .accessDeniedHandler(errorHandler))
                .addFilterBefore(new JwtAuthenticationFilter(jwtService), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
