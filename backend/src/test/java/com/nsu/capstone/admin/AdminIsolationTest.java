package com.nsu.capstone.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.nsu.capstone.admin.artist.application.EvidenceLedgerSource;
import com.nsu.capstone.admin.artist.application.ExternalAccountLedgerSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 관리자 타입은 admin 밖에서 admin 포트를 구현하는 클래스만 쓴다(ADR admin_system/00 10번). */
class AdminIsolationTest {

    private static final Path SOURCES = Path.of("src/main/java");
    private static final Path ADMIN = SOURCES.resolve("com/nsu/capstone/admin");
    private static final List<Class<?>> PORTS = List.of(EvidenceLedgerSource.class, ExternalAccountLedgerSource.class);

    @Test
    void admin_밖에서_admin_타입을_쓰는_파일은_모두_admin_포트의_구현이다() throws IOException {
        List<Class<?>> users;
        try (Stream<Path> files = Files.walk(SOURCES)) {
            users = files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> !file.startsWith(ADMIN))
                    .filter(AdminIsolationTest::mentionsAdminPackage)
                    .<Class<?>>map(AdminIsolationTest::classOf)
                    .toList();
        }

        assertThat(users)
                .hasSize(PORTS.size())
                .allSatisfy(user -> assertThat(PORTS).as(user.getName()).anyMatch(port -> port.isAssignableFrom(user)));
    }

    private static boolean mentionsAdminPackage(Path file) {
        try {
            return Files.readString(file).contains("com.nsu.capstone.admin.");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Class<?> classOf(Path file) {
        String name = SOURCES.relativize(file).toString().replace(".java", "").replace('/', '.');
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new AssertionError(e);
        }
    }
}
