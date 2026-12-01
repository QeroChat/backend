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

import cz.rob24dev.chatapp.server.exceptions.FileUploadFailedException;
import cz.rob24dev.chatapp.server.exceptions.ServerErrorException;
import cz.rob24dev.chatapp.server.models.FileType;
import cz.rob24dev.chatapp.server.models.logs.LogType;
import cz.rob24dev.chatapp.server.repositories.ChatsRepository;
import cz.rob24dev.chatapp.server.repositories.UserRepository;
import cz.rob24dev.chatapp.server.services.tokens.HashManager;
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
    @Value("${qero.uploads.recent-grace-seconds:3600}")
    private long recentUploadGraceSeconds;
    @Value("${qero.uploads.orphan-min-age-seconds:86400}")
    private long orphanMinAgeSeconds;
    private final UserRepository userRepository;
    private final ChatsRepository chatsRepository;
    private final AuditLogsService auditLogsService;

    public FileService(AuditLogsService auditLogsService, UserRepository userRepository, ChatsRepository chatsRepository) {
        this.auditLogsService = auditLogsService;
        this.userRepository = userRepository;
        this.chatsRepository = chatsRepository;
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
            String fileName = HashManager.hash(file);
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
                    UUID.randomUUID().toString(),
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

    private boolean isReferenced(String name) {
        String pattern = "%/" + name;
        return userRepository.countUsingFile(pattern) > 0 || chatsRepository.countUsingIcon(pattern) > 0;
    }

    @Scheduled(cron = "${qero.uploads.sweep-cron:0 0 4 * * *}", zone = "Europe/Prague")
    public void sweepOrphans() {
        Set<String> used = new HashSet<>();
        Stream.of(userRepository.findAllAvatarUrls(), userRepository.findAllBannerUrls(), chatsRepository.findAllIconUrls())
                .flatMap(List::stream)
                .map(FileService::objectName)
                .filter(Objects::nonNull)
                .forEach(used::add);

        ZonedDateTime threshold = ZonedDateTime.now().minusSeconds(orphanMinAgeSeconds);
        int deleted = 0;
        try {
            for (Result<Item> result : minioClient().listObjects(ListObjectsArgs.builder().bucket(BUCKET).recursive(true).build())) {
                Item item = result.get();
                String name = item.objectName();
                if (item.isDir() || !OBJECT_NAME.matcher(name).matches() || used.contains(name)) continue;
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

    static String objectName(String url) {
        if (url == null || !url.contains("/" + BUCKET + "/")) return null;
        String name = url.substring(url.lastIndexOf('/') + 1);
        return OBJECT_NAME.matcher(name).matches() ? name : null;
    }
}
