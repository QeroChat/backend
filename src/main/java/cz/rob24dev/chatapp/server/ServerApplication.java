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

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import javax.imageio.ImageIO;

@EnableScheduling
@SpringBootApplication
public class ServerApplication {

    static void main(String[] args) {
        ImageIO.setUseCache(false);
        SpringApplication.run(ServerApplication.class, args);
    }

}
