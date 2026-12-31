/*
 *
 * Copyright (c) 2026 Robert Darvaš.
 * Licensed under the PolyForm Shield License 1.0.0. See LICENSE.md.
 *
 * Part of the QeroChat project.
 * Written by Rob24Dev <https://github.com/Rob24Dev>
 *
 */

package cz.rob24dev.chatapp.server;

import cz.rob24dev.chatapp.server.config.DataEncryption;
import cz.rob24dev.chatapp.server.exceptions.BadRequestException;
import cz.rob24dev.chatapp.server.services.FileService;
import cz.rob24dev.chatapp.server.services.MessageReactionService;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class EnhancementsUnitTests {

    private static byte[] randomKeyBytes() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    @Test
    void dataEncryptionRoundTripsV2AndDecryptsLegacyV1() throws Exception {
        byte[] keyBytes = randomKeyBytes();
        String b64Key = Base64.getEncoder().encodeToString(keyBytes);
        DataEncryption crypto = new DataEncryption(b64Key);

        String cipherV2 = crypto.encrypt("Ahoj světe 🔐");
        assertTrue(cipherV2.startsWith("v2:"));
        assertTrue(crypto.isEncryptedV2(cipherV2));
        assertEquals("Ahoj světe 🔐", crypto.decrypt(cipherV2));

        // Ensure random IV yields distinct ciphertexts for identical input
        assertNotEquals(cipherV2, crypto.encrypt("Ahoj světe 🔐"));

        // Legacy plaintext passes through cleanly
        assertEquals("legacy@example.com", crypto.decrypt("legacy@example.com"));

        // Simulate legacy v1 ciphertext created directly with master key
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher legacy = Cipher.getInstance("AES/GCM/NoPadding");
        legacy.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
        byte[] legacyCt = legacy.doFinal("stará zpráva".getBytes(StandardCharsets.UTF_8));
        String storedV1 = "v1:" + Base64.getEncoder().encodeToString(
                ByteBuffer.allocate(iv.length + legacyCt.length).put(iv).put(legacyCt).array()
        );
        assertEquals("stará zpráva", crypto.decrypt(storedV1));
    }

    @Test
    void binaryAttachmentEncryptionDetectsTampering() {
        DataEncryption crypto = new DataEncryption(Base64.getEncoder().encodeToString(randomKeyBytes()));
        byte[] payload = "secret pdf content".getBytes(StandardCharsets.UTF_8);

        byte[] enc = crypto.encryptBytes(payload);
        assertTrue(crypto.hasFileMagic(enc));
        assertArrayEquals(payload, crypto.decryptBytes(enc));

        byte[] tampered = enc.clone();
        tampered[tampered.length - 1] ^= 0x01;
        assertThrows(IllegalStateException.class, () -> crypto.decryptBytes(tampered));

        // Non-encrypted legacy blob passes through
        assertArrayEquals(payload, crypto.decryptBytes(payload));
    }

    @Test
    void blindIndexAndHmacHelpersWorkDeterministically() {
        DataEncryption crypto = new DataEncryption(Base64.getEncoder().encodeToString(randomKeyBytes()));
        String h1 = crypto.blindIndex("user-email", "alice@example.com");
        String h2 = crypto.blindIndex("user-email", "alice@example.com");
        String h3 = crypto.blindIndex("beta-email", "alice@example.com");

        assertEquals(64, h1.length());
        assertEquals(h1, h2);
        assertNotEquals(h1, h3);

        byte[] body = "{\"hello\":\"world\"}".getBytes(StandardCharsets.UTF_8);
        String sig = DataEncryption.hmacSha256Hex("top-secret", body);
        assertNotNull(sig);
        assertTrue(DataEncryption.constantTimeEquals(sig, DataEncryption.hmacSha256Hex("top-secret", body)));
        assertFalse(DataEncryption.constantTimeEquals(sig, "deadbeef"));
    }

    @Test
    void emojiValidationAcceptsValidAndRejectsInvalid() {
        assertEquals("👍", MessageReactionService.normalizeAndValidateEmoji("👍"));
        assertEquals("❤️", MessageReactionService.normalizeAndValidateEmoji(" ❤️ "));
        assertThrows(BadRequestException.class, () -> MessageReactionService.normalizeAndValidateEmoji("   "));
        assertThrows(BadRequestException.class, () -> MessageReactionService.normalizeAndValidateEmoji("a b"));
        assertThrows(BadRequestException.class, () -> MessageReactionService.normalizeAndValidateEmoji("x".repeat(33)));
    }

    @Test
    void safeInlineImageAllowlist() {
        assertTrue(FileService.isSafeInlineImage("image/jpeg"));
        assertTrue(FileService.isSafeInlineImage("image/png"));
        assertTrue(FileService.isSafeInlineImage("image/webp"));
        assertTrue(FileService.isSafeInlineImage("image/gif"));
        assertFalse(FileService.isSafeInlineImage("image/svg+xml"));
        assertFalse(FileService.isSafeInlineImage("text/html"));
        assertFalse(FileService.isSafeInlineImage("application/pdf"));
        assertTrue(FileService.isStreamableMedia("video/mp4"));
        assertTrue(FileService.isStreamableMedia("video/webm"));
        assertTrue(FileService.isStreamableMedia("audio/mpeg"));
        assertFalse(FileService.isStreamableMedia("application/octet-stream"));
        assertTrue(FileService.isRiskyFile("setup.exe"));
        assertTrue(FileService.isRiskyFile("app.apk"));
        assertTrue(FileService.isRiskyFile("page.html"));
        assertFalse(FileService.isRiskyFile("clip.mp4"));
        assertFalse(FileService.isRiskyFile("notes.pdf"));
    }

    @Test
    void magicByteDetectionIgnoresSpoofedNamesAndFlagsRiskyBinaries() {
        // PE/EXE disguised as photo.jpg
        byte[] fakeJpgExe = new byte[]{'M', 'Z', (byte) 0x90, 0x00, 0x03, 0x00, 0x00, 0x00, 0x04, 0x00, 0x00, 0x00};
        assertTrue(FileService.isRiskyContent(fakeJpgExe));
        assertEquals("application/octet-stream", FileService.detectContentType(fakeJpgExe));

        // ELF binary disguised as clip.mp4
        byte[] fakeMp4Elf = new byte[]{0x7F, 'E', 'L', 'F', 0x02, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00};
        assertTrue(FileService.isRiskyContent(fakeMp4Elf));
        assertEquals("application/octet-stream", FileService.detectContentType(fakeMp4Elf));

        // Shebang script disguised as notes.txt
        byte[] shebang = "#!/bin/sh\necho pwn\n".getBytes(StandardCharsets.UTF_8);
        assertTrue(FileService.isRiskyContent(shebang));
        assertEquals("application/octet-stream", FileService.detectContentType(shebang));

        // SVG/HTML active markup disguised as image.png
        byte[] svg = "  <svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(StandardCharsets.UTF_8);
        assertTrue(FileService.isRiskyContent(svg));
        assertEquals("application/octet-stream", FileService.detectContentType(svg));

        // Legitimate magic bytes
        byte[] jpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
        assertFalse(FileService.isRiskyContent(jpeg));
        assertEquals("image/jpeg", FileService.detectContentType(jpeg));

        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00};
        assertEquals("image/png", FileService.detectContentType(png));

        byte[] gif = "GIF89a\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("image/gif", FileService.detectContentType(gif));

        byte[] webp = "RIFF\u0000\u0000\u0000\u0000WEBP".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("image/webp", FileService.detectContentType(webp));

        byte[] wav = "RIFF\u0000\u0000\u0000\u0000WAVE".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("audio/wav", FileService.detectContentType(wav));

        byte[] mp4 = new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        assertEquals("video/mp4", FileService.detectContentType(mp4));

        byte[] m4a = new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'M', '4', 'A', ' '};
        assertEquals("audio/mp4", FileService.detectContentType(m4a));

        byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        assertEquals("application/pdf", FileService.detectContentType(pdf));

        byte[] mp3 = new byte[]{'I', 'D', '3', 0x04, 0x00, 0x00};
        assertEquals("audio/mpeg", FileService.detectContentType(mp3));

        byte[] ogg = "OggS\u0000\u0002".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("audio/ogg", FileService.detectContentType(ogg));

        // Note: arbitrary unknown binary returns safe octet-stream
        byte[] unknown = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05};
        assertEquals("application/octet-stream", FileService.detectContentType(unknown));
    }

    @Test
    void filenameSanitizationBlocksBidiTrailingDotsAndReservedNames() {
        // RTLO spoofing and zero-width characters stripped
        assertEquals("photogpj.exe", FileService.sanitizeFileName("photo\u202Egpj.exe"));
        assertEquals("notes.txt", FileService.sanitizeFileName("no\u200Btes\uFEFF.txt"));

        // Trailing dots/spaces stripped so extensions cannot be hidden
        assertEquals("setup.exe", FileService.sanitizeFileName("setup.exe... "));
        assertTrue(FileService.isRiskyFile("setup.exe."));
        assertTrue(FileService.isRiskyFile("setup.exe   "));

        // Path traversal stripped to basename
        assertEquals("passwd", FileService.sanitizeFileName("../../etc/passwd"));
        assertEquals("evil.exe", FileService.sanitizeFileName("C:\\temp\\evil.exe"));

        // Windows reserved names prefixed
        assertEquals("_CON.txt", FileService.sanitizeFileName("CON.txt"));
        assertEquals("_nul", FileService.sanitizeFileName("nul"));

        // Newly added risky extensions flagged
        assertTrue(FileService.isRiskyFile("run.hta"));
        assertTrue(FileService.isRiskyFile("shortcut.lnk"));
        assertTrue(FileService.isRiskyFile("macro.xlsm"));
        assertTrue(FileService.isRiskyFile("page.xhtml"));
        assertTrue(FileService.isRiskyFile("bundle.xapk"));
        assertTrue(FileService.isRiskyFile("disk.iso"));

        // Long filename keeps its extension
        String longName = "a".repeat(200) + ".exe";
        String sanitizedLong = FileService.sanitizeFileName(longName);
        assertEquals(160, sanitizedLong.length());
        assertTrue(sanitizedLong.endsWith(".exe"));
        assertTrue(FileService.isRiskyFile(sanitizedLong));
    }

    @Test
    void qenc2ChunkedStreamingRoundTripsRangesAndDetectsTampering() throws Exception {
        DataEncryption crypto = new DataEncryption(Base64.getEncoder().encodeToString(randomKeyBytes()));
        int chunkSize = 1024;
        byte[] payload = new byte[chunkSize * 2 + 317];
        new SecureRandom().nextBytes(payload);

        byte[] encrypted = crypto.encryptBytesChunked(payload, chunkSize);
        assertEquals(DataEncryption.chunkedEncryptedSize(payload.length, chunkSize), encrypted.length);

        DataEncryption.ChunkedHeader header = DataEncryption.parseChunkedHeader(encrypted);
        assertNotNull(header);
        assertEquals(chunkSize, header.chunkSize());
        assertEquals(payload.length, header.plainSize());
        assertEquals(3L, header.chunkCount());

        // Full decrypt
        java.io.ByteArrayOutputStream fullOut = new java.io.ByteArrayOutputStream();
        crypto.decryptChunkedRangeTo(
                new java.io.ByteArrayInputStream(encrypted, DataEncryption.CHUNKED_HEADER_SIZE, encrypted.length - DataEncryption.CHUNKED_HEADER_SIZE),
                header, 0L, payload.length - 1L, fullOut
        );
        assertArrayEquals(payload, fullOut.toByteArray());

        // Cross-chunk HTTP Range slice spanning chunk 0 -> chunk 2
        int start = chunkSize - 100;
        int end = chunkSize * 2 + 50;
        java.io.ByteArrayOutputStream rangeOut = new java.io.ByteArrayOutputStream();
        crypto.decryptChunkedRangeTo(
                new java.io.ByteArrayInputStream(encrypted, DataEncryption.CHUNKED_HEADER_SIZE, encrypted.length - DataEncryption.CHUNKED_HEADER_SIZE),
                header, start, end, rangeOut
        );
        assertArrayEquals(java.util.Arrays.copyOfRange(payload, start, end + 1), rangeOut.toByteArray());

        // Single-chunk middle slice using exact chunk offset (mirrors MinIO offset read)
        long midOffset = header.encryptedChunkOffset(1);
        java.io.ByteArrayOutputStream midOut = new java.io.ByteArrayOutputStream();
        crypto.decryptChunkedRangeTo(
                new java.io.ByteArrayInputStream(encrypted, (int) midOffset, header.encryptedChunkLength(1)),
                header, chunkSize + 10L, chunkSize + 129L, midOut
        );
        assertArrayEquals(java.util.Arrays.copyOfRange(payload, chunkSize + 10, chunkSize + 130), midOut.toByteArray());

        // Tampering with ciphertext in chunk 1 fails GCM verification
        byte[] tampered = encrypted.clone();
        tampered[(int) header.encryptedChunkOffset(1) + 5] ^= 0x40;
        assertThrows(IllegalStateException.class, () -> {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            crypto.decryptChunkedRangeTo(
                    new java.io.ByteArrayInputStream(tampered, (int) midOffset, header.encryptedChunkLength(1)),
                    header, chunkSize, chunkSize + 50L, out
            );
        });

        // Swapping chunk 0 ciphertext into chunk 1 position fails AAD/IV verification
        byte[] swapped = encrypted.clone();
        System.arraycopy(encrypted, (int) header.encryptedChunkOffset(0), swapped, (int) header.encryptedChunkOffset(1), header.encryptedChunkLength(0));
        assertThrows(IllegalStateException.class, () -> {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            crypto.decryptChunkedRangeTo(
                    new java.io.ByteArrayInputStream(swapped, (int) midOffset, header.encryptedChunkLength(1)),
                    header, chunkSize, chunkSize + 50L, out
            );
        });
    }

    @Test
    void imageThumbnailExtractsDimensionsAndResizesToMax480() throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(1200, 600, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream srcOut = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", srcOut);

        FileService.ImageThumbnail thumb = FileService.createImageThumbnail(srcOut.toByteArray());
        assertNotNull(thumb);
        assertEquals(1200, thumb.width());
        assertEquals(600, thumb.height());
        assertNotNull(thumb.jpegBytes());
        assertEquals("image/jpeg", FileService.detectContentType(thumb.jpegBytes()));

        java.awt.image.BufferedImage decodedThumb = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(thumb.jpegBytes()));
        assertNotNull(decodedThumb);
        assertEquals(480, decodedThumb.getWidth());
        assertEquals(240, decodedThumb.getHeight());
    }
}
