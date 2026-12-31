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

import cz.rob24dev.chatapp.server.config.DataEncryption;
import cz.rob24dev.chatapp.server.dto.NotificationDeviceDto;
import cz.rob24dev.chatapp.server.dto.NotificationDto;
import cz.rob24dev.chatapp.server.dto.NotificationPreferenceDto;
import cz.rob24dev.chatapp.server.dto.requests.RegisterDeviceRequest;
import cz.rob24dev.chatapp.server.dto.requests.UpdateNotificationPreferenceRequest;
import cz.rob24dev.chatapp.server.exceptions.ResourceNotFoundException;
import cz.rob24dev.chatapp.server.models.User;
import cz.rob24dev.chatapp.server.models.notifications.Notification;
import cz.rob24dev.chatapp.server.models.notifications.NotificationDevice;
import cz.rob24dev.chatapp.server.models.notifications.NotificationPreference;
import cz.rob24dev.chatapp.server.models.notifications.NotificationType;
import cz.rob24dev.chatapp.server.repositories.NotificationDevicesRepository;
import cz.rob24dev.chatapp.server.repositories.NotificationPreferencesRepository;
import cz.rob24dev.chatapp.server.repositories.NotificationsRepository;
import cz.rob24dev.chatapp.server.websocket.EventType;
import cz.rob24dev.chatapp.server.websocket.NotificationService;
import cz.rob24dev.chatapp.server.websocket.PresenceService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages persisted in-app notifications, push device registrations (tokens encrypted at rest),
 * per-user notification preferences, and optional HMAC-signed webhook push delivery.
 */
@Service
@Slf4j
public class PushNotificationService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final NotificationDevicesRepository devicesRepository;
    private final NotificationPreferencesRepository preferencesRepository;
    private final NotificationsRepository notificationsRepository;
    private final UserService userService;
    private final DataEncryption dataEncryption;
    private final NotificationService wsNotificationService;
    private final PresenceService presenceService;

    private final ExecutorService pushExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build();

    @Value("${qero.push.webhook.url:}")
    private String webhookUrl;

    @Value("${qero.push.webhook.secret:}")
    private String webhookSecret;

    @Value("${qero.push.send-when-online:false}")
    private boolean sendWhenOnline;

    public PushNotificationService(NotificationDevicesRepository devicesRepository,
                                   NotificationPreferencesRepository preferencesRepository,
                                   NotificationsRepository notificationsRepository,
                                   UserService userService,
                                   DataEncryption dataEncryption,
                                   NotificationService wsNotificationService,
                                   @Lazy PresenceService presenceService) {
        this.devicesRepository = devicesRepository;
        this.preferencesRepository = preferencesRepository;
        this.notificationsRepository = notificationsRepository;
        this.userService = userService;
        this.dataEncryption = dataEncryption;
        this.wsNotificationService = wsNotificationService;
        this.presenceService = presenceService;
    }

    @Transactional
    public NotificationDeviceDto registerDevice(UUID userId, RegisterDeviceRequest req) {
        User user = userService.getUserById(userId);
        String cleanToken = req.getToken().trim();
        String tokenHash = dataEncryption.blindIndex("push-token", cleanToken);
        LocalDateTime now = LocalDateTime.now();

        NotificationDevice device = devicesRepository.findByTokenHash(tokenHash).orElseGet(NotificationDevice::new);
        device.setUser(user);
        device.setToken(cleanToken);
        device.setTokenHash(tokenHash);
        device.setPlatform(req.getPlatform());
        device.setDeviceName(req.getDeviceName() == null || req.getDeviceName().isBlank() ? null : req.getDeviceName().trim());
        device.setEnabled(true);
        device.setLastSeenAt(now);
        devicesRepository.save(device);
        return NotificationDeviceDto.from(device);
    }

    @Transactional(readOnly = true)
    public List<NotificationDeviceDto> listDevices(UUID userId) {
        return devicesRepository.findByUser_IdOrderByLastSeenAtDesc(userId).stream()
                .map(NotificationDeviceDto::from)
                .toList();
    }

    @Transactional
    public void unregisterDeviceById(UUID userId, UUID deviceId) {
        NotificationDevice device = devicesRepository.findByIdAndUser_Id(deviceId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Zařízení nebylo nalezeno."));
        devicesRepository.delete(device);
    }

    @Transactional
    public void unregisterDeviceByToken(UUID userId, String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return;
        String tokenHash = dataEncryption.blindIndex("push-token", rawToken.trim());
        devicesRepository.findByTokenHash(tokenHash)
                .filter(d -> d.getUser().getId().equals(userId))
                .ifPresent(devicesRepository::delete);
    }

    @Transactional(readOnly = true)
    public NotificationPreferenceDto getPreferences(UUID userId) {
        return preferencesRepository.findById(userId)
                .map(NotificationPreferenceDto::from)
                .orElseGet(NotificationPreferenceDto::defaults);
    }

    @Transactional
    public NotificationPreferenceDto updatePreferences(UUID userId, UpdateNotificationPreferenceRequest req) {
        User user = userService.getUserById(userId);
        NotificationPreference pref = preferencesRepository.findById(userId)
                .orElseGet(() -> new NotificationPreference(user));
        if (req.getMessagesEnabled() != null) pref.setMessagesEnabled(req.getMessagesEnabled());
        if (req.getReactionsEnabled() != null) pref.setReactionsEnabled(req.getReactionsEnabled());
        if (req.getFriendRequestsEnabled() != null) pref.setFriendRequestsEnabled(req.getFriendRequestsEnabled());
        if (req.getIncludePreview() != null) pref.setIncludePreview(req.getIncludePreview());
        if (Boolean.TRUE.equals(req.getClearMute())) {
            pref.setMutedUntil(null);
        } else if (req.getMutedUntil() != null) {
            pref.setMutedUntil(req.getMutedUntil());
        }
        preferencesRepository.save(pref);
        return NotificationPreferenceDto.from(pref);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listNotifications(UUID userId, boolean unreadOnly, int limit) {
        int clamped = Math.clamp(limit, 1, 100);
        PageRequest page = PageRequest.of(0, clamped);
        List<Notification> list = unreadOnly
                ? notificationsRepository.findByRecipient_IdAndReadFalseOrderByCreatedAtDesc(userId, page)
                : notificationsRepository.findByRecipient_IdOrderByCreatedAtDesc(userId, page);
        long unreadCount = notificationsRepository.countByRecipient_IdAndReadFalse(userId);
        return Map.of(
                "notifications", list.stream().map(NotificationDto::from).toList(),
                "unreadCount", unreadCount
        );
    }

    @Transactional
    public void markRead(UUID userId, UUID notificationId) {
        int updated = notificationsRepository.markOneRead(notificationId, userId);
        if (updated == 0 && notificationsRepository.findByIdAndRecipient_Id(notificationId, userId).isEmpty()) {
            throw new ResourceNotFoundException("Notifikace nebyla nalezena.");
        }
    }

    @Transactional
    public void markAllRead(UUID userId) {
        notificationsRepository.markAllRead(userId);
    }

    @Transactional
    public void markReadByChat(UUID userId, UUID chatId) {
        if (userId == null || chatId == null) return;
        notificationsRepository.markReadByChat(userId, chatId);
    }

    @Transactional
    public void createAndDispatch(User recipient,
                                  User actor,
                                  NotificationType type,
                                  UUID chatId,
                                  UUID messageId,
                                  String title,
                                  String rawBody) {
        if (recipient == null || recipient.isDeleted()) return;
        if (actor != null && recipient.getId().equals(actor.getId())) return;

        NotificationPreference pref = preferencesRepository.findById(recipient.getId()).orElse(null);
        if (!isTypeEnabled(pref, type)) return;

        boolean includePreview = pref == null || pref.isIncludePreview();
        String safeBody = includePreview ? rawBody : defaultHiddenBody(type);

        Notification n = new Notification();
        n.setRecipient(recipient);
        n.setActor(actor);
        n.setType(type);
        n.setChatId(chatId);
        n.setMessageId(messageId);
        n.setTitle(title);
        n.setBody(safeBody);
        notificationsRepository.save(n);

        NotificationDto dto = NotificationDto.from(n);
        wsNotificationService.notify(EventType.NOTIFICATION_CREATED, Map.of(
                "userId", recipient.getId(),
                "notification", dto
        ));

        if (pref != null && pref.isMutedNow()) return;
        if (webhookUrl == null || webhookUrl.isBlank()) return;
        if (!sendWhenOnline && presenceService.isOnline(recipient.getId())) return;

        List<NotificationDevice> devices = devicesRepository.findByUser_IdAndEnabledTrue(recipient.getId());
        if (devices.isEmpty()) return;

        List<Map<String, Object>> targets = devices.stream()
                .map(d -> Map.<String, Object>of(
                        "deviceId", d.getId().toString(),
                        "token", d.getToken(),
                        "platform", d.getPlatform().name()
                ))
                .toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("notification", dto);
        payload.put("recipientId", recipient.getId().toString());
        payload.put("devices", targets);

        dispatchWebhookAsync(payload);
    }

    @Transactional
    public void purgeUserData(UUID userId) {
        devicesRepository.deleteByUser_Id(userId);
        notificationsRepository.deleteByRecipient_Id(userId);
        preferencesRepository.deleteById(userId);
    }

    private boolean isTypeEnabled(NotificationPreference pref, NotificationType type) {
        if (pref == null) return true;
        return switch (type) {
            case MESSAGE, CHAT_CREATED -> pref.isMessagesEnabled();
            case REACTION -> pref.isReactionsEnabled();
            case FRIEND_REQUEST, FRIEND_ACCEPTED -> pref.isFriendRequestsEnabled();
        };
    }

    private String defaultHiddenBody(NotificationType type) {
        return switch (type) {
            case MESSAGE -> "Nová zpráva";
            case REACTION -> "Nová reakce na zprávu";
            case FRIEND_REQUEST -> "Nová žádost o přátelství";
            case FRIEND_ACCEPTED -> "Žádost o přátelství přijata";
            case CHAT_CREATED -> "Nový kanál";
        };
    }

    private void dispatchWebhookAsync(Map<String, Object> payload) {
        pushExecutor.submit(() -> {
            try {
                byte[] body = OBJECT_MAPPER.writeValueAsBytes(payload);
                HttpRequest.Builder req = HttpRequest.newBuilder()
                        .uri(URI.create(webhookUrl.trim()))
                        .timeout(Duration.ofSeconds(6))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body));
                String sig = DataEncryption.hmacSha256Hex(webhookSecret, body);
                if (sig != null) {
                    req.header("X-Qero-Signature", "sha256=" + sig);
                }
                HttpResponse<Void> res = httpClient.send(req.build(), HttpResponse.BodyHandlers.discarding());
                if (res.statusCode() >= 400) {
                    log.warn("Push webhook returned HTTP {}", res.statusCode());
                }
            } catch (Exception e) {
                log.warn("Push webhook delivery failed: {}", e.getMessage());
            }
        });
    }

    @PreDestroy
    void shutdown() {
        pushExecutor.shutdownNow();
    }
}
