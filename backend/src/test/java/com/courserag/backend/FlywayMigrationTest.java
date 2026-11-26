package com.courserag.backend;

import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H"
})
class FlywayMigrationTest {

    private static final DockerPostgreSQL DATABASE = DockerPostgreSQL.start();

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DATABASE.jdbcUrl);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "test");
    }

    @AfterAll
    static void stopDatabase() {
        DATABASE.close();
    }

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserAccountRepository userRepository;

    @Test
    void migrationsCreateAllBusinessTablesAndCanBeReapplied() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'business'",
                String.class);
        assertThat(tables).contains(
                "users", "courses", "documents", "conversations", "messages", "answer_feedback");
        assertThat(flyway.info().applied())
                .filteredOn(info -> info.getVersion() != null)
                .hasSize(1);

        MigrateResult repeatedMigration = flyway.migrate();

        assertThat(repeatedMigration.migrationsExecuted).isZero();
    }

    @Test
    void userDataSurvivesMigrationRevalidation() {
        UserAccount saved = userRepository.saveAndFlush(
                new UserAccount("persistent-user", "持久化用户", "$2a$12$test-only-hash", Role.TEACHER));

        flyway.migrate();
        userRepository.flush();

        assertThat(userRepository.findById(saved.getId())).isPresent()
                .get().extracting(UserAccount::getUsername).isEqualTo("persistent-user");
    }

    private static final class DockerPostgreSQL implements AutoCloseable {

        private final String containerName;
        private final String jdbcUrl;

        private DockerPostgreSQL(String containerName, String jdbcUrl) {
            this.containerName = containerName;
            this.jdbcUrl = jdbcUrl;
        }

        static DockerPostgreSQL start() {
            String name = "course-rag-qa-migration-" + UUID.randomUUID();
            run(List.of(
                    "docker", "run", "--detach", "--rm", "--name", name,
                    "--env", "POSTGRES_PASSWORD=test",
                    "--env", "POSTGRES_DB=course_rag_qa_test",
                    "--publish", "127.0.0.1::5432",
                    "pgvector/pgvector:pg16"));
            String portMapping = run(List.of("docker", "port", name, "5432/tcp")).trim();
            String port = portMapping.substring(portMapping.lastIndexOf(':') + 1);
            waitUntilReady(name);
            return new DockerPostgreSQL(name, "jdbc:postgresql://127.0.0.1:" + port + "/course_rag_qa_test");
        }

        private static void waitUntilReady(String name) {
            for (int attempt = 0; attempt < 60; attempt++) {
                try {
                    Process process = new ProcessBuilder("docker", "exec", name, "pg_isready", "-U", "postgres")
                            .redirectErrorStream(true)
                            .start();
                    if (process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0) {
                        return;
                    }
                    Thread.sleep(Duration.ofSeconds(1));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("等待测试 PostgreSQL 就绪时被中断", exception);
                } catch (IOException exception) {
                    throw new IllegalStateException("无法执行 Docker CLI", exception);
                }
            }
            throw new IllegalStateException("测试 PostgreSQL 在 60 秒内未就绪");
        }

        private static String run(List<String> command) {
            try {
                Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
                String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (!process.waitFor(120, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    throw new IllegalStateException("Docker 命令执行超时: " + String.join(" ", command));
                }
                if (process.exitValue() != 0) {
                    throw new IllegalStateException("Docker 命令执行失败: " + output);
                }
                return output;
            } catch (IOException exception) {
                throw new IllegalStateException("无法执行 Docker CLI，请确认 Docker 已安装并位于 PATH", exception);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Docker 命令执行被中断", exception);
            }
        }

        @Override
        public void close() {
            run(List.of("docker", "stop", "--time", "10", containerName));
        }
    }
}
