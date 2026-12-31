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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
    public static final byte[] CHUNKED_MAGIC = "QENC2".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CHUNKED_AAD_PREFIX = "qero:file:v2".getBytes(StandardCharsets.UTF_8);
    public static final int DEFAULT_CHUNK_SIZE = 256 * 1024;
    public static final int CHUNKED_HEADER_SIZE = CHUNKED_MAGIC.length + 4 + 8 + 12; // 29 bytes
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    public static final int TAG_BYTES = TAG_BITS / 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Getter
    private static DataEncryption instance;

    private final SecretKeySpec legacyKey;
    private final SecretKeySpec textKeyV2;
    private final SecretKeySpec fileKeyV1;
    private final SecretKeySpec fileKeyV2;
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
        this.fileKeyV2 = new SecretKeySpec(deriveSubkey(raw, "qero:file:v2"), "AES");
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

    public boolean hasChunkedMagic(byte[] data) {
        if (data == null || data.length < CHUNKED_MAGIC.length) return false;
        for (int i = 0; i < CHUNKED_MAGIC.length; i++) {
            if (data[i] != CHUNKED_MAGIC[i]) return false;
        }
        return true;
    }

    /** Metadata header for {@code QENC2} chunked AES-256-GCM files. */
    public record ChunkedHeader(int chunkSize, long plainSize, byte[] baseIv) {
        public long chunkCount() {
            if (plainSize <= 0) return 0L;
            return (plainSize + chunkSize - 1L) / chunkSize;
        }

        public long encryptedChunkStride() {
            return (long) chunkSize + TAG_BYTES;
        }

        public long totalEncryptedSize() {
            return CHUNKED_HEADER_SIZE + plainSize + chunkCount() * TAG_BYTES;
        }

        public long encryptedChunkOffset(long chunkIndex) {
            return CHUNKED_HEADER_SIZE + chunkIndex * encryptedChunkStride();
        }

        public int plainChunkLength(long chunkIndex) {
            long start = chunkIndex * (long) chunkSize;
            return (int) Math.min(chunkSize, plainSize - start);
        }

        public int encryptedChunkLength(long chunkIndex) {
            return plainChunkLength(chunkIndex) + TAG_BYTES;
        }
    }

    /** Computes exact {@code QENC2} ciphertext size for a given plaintext size and chunk size. */
    public static long chunkedEncryptedSize(long plainSize, int chunkSize) {
        if (plainSize < 0) throw new IllegalArgumentException("plainSize must be >= 0");
        long chunks = plainSize == 0 ? 0L : (plainSize + chunkSize - 1L) / chunkSize;
        return CHUNKED_HEADER_SIZE + plainSize + chunks * TAG_BYTES;
    }

    public static byte[] encodeChunkedHeader(ChunkedHeader header) {
        return ByteBuffer.allocate(CHUNKED_HEADER_SIZE)
                .put(CHUNKED_MAGIC)
                .putInt(header.chunkSize())
                .putLong(header.plainSize())
                .put(header.baseIv())
                .array();
    }

    /** Parses a 29-byte {@code QENC2} header, or returns {@code null} if magic does not match. */
    public static ChunkedHeader parseChunkedHeader(byte[] headerBytes) {
        if (headerBytes == null || headerBytes.length < CHUNKED_HEADER_SIZE) return null;
        for (int i = 0; i < CHUNKED_MAGIC.length; i++) {
            if (headerBytes[i] != CHUNKED_MAGIC[i]) return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(headerBytes, CHUNKED_MAGIC.length, CHUNKED_HEADER_SIZE - CHUNKED_MAGIC.length);
        int chunkSize = buf.getInt();
        long plainSize = buf.getLong();
        byte[] baseIv = new byte[IV_LENGTH];
        buf.get(baseIv);
        if (chunkSize < 1024 || chunkSize > 16 * 1024 * 1024 || plainSize < 0) {
            throw new IllegalStateException("Invalid QENC2 header parameters.");
        }
        return new ChunkedHeader(chunkSize, plainSize, baseIv);
    }

    /** Creates a new streaming {@code InputStream} that encrypts plaintext on the fly in {@code QENC2} format. */
    public InputStream newChunkedEncryptingStream(InputStream plainIn, long plainSize, int chunkSize) {
        byte[] baseIv = new byte[IV_LENGTH];
        RANDOM.nextBytes(baseIv);
        ChunkedHeader header = new ChunkedHeader(chunkSize, plainSize, baseIv);
        byte[] headerBytes = encodeChunkedHeader(header);
        long totalChunks = header.chunkCount();

        return new InputStream() {
            private byte[] currentBuf = headerBytes;
            private int currentPos = 0;
            private long nextChunkIndex = 0;
            private final byte[] plainScratch = new byte[chunkSize];

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                int n = read(one, 0, 1);
                return n == -1 ? -1 : (one[0] & 0xFF);
            }

            @Override
            public int read(byte[] dest, int off, int len) throws IOException {
                if (len == 0) return 0;
                if (!ensureBuffer()) return -1;
                int copy = Math.min(len, currentBuf.length - currentPos);
                System.arraycopy(currentBuf, currentPos, dest, off, copy);
                currentPos += copy;
                return copy;
            }

            private boolean ensureBuffer() throws IOException {
                while (currentBuf == null || currentPos >= currentBuf.length) {
                    if (nextChunkIndex >= totalChunks) {
                        int extra = plainIn.read();
                        if (extra != -1) {
                            throw new IOException("Plaintext stream exceeded declared size.");
                        }
                        currentBuf = null;
                        return false;
                    }
                    int expected = header.plainChunkLength(nextChunkIndex);
                    int filled = readFully(plainIn, plainScratch, expected);
                    if (filled != expected) {
                        throw new IOException("Plaintext stream ended prematurely.");
                    }
                    boolean isLast = (nextChunkIndex == totalChunks - 1);
                    currentBuf = encryptChunk(header, nextChunkIndex, plainScratch, filled, isLast);
                    currentPos = 0;
                    nextChunkIndex++;
                }
                return true;
            }

            @Override
            public void close() throws IOException {
                plainIn.close();
            }
        };
    }

    /** Convenience helper encrypting an in-memory byte array into {@code QENC2} format. */
    public byte[] encryptBytesChunked(byte[] plain, int chunkSize) {
        if (plain == null) return null;
        try (InputStream is = newChunkedEncryptingStream(new java.io.ByteArrayInputStream(plain), plain.length, chunkSize)) {
            return is.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Chunked file encryption failed.", e);
        }
    }

    /**
     * Streams a decrypted byte sub-range from a {@code QENC2} ciphertext stream positioned at
     * {@code header.encryptedChunkOffset(firstChunk)} to {@code out}.
     */
    public void decryptChunkedRangeTo(InputStream cipherIn,
                                      ChunkedHeader header,
                                      long startByte,
                                      long endByte,
                                      OutputStream out) throws IOException {
        if (header.plainSize() == 0 || startByte > endByte) return;
        long firstChunk = startByte / header.chunkSize();
        long lastChunk = endByte / header.chunkSize();
        long totalChunks = header.chunkCount();
        byte[] cipherScratch = new byte[header.chunkSize() + TAG_BYTES];

        for (long idx = firstChunk; idx <= lastChunk; idx++) {
            int expectedCipherLen = header.encryptedChunkLength(idx);
            int filled = readFully(cipherIn, cipherScratch, expectedCipherLen);
            if (filled != expectedCipherLen) {
                throw new IOException("Encrypted chunk " + idx + " is truncated.");
            }
            boolean isLast = (idx == totalChunks - 1);
            byte[] plainChunk = decryptChunk(header, idx, cipherScratch, filled, isLast);
            long chunkStartAbs = idx * (long) header.chunkSize();
            int sliceFrom = (int) Math.max(0L, startByte - chunkStartAbs);
            int sliceTo = (int) Math.min(plainChunk.length, (endByte - chunkStartAbs) + 1L);
            out.write(plainChunk, sliceFrom, sliceTo - sliceFrom);
        }
    }

    private byte[] encryptChunk(ChunkedHeader header, long chunkIndex, byte[] plain, int plainLen, boolean isLast) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, fileKeyV2, new GCMParameterSpec(TAG_BITS, deriveChunkIv(header.baseIv(), chunkIndex)));
            cipher.updateAAD(buildChunkAad(header, chunkIndex, isLast));
            return cipher.doFinal(plain, 0, plainLen);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Chunk encryption failed.", e);
        }
    }

    private byte[] decryptChunk(ChunkedHeader header, long chunkIndex, byte[] cipherBuf, int cipherLen, boolean isLast) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, fileKeyV2, new GCMParameterSpec(TAG_BITS, deriveChunkIv(header.baseIv(), chunkIndex)));
            cipher.updateAAD(buildChunkAad(header, chunkIndex, isLast));
            return cipher.doFinal(cipherBuf, 0, cipherLen);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Chunk decryption failed.", e);
        }
    }

    private static byte[] deriveChunkIv(byte[] baseIv, long chunkIndex) {
        byte[] iv = baseIv.clone();
        for (int i = 0; i < 8; i++) {
            iv[iv.length - 1 - i] ^= (byte) ((chunkIndex >>> (8 * i)) & 0xFF);
        }
        return iv;
    }

    private static byte[] buildChunkAad(ChunkedHeader header, long chunkIndex, boolean isLast) {
        return ByteBuffer.allocate(CHUNKED_AAD_PREFIX.length + 4 + 8 + 8 + 1)
                .put(CHUNKED_AAD_PREFIX)
                .putInt(header.chunkSize())
                .putLong(header.plainSize())
                .putLong(chunkIndex)
                .put((byte) (isLast ? 1 : 0))
                .array();
    }

    private static int readFully(InputStream in, byte[] buf, int targetLen) throws IOException {
        int total = 0;
        while (total < targetLen) {
            int n = in.read(buf, total, targetLen - total);
            if (n == -1) break;
            total += n;
        }
        return total;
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
