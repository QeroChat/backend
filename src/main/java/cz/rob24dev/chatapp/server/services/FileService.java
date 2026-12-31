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
import cz.rob24dev.chatapp.server.exceptions.FileUploadFailedException;
import cz.rob24dev.chatapp.server.exceptions.ServerErrorException;
import cz.rob24dev.chatapp.server.models.FileType;
import cz.rob24dev.chatapp.server.models.conversation.MessageAttachment;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.repositories.ChatsRepository;
import cz.rob24dev.chatapp.server.repositories.MessageAttachmentsRepository;
import cz.rob24dev.chatapp.server.repositories.UserRepository;
import cz.rob24dev.chatapp.server.utils.Utils;
import io.minio.*;
import io.minio.errors.MinioException;
import io.minio.messages.Item;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

@Slf4j
@Service
@Configuration
public class FileService {
    @Value("${minio.access.key}")
    private String accessKey;
    @Value("${minio.secret.key}")
    private String secretKey;
    @Value("${minio.endpoint}")
    private String minioUrl;
    private  final Set<String> ALLOWED_FORMATS = Set.of("PNG", "JPG","JPEG");
    static final String BUCKET = "qero-uploads";
    private static final Pattern OBJECT_NAME = Pattern.compile("^[0-9a-f]{64}$");
    private static final long MAX_IMAGE_UPLOAD_BYTES = 5L * 1024 * 1024;
    private static final Set<String> SAFE_INLINE_IMAGE_TYPES = Set.of(
            "image/jpeg", "image/png", "image/webp", "image/gif"
    );
    private static final Set<String> STREAMABLE_MEDIA_TYPES = Set.of(
            "video/mp4", "video/webm",
            "audio/mpeg", "audio/ogg", "audio/mp4", "audio/wav"
    );
    private static final Set<String> RISKY_EXTENSIONS = Set.of(
            "html", "htm", "xhtml", "shtml", "svg", "xml", "js", "mjs", "cjs", "jse",
            "exe", "bat", "cmd", "sh", "ps1", "msi", "apk", "xapk", "ipa", "dex",
            "jar", "vbs", "scr", "com", "pif", "hta", "lnk", "reg", "wsf", "gadget",
            "cpl", "dll", "sys", "drv", "chm", "docm", "xlsm", "pptm",
            "py", "rb", "pl", "php", "jsp", "asp", "aspx",
            "iso", "img", "vhd", "vhdx",
            "appimage", "deb", "rpm", "dmg", "pkg"
    );
    private static final Pattern WINDOWS_RESERVED_NAME = Pattern.compile(
            "^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?$", Pattern.CASE_INSENSITIVE
    );
    private static final Pattern UNSAFE_FILENAME_CHARS = Pattern.compile(
            "[\\p{Cntrl}\\p{Cf}\"\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF]"
    );
    private static final Pattern ATTACHMENT_OBJECT_NAME = Pattern.compile("^(att|thumb)_[0-9a-f]{32}$");
    private static final int THUMB_MAX_DIMENSION = 480;
    private static final float THUMB_JPEG_QUALITY = 0.80f;
    private static final int MAX_THUMB_SOURCE_DIMENSION = 8192;
    @Value("${qero.uploads.max-attachment-bytes:15728640}")
    private long maxAttachmentBytes;
    @Value("${qero.uploads.recent-grace-seconds:3600}")
    private long recentUploadGraceSeconds;
    @Value("${qero.uploads.orphan-min-age-seconds:86400}")
    private long orphanMinAgeSeconds;
    private final UserRepository userRepository;
    private final ChatsRepository chatsRepository;
    private final MessageAttachmentsRepository attachmentsRepository;
    private final AuditLogsService auditLogsService;
    private final DataEncryption dataEncryption;

    public FileService(AuditLogsService auditLogsService,
                       UserRepository userRepository,
                       ChatsRepository chatsRepository,
                       MessageAttachmentsRepository attachmentsRepository,
                       DataEncryption dataEncryption) {
        this.auditLogsService = auditLogsService;
        this.userRepository = userRepository;
        this.chatsRepository = chatsRepository;
        this.attachmentsRepository = attachmentsRepository;
        this.dataEncryption = dataEncryption;
    }

    @Bean
    public MinioClient minioClient() {
        return MinioClient.builder()
                .endpoint(minioUrl)
                .credentials(accessKey, secretKey)
                .build();
    }

    public byte[] validateAndConvert(MultipartFile file, FileType fileType) {
        if(file.isEmpty()) throw new FileUploadFailedException("Prázdný soubor.");
        if(file.getSize() > MAX_IMAGE_UPLOAD_BYTES) throw new FileUploadFailedException("Soubor je moc velký (max 5 MB).");

        ImageInputStream stream = null;
        ImageReader reader = null;
        try {
            stream = ImageIO.createImageInputStream(file.getInputStream());
            Iterator<ImageReader> readerIterator = ImageIO.getImageReaders(stream);
            if(!readerIterator.hasNext()) throw new FileUploadFailedException("Neplatný soubor");
            reader = readerIterator.next();
            if(!ALLOWED_FORMATS.contains(reader.getFormatName().toUpperCase())) throw new FileUploadFailedException("Neplatný soubor");

            reader.setInput(stream, true, true);
            if(!checkSizeAndRatio(reader, fileType)) throw new FileUploadFailedException("Neplatné rozlišení.");

            BufferedImage bufferedImage = reader.read(0);
            BufferedImage finalImage = new BufferedImage(bufferedImage.getWidth(), bufferedImage.getHeight(), BufferedImage.TYPE_INT_RGB);

            Graphics graphics = finalImage.createGraphics();
            graphics.setColor(new Color(28,24,24));
            graphics.fillRect(0,0, finalImage.getWidth(), finalImage.getHeight());
            graphics.drawImage(bufferedImage, 0,0, null);
            graphics.dispose();

            ByteArrayOutputStream arrayOutputStream = new ByteArrayOutputStream();
            if(!ImageIO.write(finalImage, "jpg", arrayOutputStream)) throw new FileUploadFailedException("Obrázek se nepodařilo převést.");
            return arrayOutputStream.toByteArray();
        } catch (IOException e) {
            throw new FileUploadFailedException("Neplatný obrázek.");
        } finally {
            if(stream != null) {
                try {
                    stream.close();
                } catch (IOException e) {
                    log.error("JPEG writter isn't avaible");
                }
            }
            if(reader != null) reader.dispose();
        }
    }

    private boolean checkSizeAndRatio(ImageReader reader, FileType fileType) {
        int height;
        int width;
        try {
            height = reader.getHeight(0);
            width = reader.getWidth(0);
        } catch (IOException e) {
            throw new FileUploadFailedException("Neplatný obrázek.");
        }
        float aspectRatio  = (float) width / height;

        if (fileType == FileType.BANNER) {
            return (width <= 2000 && height <= 1200
                    && width >= 600 && height >= 150)
                    && ((aspectRatio >= 2.25 && aspectRatio <= 10) || aspectRatio == (float) 16 / 9);
        } else if (fileType == FileType.CHAT_ICON || fileType == FileType.PROFILE_PICTURE) {
            return (width <= 512 && height <= 512
                    && width >= 64 && height >= 64)
                    && aspectRatio >= 1;
        }
        return false;
    }

    public String uploadFileToMinio(byte[] file, UUID requestorId) {
        if (file == null) throw new FileUploadFailedException("Neplatný soubor.");
        try {
            String fileName = Utils.hash(file);
            ByteArrayInputStream inputStream = new ByteArrayInputStream(file);
            long size = file.length;
            minioClient().putObject(
                    PutObjectArgs.builder()
                            .bucket("qero-uploads")
                            .object(fileName)
                            .stream(inputStream, size, -1L)
                            .contentType("image/jpeg")
                            .build());

            auditLogsService.log(
                    LogType.FILE_UPLOAD,
                    requestorId,
                    Map.of(
                            "fileName", fileName
                    )
            );
            return minioUrl + "/qero-uploads/" + fileName;
        } catch (MinioException e) {
            log.error("Failed to upload file: {}", e.getMessage());
            throw new ServerErrorException("Při kontaktu s souborovým serverem nastala chyba, zkuste to později.");
        }
    }

    public String getObjectUrlIfExist(String fileName) {
        try {
            StatObjectResponse statObject =
                    minioClient().statObject(
                            StatObjectArgs.builder()
                                    .bucket("qero-uploads")
                                    .object(fileName).build());
            return minioUrl + "/qero-uploads/" + statObject.object();
        } catch (MinioException ex) {
            return null;
        }
    }

    public boolean checkImage(String url, FileType type) {
        if(url == null) return true;
        if(type == FileType.CHAT_ICON && !url.contains("/")) return true;
        String prefix = minioUrl + "/" + BUCKET + "/";
        if(!url.startsWith(prefix)) return false;
        String name = url.substring(prefix.length());
        if(!OBJECT_NAME.matcher(name).matches()) return false;
        return getObjectUrlIfExist(name) != null;
    }


    public void deleteIfUnusedAfterCommit(String... urls) {
        List<String> names = Stream.of(urls).map(FileService::objectName).filter(Objects::nonNull).distinct().toList();
        if (names.isEmpty()) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    names.forEach(FileService.this::deleteIfUnused);
                }
            });
        } else {
            names.forEach(this::deleteIfUnused);
        }
    }

    private void deleteIfUnused(String name) {
        try {
            if (isReferenced(name)) return;
            ZonedDateTime lastModified = minioClient().statObject(StatObjectArgs.builder().bucket(BUCKET).object(name).build()).lastModified();
            if (lastModified != null && lastModified.isAfter(ZonedDateTime.now().minusSeconds(recentUploadGraceSeconds))) return;
            minioClient().removeObject(RemoveObjectArgs.builder().bucket(BUCKET).object(name).build());
            log.info("Upload: smazán nepoužívaný soubor {}", name);
        } catch (Exception e) {
            log.warn("Upload: soubor {} se nepodařilo smazat: {}", name, e.getMessage());
        }
    }

    public record UploadedAttachment(
            String objectName,
            String fileName,
            String contentType,
            long sizeBytes,
            boolean risky,
            Integer width,
            Integer height,
            String thumbObjectName,
            String thumbContentType
    ) {}

    public record PreparedAttachment(
            String objectName,
            long plainSize,
            byte[] headerPeek,
            DataEncryption.ChunkedHeader chunkedHeader,
            byte[] legacyBytes
    ) {}

    public record ImageThumbnail(int width, int height, byte[] jpegBytes) {}

    /**
     * Validates, sniffs real magic bytes, optionally generates an encrypted thumbnail for inline images,
     * and uploads the attachment using {@code QENC2} chunked AES-256-GCM streaming encryption.
     */
    public UploadedAttachment uploadEncryptedAttachment(MultipartFile file, UUID requestorId) {
        if (file == null || file.isEmpty()) throw new FileUploadFailedException("Prázdný soubor.");
        long plainSize = file.getSize();
        if (plainSize > maxAttachmentBytes) {
            throw new FileUploadFailedException("Soubor je moc velký (max " + (maxAttachmentBytes / (1024 * 1024)) + " MB).");
        }
        String safeName = sanitizeFileName(file.getOriginalFilename());

        byte[] peek;
        try (InputStream rawIn = file.getInputStream()) {
            peek = rawIn.readNBytes(4096);
        } catch (IOException e) {
            throw new FileUploadFailedException("Soubor se nepodařilo načíst.");
        }

        // Derive content type strictly from file magic bytes — never trust the client-supplied
        // Content-Type header or file extension (e.g. an .exe renamed to .jpg).
        boolean risky = isRiskyFile(safeName) || isRiskyContent(peek);
        String contentType = risky ? "application/octet-stream" : detectContentType(peek);
        String objectName = "att_" + UUID.randomUUID().toString().replace("-", "");

        Integer width = null;
        Integer height = null;
        String thumbObjectName = null;
        String thumbContentType = null;

        try {
            if (!risky && SAFE_INLINE_IMAGE_TYPES.contains(contentType)) {
                // Only inline images are read once into memory so we can inspect dimensions and build a thumbnail.
                byte[] plainBytes = file.getBytes();
                plainSize = plainBytes.length;
                if (isRiskyContent(plainBytes)) {
                    risky = true;
                    contentType = "application/octet-stream";
                } else {
                    ImageThumbnail thumb = createImageThumbnail(plainBytes);
                    if (thumb != null) {
                        width = thumb.width();
                        height = thumb.height();
                        if (thumb.jpegBytes() != null && thumb.jpegBytes().length > 0) {
                            thumbObjectName = "thumb_" + UUID.randomUUID().toString().replace("-", "");
                            thumbContentType = "image/jpeg";
                            byte[] encThumb = dataEncryption.encryptBytesChunked(thumb.jpegBytes(), DataEncryption.DEFAULT_CHUNK_SIZE);
                            minioClient().putObject(
                                    PutObjectArgs.builder()
                                            .bucket(BUCKET)
                                            .object(thumbObjectName)
                                            .stream(new ByteArrayInputStream(encThumb), (long) encThumb.length, -1L)
                                            .contentType("application/octet-stream")
                                            .build()
                            );
                        }
                    }
                }
                long encSize = DataEncryption.chunkedEncryptedSize(plainSize, DataEncryption.DEFAULT_CHUNK_SIZE);
                try (InputStream encStream = dataEncryption.newChunkedEncryptingStream(
                        new ByteArrayInputStream(plainBytes), plainSize, DataEncryption.DEFAULT_CHUNK_SIZE)) {
                    minioClient().putObject(
                            PutObjectArgs.builder()
                                    .bucket(BUCKET)
                                    .object(objectName)
                                    .stream(encStream, encSize, -1L)
                                    .contentType("application/octet-stream")
                                    .build()
                    );
                }
            } else {
                // Non-image attachments stream straight from multipart input through QENC2 into MinIO with constant heap usage.
                long encSize = DataEncryption.chunkedEncryptedSize(plainSize, DataEncryption.DEFAULT_CHUNK_SIZE);
                try (InputStream rawIn = file.getInputStream();
                     InputStream encStream = dataEncryption.newChunkedEncryptingStream(
                             rawIn, plainSize, DataEncryption.DEFAULT_CHUNK_SIZE)) {
                    minioClient().putObject(
                            PutObjectArgs.builder()
                                    .bucket(BUCKET)
                                    .object(objectName)
                                    .stream(encStream, encSize, -1L)
                                    .contentType("application/octet-stream")
                                    .build()
                    );
                }
            }

            auditLogsService.log(LogType.FILE_UPLOAD, requestorId, Map.of(
                    "attachmentObject", objectName,
                    "sizeBytes", plainSize,
                    "risky", risky,
                    "hasThumb", thumbObjectName != null
            ));
            return new UploadedAttachment(objectName, safeName, contentType, plainSize, risky, width, height, thumbObjectName, thumbContentType);
        } catch (MinioException e) {
            log.error("Failed to upload encrypted attachment: {}", e.getMessage());
            if (thumbObjectName != null) {
                deleteAttachmentObjectsAfterCommit(List.of(thumbObjectName));
            }
            throw new ServerErrorException("Při kontaktu s souborovým serverem nastala chyba, zkuste to později.");
        } catch (IOException e) {
            log.error("Failed to stream attachment upload: {}", e.getMessage());
            throw new FileUploadFailedException("Soubor se nepodařilo načíst.");
        }
    }

    /**
     * Reads only the leading header bytes to detect {@code QENC2} chunked attachments for true
     * constant-memory HTTP Range streaming, falling back cleanly for legacy {@code QENC1}/plaintext blobs.
     */
    public PreparedAttachment prepareAttachment(String objectName) {
        if (objectName == null || !ATTACHMENT_OBJECT_NAME.matcher(objectName).matches()) {
            throw new FileUploadFailedException("Neplatný identifikátor přílohy.");
        }
        try {
            byte[] headerBytes;
            try (InputStream hdrIn = minioClient().getObject(
                    GetObjectArgs.builder()
                            .bucket(BUCKET)
                            .object(objectName)
                            .offset(0L)
                            .length((long) DataEncryption.CHUNKED_HEADER_SIZE)
                            .build())) {
                headerBytes = hdrIn.readAllBytes();
            }
            DataEncryption.ChunkedHeader header = DataEncryption.parseChunkedHeader(headerBytes);
            if (header != null) {
                byte[] peek = new byte[0];
                if (header.plainSize() > 0) {
                    long peekLen = Math.min(header.plainSize(), 512L);
                    ByteArrayOutputStream peekOut = new ByteArrayOutputStream((int) peekLen);
                    streamChunkedRange(objectName, header, 0L, peekLen - 1L, peekOut);
                    peek = peekOut.toByteArray();
                }
                return new PreparedAttachment(objectName, header.plainSize(), peek, header, null);
            }
            byte[] legacy = downloadEncryptedAttachment(objectName);
            byte[] peek = legacy.length > 512 ? Arrays.copyOf(legacy, 512) : legacy;
            return new PreparedAttachment(objectName, legacy.length, peek, null, legacy);
        } catch (MinioException | IOException e) {
            log.error("Failed to prepare attachment {}: {}", objectName, e.getMessage());
            throw new ServerErrorException("Přílohu se nepodařilo načíst.");
        }
    }

    /** Streams only the encrypted {@code QENC2} chunks covering {@code [startByte, endByte]} from MinIO. */
    public void streamChunkedRange(String objectName,
                                   DataEncryption.ChunkedHeader header,
                                   long startByte,
                                   long endByte,
                                   OutputStream out) throws IOException {
        if (header.plainSize() == 0 || startByte > endByte) return;
        long firstChunk = startByte / header.chunkSize();
        long lastChunk = endByte / header.chunkSize();
        long cipherOffset = header.encryptedChunkOffset(firstChunk);
        long cipherLength = 0L;
        for (long i = firstChunk; i <= lastChunk; i++) {
            cipherLength += header.encryptedChunkLength(i);
        }
        try (InputStream cipherIn = minioClient().getObject(
                GetObjectArgs.builder()
                        .bucket(BUCKET)
                        .object(objectName)
                        .offset(cipherOffset)
                        .length(cipherLength)
                        .build())) {
            dataEncryption.decryptChunkedRangeTo(cipherIn, header, startByte, endByte, out);
        } catch (MinioException e) {
            throw new IOException("MinIO range read failed for " + objectName, e);
        }
    }

    /** Downloads and decrypts a chat attachment from MinIO ({@code QENC2}, {@code QENC1}, or legacy plaintext). */
    public byte[] downloadEncryptedAttachment(String objectName) {
        if (objectName == null || !ATTACHMENT_OBJECT_NAME.matcher(objectName).matches()) {
            throw new FileUploadFailedException("Neplatný identifikátor přílohy.");
        }
        try (InputStream is = minioClient().getObject(
                GetObjectArgs.builder().bucket(BUCKET).object(objectName).build())) {
            byte[] stored = is.readAllBytes();
            DataEncryption.ChunkedHeader header = DataEncryption.parseChunkedHeader(stored);
            if (header != null) {
                if (header.plainSize() == 0) return new byte[0];
                ByteArrayOutputStream out = new ByteArrayOutputStream((int) header.plainSize());
                ByteArrayInputStream cipherBody = new ByteArrayInputStream(
                        stored,
                        DataEncryption.CHUNKED_HEADER_SIZE,
                        stored.length - DataEncryption.CHUNKED_HEADER_SIZE
                );
                dataEncryption.decryptChunkedRangeTo(cipherBody, header, 0L, header.plainSize() - 1L, out);
                return out.toByteArray();
            }
            return dataEncryption.decryptBytes(stored);
        } catch (MinioException | IOException e) {
            log.error("Failed to download attachment {}: {}", objectName, e.getMessage());
            throw new ServerErrorException("Přílohu se nepodařilo načíst.");
        }
    }

    /** Reads image dimensions and builds a small JPEG thumbnail (max 480px) without risking decompression bombs. */
    public static ImageThumbnail createImageThumbnail(byte[] imageBytes) {
        if (imageBytes == null || imageBytes.length < 8) return null;
        ImageInputStream iis = null;
        ImageReader reader = null;
        try {
            iis = ImageIO.createImageInputStream(new ByteArrayInputStream(imageBytes));
            if (iis == null) return null;
            Iterator<ImageReader> it = ImageIO.getImageReaders(iis);
            if (!it.hasNext()) return null;
            reader = it.next();
            reader.setInput(iis, true, true);
            int origW = reader.getWidth(0);
            int origH = reader.getHeight(0);
            if (origW <= 0 || origH <= 0) return null;
            if (origW > MAX_THUMB_SOURCE_DIMENSION || origH > MAX_THUMB_SOURCE_DIMENSION) {
                return new ImageThumbnail(origW, origH, null);
            }
            BufferedImage src = reader.read(0);
            if (src == null) return new ImageThumbnail(origW, origH, null);

            float scale = Math.min(1f, (float) THUMB_MAX_DIMENSION / Math.max(origW, origH));
            int dstW = Math.max(1, Math.round(origW * scale));
            int dstH = Math.max(1, Math.round(origH * scale));
            BufferedImage thumb = new BufferedImage(dstW, dstH, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = thumb.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setColor(new Color(28, 28, 32));
            g.fillRect(0, 0, dstW, dstH);
            g.drawImage(src, 0, 0, dstW, dstH, null);
            g.dispose();

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) {
                return new ImageThumbnail(origW, origH, null);
            }
            ImageWriter writer = writers.next();
            try (ImageOutputStream ios = ImageIO.createImageOutputStream(baos)) {
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(THUMB_JPEG_QUALITY);
                }
                writer.write(null, new IIOImage(thumb, null, null), param);
            } finally {
                writer.dispose();
            }
            return new ImageThumbnail(origW, origH, baos.toByteArray());
        } catch (Exception e) {
            return null;
        } finally {
            if (reader != null) reader.dispose();
            if (iis != null) {
                try { iis.close(); } catch (IOException ignored) {}
            }
        }
    }

    public void deleteAttachmentObjectsAfterCommit(Collection<String> objectNames) {
        List<String> valid = objectNames == null ? List.of() : objectNames.stream()
                .filter(n -> n != null && ATTACHMENT_OBJECT_NAME.matcher(n).matches())
                .distinct()
                .toList();
        if (valid.isEmpty()) return;
        Runnable task = () -> valid.forEach(name -> {
            try {
                minioClient().removeObject(RemoveObjectArgs.builder().bucket(BUCKET).object(name).build());
            } catch (Exception e) {
                log.warn("Attachment {} could not be deleted: {}", name, e.getMessage());
            }
        });
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private boolean isReferenced(String name) {
        if (ATTACHMENT_OBJECT_NAME.matcher(name).matches()) {
            return attachmentsRepository.countByObjectName(name) > 0;
        }
        String pattern = "%/" + name;
        return userRepository.countUsingFile(pattern) > 0 || chatsRepository.countUsingIcon(pattern) > 0;
    }

    @Scheduled(cron = "${qero.uploads.sweep-cron:0 0 4 * * *}", zone = "Europe/Prague")
    public void sweepOrphans() {
        List<MessageAttachment> staleUnlinked = attachmentsRepository
                .findByMessageIsNullAndCreatedAtBefore(LocalDateTime.now().minusSeconds(orphanMinAgeSeconds));
        if (!staleUnlinked.isEmpty()) {
            attachmentsRepository.deleteAll(staleUnlinked);
            log.info("Removed {} stale unlinked attachment records", staleUnlinked.size());
        }

        Set<String> used = new HashSet<>();
        Stream.of(userRepository.findAllAvatarUrls(), userRepository.findAllBannerUrls(), chatsRepository.findAllIconUrls())
                .flatMap(List::stream)
                .map(FileService::objectName)
                .filter(Objects::nonNull)
                .forEach(used::add);
        used.addAll(attachmentsRepository.findAllObjectNames());
        used.addAll(attachmentsRepository.findAllThumbObjectNames());

        ZonedDateTime threshold = ZonedDateTime.now().minusSeconds(orphanMinAgeSeconds);
        int deleted = 0;
        try {
            for (Result<Item> result : minioClient().listObjects(ListObjectsArgs.builder().bucket(BUCKET).recursive(true).build())) {
                Item item = result.get();
                String name = item.objectName();
                boolean knownName = OBJECT_NAME.matcher(name).matches() || ATTACHMENT_OBJECT_NAME.matcher(name).matches();
                if (item.isDir() || !knownName || used.contains(name)) continue;
                if (item.lastModified() == null || item.lastModified().isAfter(threshold)) continue;
                if (isReferenced(name)) continue;
                minioClient().removeObject(RemoveObjectArgs.builder().bucket(BUCKET).object(name).build());
                deleted++;
            }
        } catch (Exception e) {
            log.warn("File cleanup was interrupted: {}", e.getMessage());
        }
        if (deleted > 0) log.info("The cleanup deleted {} unused files", deleted);
    }

    public static boolean isSafeInlineImage(String contentType) {
        return contentType != null && SAFE_INLINE_IMAGE_TYPES.contains(normalizeContentType(contentType));
    }

    public static boolean isStreamableMedia(String contentType) {
        return contentType != null && STREAMABLE_MEDIA_TYPES.contains(normalizeContentType(contentType));
    }

    public static boolean isRiskyFile(String fileName) {
        if (fileName == null || fileName.isBlank()) return false;
        return RISKY_EXTENSIONS.contains(extractExtension(fileName));
    }

    /** Detects executable, script, or active-markup magic bytes regardless of extension or MIME header. */
    public static boolean isRiskyContent(byte[] bytes) {
        if (bytes == null || bytes.length < 2) return false;
        int b0 = bytes[0] & 0xFF;
        int b1 = bytes[1] & 0xFF;
        // Windows / DOS PE executable ("MZ")
        if (b0 == 'M' && b1 == 'Z') return true;
        // Script shebang ("#!")
        if (b0 == '#' && b1 == '!') return true;
        if (bytes.length >= 4) {
            int b2 = bytes[2] & 0xFF;
            int b3 = bytes[3] & 0xFF;
            // Linux ELF binary
            if (b0 == 0x7F && b1 == 'E' && b2 == 'L' && b3 == 'F') return true;
            // Mach-O / Java class / Fat binary
            if ((b0 == 0xFE && b1 == 0xED && b2 == 0xFA && (b3 == 0xCE || b3 == 0xCF))
                    || ((b0 == 0xCE || b0 == 0xCF) && b1 == 0xFA && b2 == 0xED && b3 == 0xFE)
                    || (b0 == 0xCA && b1 == 0xFE && b2 == 0xBA && b3 == 0xBE)) {
                return true;
            }
        }
        // Active web/XML markup disguised with a harmless extension
        int headLen = Math.min(bytes.length, 512);
        String head = new String(bytes, 0, headLen, java.nio.charset.StandardCharsets.UTF_8)
                .replace("\uFEFF", "")
                .stripLeading()
                .toLowerCase(Locale.ROOT);
        return head.startsWith("<svg")
                || head.startsWith("<!doctype html")
                || head.startsWith("<html")
                || head.startsWith("<script")
                || head.startsWith("<?xml");
    }

    /** Identifies safe MIME types purely from file magic bytes; defaults to application/octet-stream. */
    public static String detectContentType(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return "application/octet-stream";
        if (isRiskyContent(bytes)) return "application/octet-stream";

        int b0 = bytes[0] & 0xFF;
        int b1 = bytes[1] & 0xFF;
        int b2 = bytes[2] & 0xFF;
        int b3 = bytes[3] & 0xFF;

        // JPEG: FF D8 FF
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return "image/jpeg";
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.length >= 8 && b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47
                && (bytes[4] & 0xFF) == 0x0D && (bytes[5] & 0xFF) == 0x0A
                && (bytes[6] & 0xFF) == 0x1A && (bytes[7] & 0xFF) == 0x0A) {
            return "image/png";
        }
        // GIF: GIF87a / GIF89a
        if (bytes.length >= 6 && b0 == 'G' && b1 == 'I' && b2 == 'F' && b3 == '8'
                && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a') {
            return "image/gif";
        }
        // RIFF container: WEBP / WAVE
        if (bytes.length >= 12 && b0 == 'R' && b1 == 'I' && b2 == 'F' && b3 == 'F') {
            if (bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') return "image/webp";
            if (bytes[8] == 'W' && bytes[9] == 'A' && bytes[10] == 'V' && bytes[11] == 'E') return "audio/wav";
        }
        // PDF: %PDF-
        if (bytes.length >= 5 && b0 == '%' && b1 == 'P' && b2 == 'D' && b3 == 'F' && bytes[4] == '-') {
            return "application/pdf";
        }
        // ISO BMFF (MP4 / M4A): ....ftyp<brand>
        if (bytes.length >= 12 && bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') {
            String brand = new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII);
            if (brand.equals("M4A ") || brand.equals("M4B ") || brand.equals("M4P ") || brand.equals("mp4a")) {
                return "audio/mp4";
            }
            return "video/mp4";
        }
        // WebM (EBML header containing "webm" doctype)
        if (b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3) {
            int scanLen = Math.min(bytes.length, 64);
            String ebmlHead = new String(bytes, 0, scanLen, java.nio.charset.StandardCharsets.ISO_8859_1)
                    .toLowerCase(Locale.ROOT);
            if (ebmlHead.contains("webm")) return "video/webm";
        }
        // OGG: OggS
        if (b0 == 'O' && b1 == 'g' && b2 == 'g' && b3 == 'S') return "audio/ogg";
        // MP3: ID3 tag or MPEG audio frame sync
        if ((b0 == 'I' && b1 == 'D' && b2 == '3')
                || (b0 == 0xFF && (b1 & 0xE0) == 0xE0 && (b1 & 0x18) != 0x08 && (b1 & 0x06) != 0x00)) {
            return "audio/mpeg";
        }
        return "application/octet-stream";
    }

    private static String normalizeContentType(String raw) {
        if (raw == null) return "";
        String clean = raw.toLowerCase(Locale.ROOT).trim();
        int semi = clean.indexOf(';');
        return semi >= 0 ? clean.substring(0, semi).trim() : clean;
    }

    public static String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) return "soubor";
        String base = raw.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        // Strip control chars, quotes, and invisible/bidi Unicode overrides (e.g. RTLO spoofing).
        base = UNSAFE_FILENAME_CHARS.matcher(base).replaceAll("").trim();
        // Strip trailing dots/spaces so names like "setup.exe." cannot hide their extension.
        base = base.replaceAll("[. ]+$", "").trim();
        if (base.isEmpty() || base.replace(".", "").isEmpty()) return "soubor";
        if (WINDOWS_RESERVED_NAME.matcher(base).matches()) {
            base = "_" + base;
        }
        if (base.length() > 160) {
            int dot = base.lastIndexOf('.');
            if (dot > 0 && base.length() - dot <= 16) {
                String ext = base.substring(dot);
                base = base.substring(0, 160 - ext.length()) + ext;
            } else {
                base = base.substring(0, 160);
            }
        }
        return base;
    }

    private static String extractExtension(String fileName) {
        String trimmed = fileName.replaceAll("[. ]+$", "");
        int dot = trimmed.lastIndexOf('.');
        if (dot < 0 || dot == trimmed.length() - 1) return "";
        return trimmed.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    static String objectName(String url) {
        if (url == null || !url.contains("/" + BUCKET + "/")) return null;
        String name = url.substring(url.lastIndexOf('/') + 1);
        return OBJECT_NAME.matcher(name).matches() ? name : null;
    }
}
