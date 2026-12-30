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

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Authenticated encryption and cryptographic helpers backed by a single 256-bit master key.
 * Uses HKDF-SHA256 to derive domain-separated subkeys for text, files, and blind indexes
 * while keeping backwards-compatible decryption for legacy {@code v1:} ciphertexts.
 */
@Component
@Slf4j
public class DataEncryption {

    private static final String PREFIX_V1 = "v1:";
    private static final String PREFIX_V2 = "v2:";
    private static final byte[] TEXT_V2_AAD = "qero:text:v2".getBytes(StandardCharsets.UTF_8);
    private static final byte[] FILE_MAGIC = "QENC1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] FILE_AAD = "qero:file:v1".getBytes(StandardCharsets.UTF_8);
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = TAG_BITS / 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Getter
    private static DataEncryption instance;

    private final SecretKeySpec legacyKey;
    private final SecretKeySpec textKeyV2;
    private final SecretKeySpec fileKeyV1;
    private final SecretKeySpec blindIndexKey;

    public DataEncryption(@Value("${qero.data-key:}") String base64Key) {
        if (base64Key == null || base64Key.isBlank())
            throw new IllegalStateException("QERO_DATA_KEY is missing!");
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("QERO_DATA_KEY is invalid!", e);
        }
        if (raw.length != 32)
            throw new IllegalStateException("QERO_DATA_KEY must be 32 bytes long.");
        this.legacyKey = new SecretKeySpec(raw, "AES");
        this.textKeyV2 = new SecretKeySpec(deriveSubkey(raw, "qero:text:v2"), "AES");
        this.fileKeyV1 = new SecretKeySpec(deriveSubkey(raw, "qero:file:v1"), "AES");
        this.blindIndexKey = new SecretKeySpec(deriveSubkey(raw, "qero:index:v1"), "HmacSHA256");
        Arrays.fill(raw, (byte) 0);
        instance = this;
    }

    /** Encrypts UTF-8 text using HKDF-derived AES-256-GCM ({@code v2:}) with domain-separated AAD. */
    public String encrypt(String plaintext) {
        if (plaintext == null) return null;
        try {
            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, textKeyV2, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(TEXT_V2_AAD);
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
            return PREFIX_V2 + Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed.", e);
        }
    }

    /** Decrypts {@code v2:}, legacy {@code v1:}, or passes through unencrypted legacy values. */
    public String decrypt(String stored) {
        if (stored == null) return null;
        if (stored.startsWith(PREFIX_V2)) {
            return decryptWithKey(stored, PREFIX_V2, textKeyV2, TEXT_V2_AAD);
        }
        if (stored.startsWith(PREFIX_V1)) {
            return decryptWithKey(stored, PREFIX_V1, legacyKey, null);
        }
        return stored;
    }

    public boolean isEncryptedV2(String stored) {
        return stored != null && stored.startsWith(PREFIX_V2);
    }

    /** Encrypts binary attachment data with {@code QENC1} header + AES-256-GCM. */
    public byte[] encryptBytes(byte[] plain) {
        if (plain == null) return null;
        try {
            byte[] iv = new byte[IV_LENGTH];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, fileKeyV1, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(FILE_AAD);
            byte[] encrypted = cipher.doFinal(plain);
            return ByteBuffer.allocate(FILE_MAGIC.length + iv.length + encrypted.length)
                    .put(FILE_MAGIC)
                    .put(iv)
                    .put(encrypted)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("File encryption failed.", e);
        }
    }

    /** Decrypts binary attachment data encrypted with {@link #encryptBytes(byte[])}. */
    public byte[] decryptBytes(byte[] stored) {
        if (stored == null) return null;
        if (!hasFileMagic(stored)) return stored;
        int minLen = FILE_MAGIC.length + IV_LENGTH + TAG_BYTES;
        if (stored.length < minLen) {
            throw new IllegalStateException("Encrypted file payload is truncated.");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, fileKeyV1, new GCMParameterSpec(TAG_BITS, stored, FILE_MAGIC.length, IV_LENGTH));
            cipher.updateAAD(FILE_AAD);
            int offset = FILE_MAGIC.length + IV_LENGTH;
            return cipher.doFinal(stored, offset, stored.length - offset);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("File decryption failed.", e);
        }
    }

    public boolean hasFileMagic(byte[] data) {
        if (data == null || data.length < FILE_MAGIC.length) return false;
        for (int i = 0; i < FILE_MAGIC.length; i++) {
            if (data[i] != FILE_MAGIC[i]) return false;
        }
        return true;
    }

    /** Deterministic HMAC-SHA256 blind index for exact lookups and unique DB constraints. */
    public String blindIndex(String namespace, String value) {
        if (value == null) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(blindIndexKey);
            byte[] ns = (namespace == null ? "" : namespace).getBytes(StandardCharsets.UTF_8);
            mac.update(ns);
            mac.update((byte) 0x00);
            byte[] digest = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Blind index computation failed.", e);
        }
    }

    /** Computes lowercase hex HMAC-SHA256 signature for webhook payloads. */
    public static String hmacSha256Hex(String secret, byte[] payload) {
        if (secret == null || secret.isBlank()) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC signing failed.", e);
        }
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private String decryptWithKey(String stored, String prefix, SecretKeySpec key, byte[] aad) {
        try {
            byte[] data = Base64.getDecoder().decode(stored.substring(prefix.length()));
            if (data.length < IV_LENGTH + TAG_BYTES) return stored;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, data, 0, IV_LENGTH));
            if (aad != null) cipher.updateAAD(aad);
            byte[] plain = cipher.doFinal(data, IV_LENGTH, data.length - IV_LENGTH);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | AEADBadTagException e) {
            log.error("The value could not be decrypted.");
            return stored;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Decryption failed", e);
        }
    }

    /** Minimal RFC 5869 HKDF-SHA256 Extract+Expand producing a 32-byte subkey. */
    private static byte[] deriveSubkey(byte[] masterKey, String info) {
        try {
            Mac extract = Mac.getInstance("HmacSHA256");
            extract.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
            byte[] prk = extract.doFinal(masterKey);

            Mac expand = Mac.getInstance("HmacSHA256");
            expand.init(new SecretKeySpec(prk, "HmacSHA256"));
            expand.update(info.getBytes(StandardCharsets.UTF_8));
            expand.update((byte) 0x01);
            byte[] okm = expand.doFinal();
            Arrays.fill(prk, (byte) 0);
            return okm;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Key derivation failed.", e);
        }
    }
}
