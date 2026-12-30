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

import cz.rob24dev.chatapp.server.models.FileType;
import cz.rob24dev.chatapp.server.services.FileService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.UUID;

@RestController
@Slf4j
@RequestMapping("/v1")
public class UploadController {

    private final FileService fileService;

    public UploadController(FileService fileService) {
        this.fileService = fileService;
    }

    @PostMapping("/upload")
    public ResponseEntity<?> uploadFile(@Valid @RequestParam("file") MultipartFile file, @RequestParam("fileType") FileType fileType, @RequestAttribute("authenticatedUserId") UUID userId) {
        if (fileType == FileType.MESSAGE_ATTACHMENT) {
            return ResponseEntity.badRequest().body(Map.of("message", "Pro přílohy v chatu použij endpoint /v1/conversations/{chatId}/attachments."));
        }
        byte[] outputFile;
        outputFile = fileService.validateAndConvert(file, fileType);
        return ResponseEntity.ok(Map.of("url", fileService.uploadFileToMinio(outputFile, userId)));
    }
}