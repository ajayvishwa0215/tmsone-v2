package com.tmsone.platform;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("tmsone.uploads.scan-host")
class UploadScanningConfiguration implements WebMvcConfigurer {
    private static final int CHUNK_BYTES = 8192;
    private final InetSocketAddress scanner;

    UploadScanningConfiguration(@Value("${tmsone.uploads.scan-host}") String host,
            @Value("${tmsone.uploads.scan-port:3310}") int port) {
        scanner = InetSocketAddress.createUnresolved(host, port);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (request instanceof MultipartHttpServletRequest upload) {
                    for (var files : upload.getMultiFileMap().values()) {
                        for (MultipartFile file : files) {
                            if (!file.isEmpty()) scan(file);
                        }
                    }
                }
                return true;
            }
        }).addPathPatterns("/api/**");
    }

    private void scan(MultipartFile file) {
        String result;
        try (var socket = new Socket(); var content = file.getInputStream()) {
            socket.connect(new InetSocketAddress(scanner.getHostString(), scanner.getPort()), 1500);
            socket.setSoTimeout(15000);
            var output = new DataOutputStream(socket.getOutputStream());
            output.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = new byte[CHUNK_BYTES];
            int size;
            while ((size = content.read(chunk)) != -1) {
                output.writeInt(size);
                output.write(chunk, 0, size);
            }
            output.writeInt(0);
            output.flush();
            var reply = socket.getInputStream();
            var line = new StringBuilder();
            for (int c = reply.read(); c > 0 && c != '\n' && line.length() < 1024; c = reply.read()) {
                line.append((char) c);
            }
            result = line.toString().strip();
        } catch (IOException failure) {
            throw unavailable();
        }
        if (result.endsWith(" FOUND")) {
            throw new ResponseStatusException(HttpStatus.valueOf(422), "The file was rejected by the upload scanner.");
        }
        if (!"stream: OK".equals(result)) throw unavailable();
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Upload scanning is unavailable. Try again shortly.");
    }
}
