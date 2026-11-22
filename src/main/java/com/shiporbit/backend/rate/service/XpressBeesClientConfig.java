package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.rate.routing.XpressBeesB2cConfigProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * RestClient for the XpressBees B2C shipment API with connect / read timeouts.
 * <p>
 * HTTP/1.1 + buffered body (Content-Length set): with the JDK client's defaults (HTTP/2 upgrade, streamed body
 * without Content-Length) XpressBees intermittently answered "Request body is required" for a valid JSON body
 * (seen 2026-11-16).
 */
@Configuration
public class XpressBeesClientConfig {

    @Bean
    public RestClient xpressbeesClient(RestClient.Builder builder, XpressBeesB2cConfigProperties props) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(props.connectTimeoutSeconds()))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(props.readTimeoutSeconds()));
        return builder.clone()
                .baseUrl(props.routerUrl() == null ? "" : props.routerUrl())
                .requestFactory(new BufferingClientHttpRequestFactory(requestFactory))
                .build();
    }
}
