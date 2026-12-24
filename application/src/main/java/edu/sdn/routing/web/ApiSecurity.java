package edu.sdn.routing.web;

import edu.sdn.routing.SdnProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;

@Configuration
class ApiSecurity implements WebMvcConfigurer {
    private final String token;

    ApiSecurity(SdnProperties properties, @Value("${server.address}") String address) {
        this.token = properties.token();
        if (token.isBlank() && !Set.of("127.0.0.1", "::1", "localhost").contains(address)) {
            throw new IllegalStateException("Set SDN_TOKEN when binding outside localhost");
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        if (token.isBlank()) return;
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String supplied = request.getHeader("X-SDN-Token");
                if (supplied != null && MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),
                        token.getBytes(StandardCharsets.UTF_8))) return true;
                response.setStatus(401);
                return false;
            }
        }).addPathPatterns("/api/**");
    }
}
