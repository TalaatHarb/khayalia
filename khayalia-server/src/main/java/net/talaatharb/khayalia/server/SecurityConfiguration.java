package net.talaatharb.khayalia.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.dto.ApiDtos.ApiError;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Bearer-token security matching expanse-design's local/remote model.
 * Loopback local mode uses a per-user random token provisioned automatically by the desktop launcher.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    static final String[] PUBLIC_PATHS = {
            "/actuator/health", "/actuator/health/**", "/actuator/info",
            "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**"
    };

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ObjectMapper mapper,
            @Value("${khayalia.api-token:${KHAYALIA_API_TOKEN:}}") String token,
            @Value("${khayalia.read-token:${KHAYALIA_READ_TOKEN:}}") String readToken) throws Exception {
        validateToken(token);
        if (!readToken.isEmpty()) {
            validateToken(readToken);
            if (token.equals(readToken)) {
                throw new IllegalArgumentException("Read-only and owner tokens must be different");
            }
        }
        AuthenticationEntryPoint unauthorized = (req, res, e) ->
                error(res, mapper, 401, "UNAUTHORIZED", "A valid bearer token is required");
        http.csrf(csrf -> csrf.disable())
                .cors(cors -> cors.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, PUBLIC_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/**").authenticated()
                        .requestMatchers("/api/v1/**").hasAuthority("WRITE")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((req, res, e) -> error(res, mapper, 403, "FORBIDDEN",
                                "This caller cannot perform this operation")))
                .addFilterBefore(new TokenFilter(token, readToken), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new AuditFilter(), SecurityContextHolderFilter.class);
        return http.build();
    }

    private static void validateToken(String token) {
        if (token == null || token.length() < 32 || !token.matches("[A-Za-z0-9._~-]+")) {
            throw new IllegalArgumentException(
                    "Set KHAYALIA_API_TOKEN to at least 32 URL-safe characters");
        }
    }

    private static void error(HttpServletResponse response, ObjectMapper mapper, int status,
                              String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), new ApiError(code, message, null));
    }

    private static final class TokenFilter extends OncePerRequestFilter {
        private final byte[] owner;
        private final byte[] reader;

        private TokenFilter(String owner, String reader) {
            this.owner = ("Bearer " + owner).getBytes(StandardCharsets.UTF_8);
            this.reader = (reader == null || reader.isEmpty()) ? null : ("Bearer " + reader).getBytes(StandardCharsets.UTF_8);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain chain) throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            if (header != null) {
                byte[] candidate = header.getBytes(StandardCharsets.UTF_8);
                boolean write = MessageDigest.isEqual(owner, candidate);
                boolean read = reader != null && MessageDigest.isEqual(reader, candidate);
                if (write || read) {
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(write ? "owner" : "reader", null,
                                    List.of(new SimpleGrantedAuthority(write ? "WRITE" : "READ"))));
                }
            }
            chain.doFilter(request, response);
        }
    }

    @Slf4j
    private static final class AuditFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain chain) throws ServletException, IOException {
            try {
                chain.doFilter(request, response);
            } finally {
                if (!"GET".equals(request.getMethod())) {
                    var caller = SecurityContextHolder.getContext().getAuthentication();
                    log.info("caller={} method={} path={} status={}",
                            caller == null || caller instanceof AnonymousAuthenticationToken
                                    || !caller.isAuthenticated() ? "unauthenticated" : caller.getName(),
                            request.getMethod(), request.getRequestURI(), response.getStatus());
                }
            }
        }
    }
}
