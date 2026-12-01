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

import cz.rob24dev.chatapp.server.models.EmailType;
import cz.rob24dev.chatapp.server.models.User;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
@Slf4j
public class EmailSenderService {

    private final JavaMailSender javaMailSender;

    @Value("${spring.mail.username}")
    private String sender;
    @Value("${application.frontend}")
    private String url;

    public EmailSenderService(JavaMailSender javaMailSender) {
        this.javaMailSender = javaMailSender;
    }

    public void sendEmail(String to, EmailType type, Map<String, Object> metaData) {
        MimeMessage mimeMessage = javaMailSender.createMimeMessage();
        User user = null;
        if(type == EmailType.RESET_PASSWORD || type == EmailType.MAIL_VERIFY) {
            if(metaData.containsKey("user")) user = (User) metaData.get("user");
            else return;
        }

        try {
            String emailTemplate = StreamUtils.copyToString(
                    new ClassPathResource("email/" + type.getFileName()).getInputStream(), StandardCharsets.UTF_8);
            emailTemplate = switch (type) {
                case RESET_PASSWORD -> emailTemplate
                        .replace("{{name}}", HtmlUtils.htmlEscape(user.getName()))
                        .replace("{{resetUrl}}", url + "/?reset=" + metaData.get("token"))
                        .replace("{{expiry}}", "15");
                case MAIL_VERIFY -> emailTemplate
                        .replace("{{name}}", HtmlUtils.htmlEscape(user.getName()))
                        .replace("{{confirmUrl}}", url + "/?confirm-email=" + metaData.get("token"))
                        .replace("{{expiry}}", "30");
                case BETA_VERIFY -> emailTemplate
                        .replace("{{email}}", HtmlUtils.htmlEscape(to));
                case BETA_INVITE -> emailTemplate
                        .replace("{{inviteUrl}}", url + "/?invite=" + metaData.get("token"))
                        .replace("{{expiry}}", String.valueOf(metaData.get("expiry")));
            };
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, "UTF-8");
            helper.setFrom(sender);
            helper.setTo(to);
            helper.setSubject("QeroChat - " + type.getSubject());
            helper.setText(emailTemplate, true);
            javaMailSender.send(mimeMessage);
        } catch (IOException | MessagingException ex) {
            throw new IllegalStateException("Error while mail:" + ex.getMessage(), ex);
        }
    }
}