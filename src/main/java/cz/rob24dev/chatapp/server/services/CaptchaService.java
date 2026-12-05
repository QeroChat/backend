/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.services;

import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ServerErrorException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
public class CaptchaService {

    private static final int MAX_TOKEN_LENGTH = 2048;

    private final boolean enabled;
    private final String secretKey;
    private final String verifyUrl;
    private final Set<String> allowedHostnames;
    private final RestClient restClient;

    public CaptchaService(
            @Value("${qero.captcha.enabled}") boolean enabled,
            @Value("${qero.captcha.secret-key}") String secretKey,
            @Value("${qero.captcha.verify-url}") String verifyUrl,
            @Value("${qero.cors.allowed-origins}") String allowedOrigins,
            @Value("${qero.captcha.timeout-ms}") long timeoutMs) {
        this.enabled = enabled;
        this.secretKey = secretKey;
        this.verifyUrl = verifyUrl;
        this.allowedHostnames = Arrays.stream(allowedOrigins.split(","))
                .map(o -> URI.create(o.trim()).getHost())
                .filter(h -> h != null && !h.isEmpty())
                .map(String::toLowerCase)
                .collect(Collectors.toUnmodifiableSet());

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(timeoutMs)).build());
        requestFactory.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();

        if (!enabled) {
            log.warn("Captcha (Turnstile) is DISABLED!");
        } else if (secretKey == null || secretKey.isBlank()) {
            log.error("Captcha is enabled, but qero.captcha.secret-key is missing!");
        }
    }

    public void verify(String token, String remoteIp) {
        if (!enabled) return;
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
            throw new BadRequestException("Potvrď prosím, že nejsi robot.");
        }
        if (secretKey == null || secretKey.isBlank()) {
            throw new ServerErrorException("Ověření proti botům je dočasně nedostupné. Zkus to prosím později.");
        }

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("secret", secretKey);
        form.add("response", token);
        if (remoteIp != null && !remoteIp.isBlank()) form.add("remoteip", remoteIp);

        Map<?, ?> result;
        try {
            result = restClient.post()
                    .uri(verifyUrl)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientException e) {
            log.warn("The SiteVerify turnstile failed: {}", e.getMessage());
            throw new ServerErrorException("Ověření proti botům je dočasně nedostupné. Zkus to prosím později.");
        }

        if (result == null || !Boolean.TRUE.equals(result.get("success"))) {
            Object codes = result == null ? null : result.get("error-codes");
            if (codes instanceof List<?> list && list.stream().anyMatch(c -> "invalid-input-secret".equals(c) || "missing-input-secret".equals(c))) {
                log.error("The turnstile rejected the secret key: {}", codes);
                throw new ServerErrorException("Ověření proti botům je dočasně nedostupné. Zkus to prosím později.");
            }
            log.info("Turnstile token rejected: {}", codes);
            throw new BadRequestException("Ověření, že nejsi robot, selhalo nebo vypršelo. Zkus to prosím znovu.");
        }

        if (!allowedHostnames.isEmpty()) {
            Object hostname = result.get("hostname");
            if (!(hostname instanceof String h) || !allowedHostnames.contains(h.toLowerCase())) {
                log.warn("Turnstile token from an unauthorized hostname: {}", hostname);
                throw new BadRequestException("Ověření, že nejsi robot, selhalo. Zkus to prosím znovu.");
            }
        }
    }
}
