/*
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server.utils;

import cz.rob24dev.chatapp.server.dto.ReplyDto;
import cz.rob24dev.chatapp.server.models.conversation.Contact;
import cz.rob24dev.chatapp.server.models.conversation.Message;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
public class Utils {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public static String shorten(String text) {
        if (text.length() <= 200) return text;
        int end = Character.isHighSurrogate(text.charAt(199)) ? 199 : 200;
        return text.substring(0, end);
    }

    public static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean canInteract(Contact contact) {
        return !(contact.isBlocked() || contact.isBlockedMe()
                || contact.getContactUser() == null || contact.getContactUser().isDeleted());
    }

    public static String normalizeIcon(String icon) {
        return icon == null || icon.isBlank() ? null : icon.trim();
    }

    public static ReplyDto getReplyDtoForOriginal(UUID replyToId, Message original) {
        if (replyToId == null) return null;
        return prepareDto(replyToId, original);
    }

    public static ReplyDto getReplyDtoForOriginals(UUID replyToId,  Map<UUID, Message> originals) {
        if (replyToId == null) return null;
        Message original = originals.get(replyToId);
        return prepareDto(replyToId, original);
    }

    public static ReplyDto prepareDto(UUID replyToId, Message original) {
        if (original == null) return new ReplyDto(replyToId, null, null, false, true);
        return new ReplyDto(replyToId, original.getAuthor().getId(), Utils.shorten(original.getText()), original.isEdited(), false);
    }

    public static String getMetadataJsonFromMap(Map<String, Object> metadataMap) {
        String jsonMetadata = null;

        if (metadataMap != null && !metadataMap.isEmpty()) {
            try {
                jsonMetadata = OBJECT_MAPPER.writeValueAsString(metadataMap);
            } catch (Exception e) {
                log.error("Failed to serialize action token metadata");
                jsonMetadata = "{\"error\": \"Serialization failed\"}";
                return jsonMetadata;
            }
        }
        return jsonMetadata;
    }

    public static <T> T getObjectFromMap(Map<String, Object> metadataMap, String key, Class<T> requiredType) {
        if(metadataMap == null || !metadataMap.containsKey(key)) return null;
        Object value = metadataMap.get(key);
        if(requiredType.isInstance(value)) return requiredType.cast(value);
        return null;
    }

    public static String hash(byte[] input) {
        MessageDigest messageDigest;
        try {
            messageDigest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Invalid hashing algorithm", e);
        }
        byte[] hash = messageDigest.digest(input);
        return HexFormat.of().formatHex(hash);
    }
}
