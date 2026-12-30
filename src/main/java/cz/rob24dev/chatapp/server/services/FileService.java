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

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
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
    private static final Set<String> ALLOWED_ATTACHMENT_TYPES = Set.of(
            "image/jpeg", "image/png", "image/webp", "image/gif",
            "application/pdf", "text/plain", "application/zip",
            "application/x-zip-compressed", "application/json",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "audio/mpeg", "audio/ogg", "audio/mp4", "audio/wav",
            "video/mp4", "video/webm"
    );
    private static final Set<String> BLOCKED_EXTENSIONS = Set.of(
            "html", "htm", "svg", "xml", "js", "mjs", "cjs", "exe", "bat", "cmd", "sh", "ps1", "msi", "apk"
    );
    private static final Pattern ATTACHMENT_OBJECT_NAME = Pattern.compile("^att_[0-9a-f]{32}$");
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

    public record UploadedAttachment(String objectName, String fileName, String contentType, long sizeBytes) {}

    /** Validates, AES-256-GCM encrypts, and uploads a chat attachment to MinIO. */
    public UploadedAttachment uploadEncryptedAttachment(MultipartFile file, UUID requestorId) {
        if (file == null || file.isEmpty()) throw new FileUploadFailedException("Prázdný soubor.");
        if (file.getSize() > maxAttachmentBytes) {
            throw new FileUploadFailedException("Soubor je moc velký (max " + (maxAttachmentBytes / (1024 * 1024)) + " MB).");
        }
        String safeName = sanitizeFileName(file.getOriginalFilename());
        String ext = extractExtension(safeName);
        if (BLOCKED_EXTENSIONS.contains(ext)) {
            throw new FileUploadFailedException("Tento typ souboru není z bezpečnostních důvodů povolen.");
        }
        String contentType = normalizeContentType(file.getContentType());
        if (!ALLOWED_ATTACHMENT_TYPES.contains(contentType)) {
            throw new FileUploadFailedException("Nepodporovaný formát souboru.");
        }
        byte[] plainBytes;
        try {
            plainBytes = file.getBytes();
        } catch (IOException e) {
            throw new FileUploadFailedException("Soubor se nepodařilo načíst.");
        }
        if (contentType.startsWith("image/") && !isValidImageHeader(plainBytes)) {
            throw new FileUploadFailedException("Neplatný obrázek.");
        }

        byte[] encryptedBytes = dataEncryption.encryptBytes(plainBytes);
        String objectName = "att_" + UUID.randomUUID().toString().replace("-", "");
        try {
            minioClient().putObject(
                    PutObjectArgs.builder()
                            .bucket(BUCKET)
                            .object(objectName)
                            .stream(new ByteArrayInputStream(encryptedBytes), (long) encryptedBytes.length, -1L)
                            .contentType("application/octet-stream")
                            .build()
            );
            auditLogsService.log(LogType.FILE_UPLOAD, requestorId, Map.of("attachmentObject", objectName, "sizeBytes", plainBytes.length));
            return new UploadedAttachment(objectName, safeName, contentType, plainBytes.length);
        } catch (MinioException e) {
            log.error("Failed to upload encrypted attachment: {}", e.getMessage());
            throw new ServerErrorException("Při kontaktu s souborovým serverem nastala chyba, zkuste to později.");
        }
    }

    /** Downloads and decrypts a chat attachment from MinIO. */
    public byte[] downloadEncryptedAttachment(String objectName) {
        if (objectName == null || !ATTACHMENT_OBJECT_NAME.matcher(objectName).matches()) {
            throw new FileUploadFailedException("Neplatný identifikátor přílohy.");
        }
        try (InputStream is = minioClient().getObject(
                GetObjectArgs.builder().bucket(BUCKET).object(objectName).build())) {
            byte[] stored = is.readAllBytes();
            return dataEncryption.decryptBytes(stored);
        } catch (MinioException | IOException e) {
            log.error("Failed to download attachment {}: {}", objectName, e.getMessage());
            throw new ServerErrorException("Přílohu se nepodařilo načíst.");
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
        return "image/jpeg".equals(contentType)
                || "image/png".equals(contentType)
                || "image/webp".equals(contentType)
                || "image/gif".equals(contentType);
    }

    private static String normalizeContentType(String raw) {
        if (raw == null) return "";
        String clean = raw.toLowerCase(Locale.ROOT).trim();
        int semi = clean.indexOf(';');
        return semi >= 0 ? clean.substring(0, semi).trim() : clean;
    }

    private static String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) return "soubor";
        String base = raw.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[\\p{Cntrl}\"]", "_").trim();
        if (base.isEmpty()) return "soubor";
        return base.length() > 160 ? base.substring(0, 160) : base;
    }

    private static String extractExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) return "";
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean isValidImageHeader(byte[] bytes) {
        if (bytes == null || bytes.length < 12) return false;
        // JPEG FF D8 FF
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) return true;
        // PNG 89 50 4E 47
        if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47) return true;
        // GIF87a / GIF89a
        if (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8') return true;
        // WEBP RIFF....WEBP
        return bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }

    static String objectName(String url) {
        if (url == null || !url.contains("/" + BUCKET + "/")) return null;
        String name = url.substring(url.lastIndexOf('/') + 1);
        return OBJECT_NAME.matcher(name).matches() ? name : null;
    }
}
