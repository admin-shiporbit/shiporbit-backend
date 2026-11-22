package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.rate.routing.ShadowfaxConfigProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/** RestClient for the Shadowfax rate API with connect / read timeouts (same pattern as EkartClientConfig). */
@Configuration
public class ShadowfaxClientConfig {

    @Bean
    public RestClient shadowfaxClient(RestClient.Builder builder, ShadowfaxConfigProperties props) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(props.connectTimeoutSeconds()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(props.readTimeoutSeconds()));
        return builder.clone()
                .baseUrl(props.routerUrl() == null ? "" : props.routerUrl())
                .requestFactory(requestFactory)
                .build();
    }
}
