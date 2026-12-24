package edu.sdn.routing;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.time.Duration;

@Validated
@ConfigurationProperties("sdn")
public record SdnProperties(@NotNull URI onosUrl, @NotBlank String username, @NotBlank String password,
                            String token, @Min(500) long refreshMs,
                            @NotNull Duration requestTimeout, @NotNull Duration confirmationTimeout) {
    public SdnProperties {
        if (requestTimeout.toMillis() <= 0 || confirmationTimeout.toMillis() <= 0) {
            throw new IllegalArgumentException("Timeouts must be positive");
        }
    }
}
