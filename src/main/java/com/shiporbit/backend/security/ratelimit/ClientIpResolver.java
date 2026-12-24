package com.shiporbit.backend.security.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;


@Component
public class ClientIpResolver {

    static final String CLIENT_IP_HEADER = "X-Client-IP";
    static final String PROXY_KEY_HEADER = "X-Proxy-Key";

    private static final Pattern IP =  Pattern.compile("^[0-9a-fA-F:.]{2,45}$");

    private final AuthRateLimitProperties properties;

    public ClientIpResolver(AuthRateLimitProperties properties) {
        this.properties = properties;
    }

    public String resolve(HttpServletRequest request) {
        if(properties.hasProxyKey() && proxyKeyMatches(request.getHeader(PROXY_KEY_HEADER))){
            String clientIp = request.getHeader(CLIENT_IP_HEADER);
            if (clientIp != null && IP.matcher(clientIp.trim()).matches()) {
                return clientIp.trim();
            }
        }
        return request.getRemoteAddr();

    }
    /** Constant-time compare, so the secret can't be guessed character by character from response times. */
    private boolean proxyKeyMatches(String presented) {
        if (presented == null) {
            return false;
        }
        return MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8),
                properties.proxyKey().getBytes(StandardCharsets.UTF_8));
    }
}
