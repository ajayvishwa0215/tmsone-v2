package com.tmsone.platform;

import com.tmsone.platform.release.ReleaseCommands;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class TmsOneApplication {
    public static void main(String[] args) {
        if (ReleaseCommands.run(args)) return;
        SpringApplication.run(TmsOneApplication.class, args);
    }
}
