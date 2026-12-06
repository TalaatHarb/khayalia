package net.talaatharb.khayalia.connector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import feign.Feign;
import feign.Request;
import feign.RequestInterceptor;
import feign.Retryer;
import feign.codec.ErrorDecoder;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import net.talaatharb.khayalia.dto.ApiDtos.ApiError;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.cloud.openfeign.support.SpringDecoder;
import org.springframework.cloud.openfeign.support.SpringEncoder;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

@Configuration(proxyBeanMethods = false)
@EnableFeignClients(clients = StudioClient.class)
public class ConnectorConfiguration {

    public static StudioClient studioClient(String serverUrl, String apiToken) {
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        ObjectFactory<HttpMessageConverters> converters =
                () -> new HttpMessageConverters(new MappingJackson2HttpMessageConverter(mapper));
        ConnectorConfiguration cfg = new ConnectorConfiguration();
        return Feign.builder()
                .contract(new SpringMvcContract())
                .encoder(new SpringEncoder(converters))
                .decoder(new SpringDecoder(converters))
                .errorDecoder(cfg.apiErrors(mapper))
                .retryer(cfg.noMutationRetries())
                .options(cfg.requestOptions())
                .requestInterceptor(cfg.credentials(apiToken, serverUrl))
                .target(StudioClient.class, serverUrl);
    }

    @Bean
    @Lazy
    RequestInterceptor credentials(
            @Value("${khayalia.api-token:${KHAYALIA_API_TOKEN:}}") String token,
            @Value("${khayalia.server-url:http://127.0.0.1:8780}") String url) {
        URI uri = URI.create(url);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || (!"https".equals(uri.getScheme())
                && !("http".equals(uri.getScheme()) && loopback(uri.getHost())))) {
            throw new IllegalArgumentException("Use HTTPS for remote servers; HTTP is allowed only on loopback");
        }
        return template -> {
            if (token != null && !token.isBlank()) {
                template.header("Authorization", "Bearer " + token.strip());
            }
        };
    }

    static boolean loopback(String host) {
        return "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "[::1]".equals(host);
    }

    @Bean
    Retryer noMutationRetries() {
        return Retryer.NEVER_RETRY;
    }

    @Bean
    Request.Options requestOptions() {
        return new Request.Options(5, TimeUnit.SECONDS, 120, TimeUnit.SECONDS, false);
    }

    @Bean
    ErrorDecoder apiErrors(ObjectMapper mapper) {
        return (method, response) -> {
            if (response.body() != null) {
                try (var input = response.body().asInputStream()) {
                    ApiError error = mapper.readValue(input, ApiError.class);
                    if (error == null || error.code() == null || error.message() == null) {
                        throw new IOException("Missing structured API error fields");
                    }
                    return new ConnectorException(response.status(), error);
                } catch (IOException e) {
                    return new ConnectorException(response.status(), new ApiError("INVALID_SERVER_RESPONSE",
                            "Server returned HTTP " + response.status() + " without a readable API error.", null));
                }
            }
            return new ConnectorException(response.status(), new ApiError("REMOTE_ERROR",
                    "Server returned HTTP " + response.status(), null));
        };
    }
}
