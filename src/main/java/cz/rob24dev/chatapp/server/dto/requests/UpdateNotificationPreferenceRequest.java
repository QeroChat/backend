/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.dto.requests;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
public class UpdateNotificationPreferenceRequest {
    private Boolean messagesEnabled;
    private Boolean reactionsEnabled;
    private Boolean friendRequestsEnabled;
    private Boolean includePreview;
    private LocalDateTime mutedUntil;
    private Boolean clearMute;
}
