package com.smartstore.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

/**
 * Session-based authentication for the same-origin dashboards.
 *
 * Identity comes only from the session set at login, never from request bodies or
 * paths. CSRF protection uses a readable XSRF-TOKEN cookie that the pages echo in
 * an X-XSRF-TOKEN header (static/js/api.js). There is no CORS configuration: the
 * API is only meant to be called by the pages it serves.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, SecurityContextRepository contexts) throws Exception {
        http
            .securityContext(sc -> sc.securityContextRepository(contexts))
            .csrf(csrf -> csrf
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()))
            .addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class)
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .authorizeHttpRequests(auth -> auth
                // Pages and assets; the pages themselves call the API and get 401/403 as appropriate.
                .requestMatchers(HttpMethod.GET, "/", "/*.html", "/js/**", "/favicon.ico").permitAll()
                .requestMatchers("/error").permitAll()

                // Accounts
                .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/signup", "/api/auth/signup/customer").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/init-admin").permitAll()   // refuses once an admin exists
                .requestMatchers(HttpMethod.POST, "/api/auth/signup-staff").hasRole("ADMIN")
                .requestMatchers("/api/auth/**").authenticated()

                // Orders: customers place and read their own (checked in OrderController)
                .requestMatchers(HttpMethod.POST, "/api/orders").hasRole("CUSTOMER")
                .requestMatchers(HttpMethod.GET, "/api/orders/customer/**").authenticated()
                .requestMatchers("/api/orders/**").hasAnyRole("ADMIN", "STAFF")

                // Products: anyone signed in can browse; staff can restock; admin manages the catalogue
                .requestMatchers("/api/products/analytics/**", "/api/products/reorder-required").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/products/**").authenticated()
                .requestMatchers(HttpMethod.PATCH, "/api/products/*/stock").hasAnyRole("ADMIN", "STAFF")
                .requestMatchers("/api/products/**").hasRole("ADMIN")

                .requestMatchers("/api/recommend/**").authenticated()
                .requestMatchers("/api/production/**", "/api/alerts/**").hasAnyRole("ADMIN", "STAFF")
                .requestMatchers(HttpMethod.GET, "/api/suppliers/**").hasAnyRole("ADMIN", "STAFF")
                .requestMatchers("/api/suppliers/**", "/api/reports/**", "/api/export/**").hasRole("ADMIN")

                .anyRequest().denyAll());
        return http.build();
    }
}
