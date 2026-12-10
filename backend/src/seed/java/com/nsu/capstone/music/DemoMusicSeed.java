package com.nsu.capstone.music;

import com.nsu.capstone.NsuCapstoneApplication;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.music.domain.RightsBasis;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * 시연 시드 곡 진입점. 서버 jar에는 들어가지 않고, 같은 빌드의 시드 jar로 시연 서버 안에서 실행한다(ADR music_upload/04 §9).
 *
 * <p>곡의 권리 근거는 {@code DEMO_SEED}이고 신고·동의 칸과 등록 칸은 비운다. 음원 검사와 저장 순서는 업로드와 같다. 대상 아티스트의 이메일, 곡 제목, MP3
 * 경로는 표준입력 세 줄로만 받는다. 환경 변수와 명령행 인수로 받지 않는다.
 *
 * <p>실행: {@code java -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8
 * -Dloader.main=com.nsu.capstone.music.DemoMusicSeed -cp <시드 jar>
 * org.springframework.boot.loader.launch.PropertiesLauncher}
 */
public final class DemoMusicSeed {

    private static final Logger log = LoggerFactory.getLogger(DemoMusicSeed.class);

    private DemoMusicSeed() {}

    public static void main(String[] args) {
        System.exit(run());
    }

    private static int run() {
        SeedInput input = readInput();
        if (input == null) {
            log.error("표준입력에서 이메일, 곡 제목, MP3 경로 세 줄을 읽지 못했다");
            return 2;
        }
        // 서블릿 컨텍스트를 포트 없이 띄우고 Flyway와 예약 작업을 끈다. 이유는 IdentitySeed와 같다.
        SpringApplication application = new SpringApplication(NsuCapstoneApplication.class);
        List<Integer> openedPorts = new CopyOnWriteArrayList<>();
        application.addListeners((ApplicationListener<WebServerInitializedEvent>) event -> {
            int port = event.getWebServer().getPort();
            if (port > 0) {
                openedPorts.add(port);
            }
        });
        try (ConfigurableApplicationContext context = application.run(
                "--server.port=-1",
                "--management.server.port=-1",
                "--spring.flyway.enabled=false",
                "--app.scheduling.enabled=false")) {
            return seed(context, input, openedPorts);
        }
    }

    private static SeedInput readInput() {
        try {
            BufferedReader lines = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String email = lines.readLine();
            String title = lines.readLine();
            String audio = lines.readLine();
            return email == null || title == null || audio == null ? null : new SeedInput(email, title, audio);
        } catch (IOException unreadable) {
            return null;
        }
    }

    private static int seed(ConfigurableApplicationContext context, SeedInput input, List<Integer> openedPorts) {
        if (!openedPorts.isEmpty()) {
            log.error("HTTP 포트가 열려 있다. 시드는 주 서버와 관리 서버 어느 포트도 열지 않아야 한다");
            return 4;
        }
        log.info("HTTP 포트를 열지 않았다(server.port=-1, management.server.port=-1)");

        long scheduledTasks = context.getBeansOfType(ScheduledTaskHolder.class).values().stream()
                .mapToLong(holder -> holder.getScheduledTasks().size())
                .sum();
        if (scheduledTasks > 0) {
            log.error("예약 작업이 {}개 등록돼 있다. 시드는 어떤 예약 작업도 등록하지 않아야 한다", scheduledTasks);
            return 5;
        }

        return create(context, input.email(), input.title(), Path.of(input.audio()));
    }

    /** 띄운 컨텍스트에서 곡 하나를 만들고 종료 코드를 돌려준다. */
    static int create(ApplicationContext context, String email, String title, Path audio) {
        MusicTitle musicTitle;
        try {
            musicTitle = MusicTitle.of(title);
        } catch (BusinessException invalid) {
            log.error("곡 제목 형식이 올바르지 않다");
            return 2;
        }
        if (!Files.isRegularFile(audio)) {
            log.error("MP3 파일을 찾을 수 없다");
            return 2;
        }
        UUID artistId = context.getBean(JdbcClient.class)
                .sql("SELECT id FROM users WHERE email = :email AND role = 'ARTIST'")
                .param("email", email.strip().toLowerCase(Locale.ROOT))
                .query(UUID.class)
                .optional()
                .orElse(null);
        if (artistId == null) {
            log.error("시드 대상 아티스트를 찾을 수 없다");
            return 3;
        }
        UUID musicId;
        try {
            musicId = createSong(context, artistId, musicTitle, audio);
        } catch (BusinessException rejected) {
            log.error("시연 시드 곡을 만들지 못했다. 오류 코드: {}", rejected.getErrorCode());
            return 3;
        }
        log.info("시연 시드 곡을 만들었다. musicId: {}", musicId);
        // 콘솔 로그는 JSON이라, 시연 준비 스크립트가 `grep '^musicId='`로 고를 줄을 따로 찍는다(ADR music_upload/04 §9)
        System.out.println("musicId=" + musicId);
        return 0;
    }

    private static UUID createSong(ApplicationContext context, UUID artistId, MusicTitle title, Path path) {
        MusicProperties properties = context.getBean(MusicProperties.class);
        AudioInspector inspector = new AudioInspector(new Mp3FrameMeter(
                Math.toIntExact(properties.audio().maxId3v2Size().toBytes())));
        UploadPolicy policy = new UploadPolicy(
                properties.audio().minDuration(),
                properties.audio().maxDuration(),
                properties.license().maxSize().toBytes());
        RightsSuspensionRecords suspensions = context.getBean(RightsSuspensionRecords.class);
        IncomingFile file;
        ContentVerdict content;
        Sha256 sha256;
        try {
            file = new IncomingFile(Files.size(path), new FileSystemResource(path));
            content = policy.contentVerdict(inspector.inspect(file), List.of());
            sha256 = Sha256.of(file);
        } catch (IOException e) {
            throw new UncheckedIOException("MP3 파일을 읽지 못했다", e);
        }
        JdbcClient jdbc = context.getBean(JdbcClient.class);
        MusicTable table = context.getBean(MusicTable.class);
        UUID musicId = context.getBean(UuidV7Generator.class).generate();
        var createdAt = context.getBean(Clock.class).instant().atOffset(ZoneOffset.UTC);
        byte[] hash = HexFormat.of().parseHex(sha256.hex());
        return context.getBean(MusicTransactions.class)
                .write(Deadline.in(properties.writeWait()), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
                    MusicTransactions.LockedMusicArtist artist = scope.lockArtist(artistId);
                    // 신고가 없는 요청은 어떤 곡의 업로드와도 같지 않아, 같은 파일의 곡이 있으면 거절이다
                    UploadDecision decision = policy.decide(
                            table.findLiveUpload(artist, sha256).map(MusicTable.LiveUpload::upload),
                            suspensions.isRecorded(artistId, sha256),
                            table.isRejectedUpload(
                                    artist, sha256, properties.aiRejection().period()),
                            table.countLiveSongs(artist),
                            new UploadFingerprint(title, null, List.of()),
                            content);
                    AudioFacts audio = switch (decision) {
                        case UploadDecision.Create create -> create.content().audio();
                        case UploadDecision.Reject rejected -> throw new BusinessException(rejected.error());
                        case UploadDecision.ReturnExisting _ ->
                            throw new BusinessException(ErrorCode.MUSIC_ALREADY_UPLOADED);
                    };
                    UUID owner = artist.getArtistId();
                    ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());
                    scope.put(key, file, audio.format().getContentType());
                    jdbc.sql("""
                                    INSERT INTO music (id, artist_id, title, rights_basis, upload_sha256, audio_revision,
                                        created_at)
                                    VALUES (:id, :artistId, :title, :basis, :sha256, 1, :createdAt)
                                    """)
                            .param("id", musicId)
                            .param("artistId", owner)
                            .param("title", title.value())
                            .param("basis", RightsBasis.DEMO_SEED.name())
                            .param("sha256", hash)
                            .param("createdAt", createdAt)
                            .update();
                    jdbc.sql("""
                                    INSERT INTO music_audio_revisions (music_id, artist_id, audio_revision, object_key,
                                        audio_format, size_bytes, sha256, duration_micros, processing_status, created_at)
                                    VALUES (:musicId, :artistId, 1, :objectKey, :format, :size, :sha256, :duration,
                                        :status, :createdAt)
                                    """)
                            .param("musicId", musicId)
                            .param("artistId", owner)
                            .param("objectKey", key.getValue())
                            .param("format", audio.format().name())
                            .param("size", file.size())
                            .param("sha256", hash)
                            .param("duration", audio.durationMicros())
                            .param("status", MusicView.AudioStatus.PROCESSING.name())
                            .param("createdAt", createdAt)
                            .update();
                    return musicId;
                });
    }

    /** 표준입력에서 읽은 세 줄 */
    private record SeedInput(String email, String title, String audio) {}
}
