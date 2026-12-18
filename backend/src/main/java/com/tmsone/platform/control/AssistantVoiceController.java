package com.tmsone.platform.control;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/control-tower/assistant/voice")
class AssistantVoiceController {
    private static final int MAX_AUDIO_BYTES = 4 * 1024 * 1024;
    private static final int MAX_WAKE_BYTES = 768 * 1024;
    private static final long WAKE_COOLDOWN_NANOS = Duration.ofMillis(750).toNanos();
    private static final Set<String> AUDIO_TYPES = Set.of("audio/webm", "audio/ogg", "audio/mp4", "audio/wav", "audio/x-wav");
    private static final Set<String> LANGUAGES = Set.of("en", "ar", "fr");
    private static final int MAX_SYNTHESIS_CHARACTERS = 500;
    private static final MediaType WAV = MediaType.parseMediaType("audio/wav");
    private static final Set<String> TONES = Set.of("WARM", "STANDARD");
    private static final List<SynthesisVoice> BUNDLED_VOICES = List.of(
        new SynthesisVoice("en-IN-female", "en", "FEMALE"), new SynthesisVoice("en-IN-male", "en", "MALE"),
        new SynthesisVoice("ar-female", "ar", "FEMALE"), new SynthesisVoice("ar-male", "ar", "MALE"),
        new SynthesisVoice("fr-FR-female", "fr", "FEMALE"));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TenantAccess access;
    private final TenantFeatureFlags features;
    private final URI voiceService;
    private final URI synthesisService;
    private final Semaphore inFlight = new Semaphore(1);
    private final Semaphore synthesisInFlight = new Semaphore(1);
    // Accessed under the inference permit so wake traffic cannot fill the worker's queue.
    private long lastWakeAt = System.nanoTime() - WAKE_COOLDOWN_NANOS;
    private final HttpClient client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();

    AssistantVoiceController(TenantAccess access, TenantFeatureFlags features,
            @Value("${tmsone.assistant.voice-url:}") String voiceUrl,
            @Value("${tmsone.assistant.synthesis-url:}") String synthesisUrl) {
        this.access = access;
        this.features = features;
        this.voiceService = endpoint(voiceUrl);
        this.synthesisService = endpoint(synthesisUrl);
    }

    @GetMapping("/synthesis")
    ResponseEntity<SynthesisCatalog> synthesisCatalog(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        authorize(user, tenantId, branchId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new SynthesisCatalog(availableSynthesisVoices()));
    }

    @PostMapping(path = "/synthesis", consumes = MediaType.APPLICATION_JSON_VALUE, produces = "audio/wav")
    ResponseEntity<byte[]> synthesize(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId, @RequestBody SynthesisRequest input) {
        authorize(user, tenantId, branchId);
        String text = input.text() == null ? "" : input.text().strip();
        if (text.isEmpty() || text.length() > MAX_SYNTHESIS_CHARACTERS || input.tone() == null
                || !TONES.contains(input.tone()) || BUNDLED_VOICES.stream().noneMatch(voice -> voice.id().equals(input.voice()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a bundled voice and provide a short reply.");
        }
        if (synthesisService == null) throw synthesisUnavailable();
        if (!synthesisInFlight.tryAcquire()) throw busy();
        try {
            var body = JSON.writeValueAsBytes(new SynthesisRequest(input.voice(), input.tone(), text));
            var request = HttpRequest.newBuilder(synthesisService.resolve("/synthesize"))
                .timeout(Duration.ofSeconds(30)).header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var output = response.body()) {
                if (response.statusCode() == 429) throw busy();
                if (response.statusCode() != 200 || !response.headers().firstValue("Content-Type").orElse("").equals("audio/wav")) {
                    throw synthesisUnavailable();
                }
                byte[] audio = output.readNBytes(MAX_AUDIO_BYTES + 1);
                if (audio.length < 44 || audio.length > MAX_AUDIO_BYTES || audio[0] != 'R' || audio[1] != 'I'
                        || audio[2] != 'F' || audio[3] != 'F' || audio[8] != 'W' || audio[9] != 'A'
                        || audio[10] != 'V' || audio[11] != 'E') throw synthesisUnavailable();
                return ResponseEntity.ok().contentType(WAV).cacheControl(CacheControl.noStore()).body(audio);
            }
        } catch (IOException | JacksonException failure) {
            throw synthesisUnavailable();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw synthesisUnavailable();
        } finally {
            synthesisInFlight.release();
        }
    }

    private List<SynthesisVoice> availableSynthesisVoices() {
        if (synthesisService == null) return List.of();
        try {
            var request = HttpRequest.newBuilder(synthesisService.resolve("/voices")).timeout(Duration.ofSeconds(2)).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) return List.of();
                byte[] catalog = body.readNBytes(2049);
                if (catalog.length > 2048) return List.of();
                var result = JSON.readValue(catalog, SynthesisCatalog.class);
                if (result == null || result.voices() == null) return List.of();
                return BUNDLED_VOICES.stream().filter(result.voices()::contains).toList();
            }
        } catch (IOException | JacksonException failure) {
            return List.of();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return List.of();
        }
    }

    @GetMapping
    ResponseEntity<Availability> availability(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId, @PathVariable UUID branchId) {
        authorize(user, tenantId, branchId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Availability(voiceService != null, voiceService != null));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<?> transcribe(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID tenantId,
            @PathVariable UUID branchId, @RequestParam("file") MultipartFile file,
            @RequestParam("language") String language, @RequestParam(name = "preview", defaultValue = "false") boolean preview,
            @RequestParam(name = "wake", defaultValue = "false") boolean wake) {
        authorize(user, tenantId, branchId);
        if (voiceService == null) throw unavailable();
        if (!LANGUAGES.contains(language) || file.isEmpty() || (wake && preview)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Record a short question in English, Arabic or French.");
        }
        String contentType = file.getContentType() == null ? "" : file.getContentType()
            .split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (!AUDIO_TYPES.contains(contentType)) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Use a supported microphone recording format.");
        }
        if (file.getSize() > (wake ? MAX_WAKE_BYTES : MAX_AUDIO_BYTES)) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, wake
                ? "Keep the wake phrase sample below 768 KiB."
                : "Keep your voice question under 15 seconds and 4 MB.");
        }
        if (!inFlight.tryAcquire()) throw busy();
        try {
            if (wake) {
                long now = System.nanoTime();
                if (now - lastWakeAt < WAKE_COOLDOWN_NANOS) throw busy();
                lastWakeAt = now;
            }
            String path = "/transcribe?language=" + language + (wake ? "&wake=true" : preview ? "&preview=true" : "");
            var request = HttpRequest.newBuilder(voiceService.resolve(path))
                .timeout(Duration.ofSeconds(wake ? 6 : 40)).header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(file.getBytes())).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 422) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "No clear speech was detected. Record a short question or type it instead.");
            }
            if (response.statusCode() == 429) throw busy();
            if (response.statusCode() != 200 || response.body().length > 8192) throw unavailable();
            var result = JSON.readTree(response.body());
            if (wake) {
                var detected = result.path("detected");
                if (!detected.isBoolean()) throw unavailable();
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new WakeResult(detected.asBoolean()));
            }
            String text = result.path("text").asText().strip();
            if (text.isEmpty() || text.length() > 200) throw unavailable();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Transcript(text));
        } catch (IOException | JacksonException failure) {
            throw unavailable();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } finally {
            inFlight.release();
        }
    }

    private void authorize(CurrentUser user, UUID tenantId, UUID branchId) {
        access.requireBranchPermission(user, tenantId, branchId, "control_tower.view");
        access.requirePermission(user, tenantId, "transport.view");
        features.requireEnabled(tenantId, Feature.ASSISTANT);
    }

    private static URI endpoint(String value) {
        if (value.isBlank()) return null;
        URI url = URI.create(value.strip());
        if (!"http".equals(url.getScheme()) || url.getHost() == null || url.getUserInfo() != null
                || url.getQuery() != null || url.getFragment() != null || !Set.of("", "/").contains(url.getPath())) {
            throw new IllegalArgumentException("The voice service must be configured with a private HTTP base URL.");
        }
        return url;
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Voice input is temporarily unavailable. You can type your question.");
    }

    private static ResponseStatusException busy() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Voice processing is busy. Try again in a moment.");
    }

    private static ResponseStatusException synthesisUnavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Spoken replies are temporarily unavailable.");
    }

    record SynthesisVoice(String id, String locale, String gender) {}

    record SynthesisCatalog(List<SynthesisVoice> voices) {}

    record SynthesisRequest(String voice, String tone, String text) {}

    record Availability(boolean enabled, boolean wakeEnabled) {}

    record Transcript(String text) {}

    record WakeResult(boolean detected) {}
}
