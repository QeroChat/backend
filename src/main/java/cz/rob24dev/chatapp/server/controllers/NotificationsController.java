/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.controllers;

import cz.rob24dev.chatapp.server.dto.requests.RegisterDeviceRequest;
import cz.rob24dev.chatapp.server.dto.requests.UpdateNotificationPreferenceRequest;
import cz.rob24dev.chatapp.server.services.PushNotificationService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/v1/notifications")
public class NotificationsController {

    private final PushNotificationService pushNotificationService;

    public NotificationsController(PushNotificationService pushNotificationService) {
        this.pushNotificationService = pushNotificationService;
    }

    @GetMapping("")
    public ResponseEntity<?> listNotifications(@RequestParam(defaultValue = "false") boolean unreadOnly,
                                               @RequestParam(defaultValue = "30") int limit,
                                               @RequestAttribute("authenticatedUserId") UUID userId) {
        return ResponseEntity.ok(pushNotificationService.listNotifications(userId, unreadOnly, limit));
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<?> markRead(@PathVariable("id") UUID notificationId,
                                      @RequestAttribute("authenticatedUserId") UUID userId) {
        pushNotificationService.markRead(userId, notificationId);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<?> markAllRead(@RequestAttribute("authenticatedUserId") UUID userId) {
        pushNotificationService.markAllRead(userId);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/devices")
    public ResponseEntity<?> listDevices(@RequestAttribute("authenticatedUserId") UUID userId) {
        return ResponseEntity.ok(pushNotificationService.listDevices(userId));
    }

    @PostMapping("/devices")
    public ResponseEntity<?> registerDevice(@Valid @RequestBody RegisterDeviceRequest request,
                                            @RequestAttribute("authenticatedUserId") UUID userId) {
        return ResponseEntity.ok(pushNotificationService.registerDevice(userId, request));
    }

    @DeleteMapping("/devices/{id}")
    public ResponseEntity<?> unregisterDevice(@PathVariable("id") UUID deviceId,
                                              @RequestAttribute("authenticatedUserId") UUID userId) {
        pushNotificationService.unregisterDeviceById(userId, deviceId);
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/devices")
    public ResponseEntity<?> unregisterDeviceByToken(@RequestParam("token") String token,
                                                     @RequestAttribute("authenticatedUserId") UUID userId) {
        pushNotificationService.unregisterDeviceByToken(userId, token);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/preferences")
    public ResponseEntity<?> getPreferences(@RequestAttribute("authenticatedUserId") UUID userId) {
        return ResponseEntity.ok(pushNotificationService.getPreferences(userId));
    }

    @PutMapping("/preferences")
    public ResponseEntity<?> updatePreferences(@RequestBody UpdateNotificationPreferenceRequest request,
                                               @RequestAttribute("authenticatedUserId") UUID userId) {
        return ResponseEntity.ok(pushNotificationService.updatePreferences(userId, request));
    }
}
