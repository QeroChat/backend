/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.config;

import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.exceptions.UnauthorizedToOperateException;
import cz.rob24dev.chatapp.server.repositories.ChatsRepository;
import cz.rob24dev.chatapp.server.services.tokens.AuthorizationService;
import cz.rob24dev.chatapp.server.services.RateLimitingService;
import cz.rob24dev.chatapp.server.websocket.WsSessionRegistry;
import cz.rob24dev.chatapp.server.websocket.dto.UserPrincipal;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration
@EnableWebSecurity
@EnableWebSocketMessageBroker

public class WebConfig implements WebSocketMessageBrokerConfigurer {

    private static final Pattern CHAT_TOPIC = Pattern.compile("^/topic/chat/([0-9a-fA-F-]{36})$");

    private final AuthorizationService authorizationService;
    private final ChatsRepository chatsRepository;
    private final WsSessionRegistry wsSessionRegistry;

    @Value("${qero.cors.allowed-origins}")
    private String[] allowedOrigins;

    public WebConfig(AuthorizationService authorizationService, ChatsRepository chatsRepository, WsSessionRegistry wsSessionRegistry) {
        this.wsSessionRegistry = wsSessionRegistry;
        this.authorizationService = authorizationService;
        this.chatsRepository = chatsRepository;
    }
    
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder() {
            @Override
            protected @NonNull String encodeNonNullPassword(@NonNull String rawPassword) {
                if (rawPassword.codePoints().anyMatch(Character::isExtendedPictographic))
                    throw new BadRequestException("Emoji v hesle nepoužívej, na jiném zařízení by se nemusely napsat stejně.");
                if (rawPassword.getBytes(StandardCharsets.UTF_8).length > 72)
                    throw new BadRequestException("Heslo je moc dlouhé. Diakritika a emoji zabírají víc místa, zkus kratší.");
                return super.encodeNonNullPassword(rawPassword);
            }

            @Override
            protected boolean matchesNonNull(@NonNull String rawPassword, @NonNull String encodedPassword) {
                if (rawPassword.getBytes(StandardCharsets.UTF_8).length > 72) return false;
                return super.matchesNonNull(rawPassword, encodedPassword);
            }
        };
    }

    @Bean
    public UserDetailsService userDetailsService() {
        return username -> {
            throw new UsernameNotFoundException(username);
        };
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity httpSecurity, RateLimitingService rateLimitingService) {
        httpSecurity
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(
                                "/v1/auth/register",
                                "/v1/auth/login",
                                "/v1/auth/forgot-password",
                                "/v1/auth/reset-password",
                                "/v1/users/me/confirm-email",
                                "/v1/beta/signup",
                                "/v1/auth/accept-invite",
                                "/v1/auth/refresh",
                                "/v1/auth/logout",
                                "/qero-websocket/**"
                        ).permitAll()
                        .requestMatchers("/v1/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((_, response, _) -> {
                            response.setStatus(HttpStatus.UNAUTHORIZED.value());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.getWriter().write(
                                    "{\"error\":\"UNAUTHORIZED\",\"message\":\"Přihlaš se!\"}"
                            );
                            response.getWriter().flush();
                        })
                        .accessDeniedHandler((_, response, _) -> {
                            response.setStatus(HttpStatus.FORBIDDEN.value());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.getWriter().write(
                                    "{\"error\":\"FORBIDDEN\",\"message\":\"K tomuto nemáš oprávnění.\"}"
                            );
                            response.getWriter().flush();
                        })
                )
                .addFilterBefore(
                        new WebFilter(authorizationService, rateLimitingService), UsernamePasswordAuthenticationFilter.class);
        return httpSecurity.build();
    }

    @Bean
    public UrlBasedCorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of(allowedOrigins));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList("Authorization", "Content-Type"));
        configuration.setMaxAge(3600L);
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        config.enableSimpleBroker("/topic", "/queue");
        config.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/qero-websocket")
                .setAllowedOrigins(allowedOrigins);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(handler -> new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(@NonNull WebSocketSession session) throws Exception {
                wsSessionRegistry.add(session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(@NonNull WebSocketSession session, @NonNull CloseStatus closeStatus) throws Exception {
                wsSessionRegistry.remove(session);
                super.afterConnectionClosed(session, closeStatus);
            }
        });
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public @NonNull Message<?> preSend(@NonNull Message<?> message, @NonNull MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if(accessor == null) throw new ResourceNotFoundException("Accessor nebyl nalezen.");
                StompCommand command = accessor.getCommand();
                if(command == StompCommand.CONNECT) {
                    String authorizationToken = accessor.getFirstNativeHeader("Authorization");
                    if (authorizationToken == null || !authorizationToken.startsWith("Bearer "))
                        throw new UnauthorizedToOperateException("Neplatný token.");
                    authorizationToken = authorizationToken.substring(7);
                    UUID userId = authorizationService.verifyToken(authorizationToken);
                    if (userId != null) accessor.setUser(new UserPrincipal(userId));
                    else throw new ResourceNotFoundException("Uživatel nenalezen.");
                }
                
                String dest = accessor.getDestination();
                if(command == StompCommand.SEND && (dest == null || !dest.startsWith("/app/")))
                    throw new UnauthorizedToOperateException("Nesprávné websocket url.");

                if(command == StompCommand.SUBSCRIBE) {
                    if(dest == null) throw new UnauthorizedToOperateException("Nesprávné websocket url.");
                    if(!(accessor.getUser() instanceof UserPrincipal(UUID uuid)))
                        throw new UnauthorizedToOperateException("Nejsi přihlášený.");
                    Matcher chatTopic = CHAT_TOPIC.matcher(dest);
                    if(chatTopic.matches()) {
                        UUID chatId;
                        try {
                            chatId = UUID.fromString(chatTopic.group(1));
                        } catch (IllegalArgumentException e) {
                            throw new UnauthorizedToOperateException("Nesprávné websocket url.");
                        }
                        if(!chatsRepository.existsByIdAndActors_Id(chatId, uuid))
                            throw new UnauthorizedToOperateException("K tomuto nemáš oprávnění.");
                    } else if(!dest.startsWith("/user/queue/")) throw new UnauthorizedToOperateException("K tomuto nemáš oprávnění.");
                }
                return message;
            }
        });
    }


}