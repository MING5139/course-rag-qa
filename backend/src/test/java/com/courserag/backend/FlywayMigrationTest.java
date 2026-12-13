package com.courserag.backend;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.conversation.Conversation;
import com.courserag.backend.conversation.ConversationQuestionTransactions;
import com.courserag.backend.conversation.ConversationRepository;
import com.courserag.backend.conversation.Message;
import com.courserag.backend.conversation.MessageRepository;
import com.courserag.backend.conversation.PendingQuestion;
import com.courserag.backend.conversation.QuestionResponse;
import com.courserag.backend.rag.RagQaResult;
import com.courserag.backend.feedback.AnswerFeedback;
import com.courserag.backend.feedback.AnswerFeedbackRepository;
import com.courserag.backend.feedback.FeedbackRating;
import com.courserag.backend.feedback.FeedbackReason;
import com.courserag.backend.feedback.FeedbackRecordResponse;
import com.courserag.backend.feedback.FeedbackService;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import com.courserag.backend.course.Course;
import com.courserag.backend.course.CourseRepository;
import com.courserag.backend.document.Document;
import com.courserag.backend.document.DocumentRepository;
import com.courserag.backend.document.DocumentStatus;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "app.jwt.secret=0123456789abcdef0123456789abcdef-test-only",
        "app.jwt.issuer=course-rag-qa-test",
        "app.jwt.expiration=PT2H"
})
@ActiveProfiles("test")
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

    @Autowired
    private CourseRepository courseRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private AnswerFeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private ConversationQuestionTransactions questionTransactions;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void migrationsCreateAllBusinessTablesAndCanBeReapplied() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'business'",
                String.class);
        assertThat(tables).contains(
                "users", "courses", "documents", "conversations", "messages", "answer_feedback");
        assertThat(flyway.info().applied())
                .filteredOn(info -> info.getVersion() != null)
                .extracting(info -> info.getVersion().toString())
                .contains("1", "2", "3");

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

    @Test
    void documentStateChangesUseProcessingVersionToRejectStaleTasks() {
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "state-teacher-" + UUID.randomUUID(), "状态测试教师", "$2a$12$test-only-hash", Role.TEACHER));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "状态机课程-" + UUID.randomUUID(), ""));
        UUID documentId = UUID.randomUUID();
        Document document = documentRepository.saveAndFlush(new Document(documentId, course, "chapter.pdf",
                course.getId() + "/" + documentId + ".pdf", "application/pdf", 100, UUID.randomUUID().toString().replace("-", "") + "a".repeat(32)));

        assertThat(documentRepository.markParsing(documentId, 0, java.time.Instant.now())).isEqualTo(1);
        assertThat(documentRepository.markReady(documentId, 0, 8, java.time.Instant.now())).isEqualTo(1);
        assertThat(documentRepository.markPendingForReparse(documentId, java.time.Instant.now())).isEqualTo(1);
        assertThat(documentRepository.markReady(documentId, 0, 99, java.time.Instant.now())).isZero();
        assertThat(documentRepository.markParsing(documentId, 1, java.time.Instant.now())).isEqualTo(1);
        assertThat(documentRepository.markFailed(documentId, 1, "test failure", java.time.Instant.now())).isEqualTo(1);

        Document reloaded = documentRepository.findById(documentId).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(reloaded.getRetryCount()).isEqualTo(1);
        assertThat(reloaded.getProcessingVersion()).isEqualTo(1);
        assertThat(reloaded.getChunkCount()).isNull();
    }

    @Test
    void teacherUnfilteredFeedbackQueryReturnsThePrecedingUserQuestion() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "feedback-teacher-" + suffix, "反馈教师", "$2a$12$test-only-hash", Role.TEACHER));
        UserAccount student = userRepository.saveAndFlush(new UserAccount(
                "feedback-student-" + suffix, "反馈学生", "$2a$12$test-only-hash", Role.STUDENT));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "反馈课程-" + suffix, ""));
        Conversation conversation = conversationRepository.saveAndFlush(
                new Conversation(student, course, "新会话"));
        messageRepository.saveAndFlush(Message.user(conversation, 1, "进程和线程有什么区别？"));
        Message answer = messageRepository.saveAndFlush(
                Message.assistant(conversation, 2, "进程拥有独立地址空间。[1]", List.of(), "glm-test", false));
        feedbackRepository.saveAndFlush(AnswerFeedback.create(
                answer, student, FeedbackRating.DOWN, FeedbackReason.NOT_ANSWERED, "没有说明线程"));

        PageResponse<FeedbackRecordResponse> response = feedbackService.listForTeacher(
                null, null, 0, 20, AuthenticatedUser.from(teacher));

        assertThat(response.items()).singleElement().satisfies(record -> {
            assertThat(record.question()).isEqualTo("进程和线程有什么区别？");
            assertThat(record.answer()).isEqualTo("进程拥有独立地址空间。[1]");
            assertThat(record.courseName()).isEqualTo(course.getName());
        });
    }

    @Test
    void deletingConversationRemovesItsMessagesAndFeedback() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "delete-teacher-" + suffix, "删除测试教师", "$2a$12$test-only-hash", Role.TEACHER));
        UserAccount student = userRepository.saveAndFlush(new UserAccount(
                "delete-student-" + suffix, "删除测试学生", "$2a$12$test-only-hash", Role.STUDENT));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "删除课程-" + suffix, ""));
        Conversation conversation = conversationRepository.saveAndFlush(
                new Conversation(student, course, "新会话"));
        messageRepository.saveAndFlush(Message.user(conversation, 1, "问题"));
        Message answer = messageRepository.saveAndFlush(
                Message.assistant(conversation, 2, "回答 [1]", List.of(), "glm-test", false));
        feedbackRepository.saveAndFlush(AnswerFeedback.create(answer, student, FeedbackRating.UP, null, null));

        conversationRepository.delete(conversation);
        conversationRepository.flush();

        assertThat(messageRepository.findByConversationIdOrderBySequenceNoAsc(conversation.getId())).isEmpty();
        assertThat(feedbackRepository.findByMessageConversationId(conversation.getId())).isEmpty();
    }

    @Test
    void deletingCourseRemovesItsConversations() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "cascade-teacher-" + suffix, "级联测试教师", "$2a$12$test-only-hash", Role.TEACHER));
        UserAccount student = userRepository.saveAndFlush(new UserAccount(
                "cascade-student-" + suffix, "级联测试学生", "$2a$12$test-only-hash", Role.STUDENT));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "级联课程-" + suffix, ""));
        Conversation first = conversationRepository.saveAndFlush(new Conversation(student, course, "会话一"));
        Conversation second = conversationRepository.saveAndFlush(new Conversation(student, course, "会话二"));
        messageRepository.saveAndFlush(Message.user(first, 1, "问题"));
        messageRepository.saveAndFlush(Message.user(second, 1, "问题"));

        assertThat(conversationRepository.deleteByCourseId(course.getId())).isEqualTo(2);
        courseRepository.delete(course);
        courseRepository.flush();

        assertThat(conversationRepository.findById(first.getId())).isEmpty();
        assertThat(conversationRepository.findById(second.getId())).isEmpty();
        assertThat(messageRepository.findByConversationIdOrderBySequenceNoAsc(first.getId())).isEmpty();
    }

    @Test
    void conversationRowLockUsesNowaitForConcurrentQuestions() throws Exception {
        String suffix = UUID.randomUUID().toString();
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "lock-teacher-" + suffix, "锁测试教师", "$2a$12$test-only-hash", Role.TEACHER));
        UserAccount student = userRepository.saveAndFlush(new UserAccount(
                "lock-student-" + suffix, "锁测试学生", "$2a$12$test-only-hash", Role.STUDENT));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "锁测试课程-" + suffix, ""));
        Conversation conversation = conversationRepository.saveAndFlush(
                new Conversation(student, course, "新会话"));
        UUID conversationId = conversation.getId();
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> lockHolder = executor.submit(() -> transactions.executeWithoutResult(status -> {
            conversationRepository.findLockedById(conversationId).orElseThrow();
            locked.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("测试未及时释放会话锁");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("会话锁测试被中断", exception);
            }
        }));

        try {
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            long started = System.nanoTime();
            assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                    conversationRepository.findLockedById(conversationId)))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertThat(elapsedMillis).isLessThan(5000);
        } finally {
            release.countDown();
            lockHolder.get(10, TimeUnit.SECONDS);
            executor.shutdownNow();
        }
    }

    @Test
    void courseConversationLockUsesNowaitWhileAQuestionIsBeingPrepared() throws Exception {
        String suffix = UUID.randomUUID().toString();
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "cl-teacher-" + suffix, "课程锁测试教师", "$2a$12$test-only-hash", Role.TEACHER));
        UserAccount student = userRepository.saveAndFlush(new UserAccount(
                "cl-student-" + suffix, "课程锁测试学生", "$2a$12$test-only-hash", Role.STUDENT));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "课程锁测试课程-" + suffix, ""));
        Conversation conversation = conversationRepository.saveAndFlush(
                new Conversation(student, course, "新会话"));
        UUID conversationId = conversation.getId();
        UUID courseId = course.getId();
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> lockHolder = executor.submit(() -> transactions.executeWithoutResult(status -> {
            conversationRepository.findLockedById(conversationId).orElseThrow();
            locked.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("测试未及时释放会话锁");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("会话锁测试被中断", exception);
            }
        }));

        try {
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            long started = System.nanoTime();
            assertThatThrownBy(() -> transactions.executeWithoutResult(status ->
                    conversationRepository.findLockedByCourseId(courseId)))
                    .isInstanceOf(PessimisticLockingFailureException.class);
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertThat(elapsedMillis).isLessThan(5000);
        } finally {
            release.countDown();
            lockHolder.get(10, TimeUnit.SECONDS);
            executor.shutdownNow();
        }
    }

    @Test
    void questionFlowKeepsMessageOrderAndBlocksOverlappingQuestions() {
        String suffix = UUID.randomUUID().toString();
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "order-teacher-" + suffix, "顺序测试教师", "$2a$12$test-only-hash", Role.TEACHER));
        UserAccount student = userRepository.saveAndFlush(new UserAccount(
                "order-student-" + suffix, "顺序测试学生", "$2a$12$test-only-hash", Role.STUDENT));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "顺序课程-" + suffix, ""));
        Conversation conversation = conversationRepository.saveAndFlush(
                new Conversation(student, course, "新会话"));
        AuthenticatedUser user = AuthenticatedUser.from(student);

        PendingQuestion first = questionTransactions.prepare(conversation.getId(), "第一个问题", user);
        assertThat(first.userSequenceNo()).isEqualTo(1);
        assertThatThrownBy(() -> questionTransactions.prepare(conversation.getId(), "并发问题", user))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("QUESTION_IN_PROGRESS"));

        QuestionResponse answer = questionTransactions.complete(
                first, new RagQaResult("第一个回答", false, "glm-test", List.of()));
        assertThat(answer.assistantMessage().content()).isEqualTo("第一个回答");

        PendingQuestion second = questionTransactions.prepare(conversation.getId(), "第二个问题", user);
        assertThat(second.userSequenceNo()).isEqualTo(3);
        assertThat(second.history()).extracting("content").containsExactly("第一个问题", "第一个回答");
        questionTransactions.abandon(second);

        assertThat(messageRepository.findByConversationIdOrderBySequenceNoAsc(conversation.getId()))
                .extracting(Message::getSequenceNo).containsExactly(1L, 2L);
        assertThat(conversationRepository.findById(conversation.getId()).orElseThrow().getQuestionStartedAt())
                .isNull();
    }

    @Test
    void recoveryRepositoriesClearInterruptedQuestionsAndStuckDocuments() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UserAccount teacher = userRepository.saveAndFlush(new UserAccount(
                "recovery-teacher-" + suffix, "恢复测试教师", "$2a$12$test-only-hash", Role.TEACHER));
        UserAccount student = userRepository.saveAndFlush(new UserAccount(
                "recovery-student-" + suffix, "恢复测试学生", "$2a$12$test-only-hash", Role.STUDENT));
        Course course = courseRepository.saveAndFlush(new Course(teacher, "恢复课程-" + suffix, ""));
        Conversation conversation = conversationRepository.saveAndFlush(
                new Conversation(student, course, "新会话"));
        questionTransactions.prepare(conversation.getId(), "中断的问题", AuthenticatedUser.from(student));

        UUID documentId = UUID.randomUUID();
        documentRepository.saveAndFlush(new Document(documentId, course, "stuck.pdf",
                course.getId() + "/" + documentId + ".pdf", "application/pdf", 100,
                UUID.randomUUID().toString().replace("-", "") + "a".repeat(32)));

        assertThat(documentRepository.markPendingForRecovery(documentId, Instant.now())).isEqualTo(1);
        assertThat(documentRepository.markStuckFailed(documentId, "资料处理多次中断，请重新解析", Instant.now()))
                .isEqualTo(1);
        Document recovered = documentRepository.findById(documentId).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(recovered.getRetryCount()).isEqualTo(1);
        assertThat(recovered.getProcessingVersion()).isEqualTo(1);

        assertThat(conversationRepository.clearQuestionMarkers()).isEqualTo(1);
        assertThat(messageRepository.deleteUnansweredUserMessages()).isEqualTo(1);
        assertThat(messageRepository.findByConversationIdOrderBySequenceNoAsc(conversation.getId())).isEmpty();
        assertThat(conversationRepository.findById(conversation.getId()).orElseThrow().getQuestionStartedAt())
                .isNull();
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
