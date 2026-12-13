package com.courserag.backend.auth;

import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;

@Component
@Profile("local")
public class LocalAccountInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalAccountInitializer.class);

    private final LocalAccountProperties properties;
    private final UserAccountRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public LocalAccountInitializer(
            LocalAccountProperties properties,
            UserAccountRepository userRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        requirePassword("LOCAL_TEACHER_PASSWORD", properties.teacherPassword());
        requirePassword("LOCAL_STUDENT_PASSWORD", properties.studentPassword());
        requireUsername("LOCAL_TEACHER_USERNAME", properties.teacherUsername());
        requireUsername("LOCAL_STUDENT_USERNAME", properties.studentUsername());
        createIfAbsent(properties.teacherUsername(), properties.teacherDisplayName(), properties.teacherPassword(), Role.TEACHER);
        createIfAbsent(properties.studentUsername(), properties.studentDisplayName(), properties.studentPassword(), Role.STUDENT);
    }

    private void requireUsername(String variableName, String username) {
        if (!LoginRequest.isValidUsername(username)) {
            throw new IllegalStateException(variableName
                    + " 只能包含 1～50 个字母、数字、下划线、点或连字符，且不能带首尾空白");
        }
    }

    private void requirePassword(String variableName, String password) {
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("本地 profile 启动前必须设置环境变量 " + variableName);
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException(variableName + " 不能超过 72 字节");
        }
    }

    private void createIfAbsent(String username, String displayName, String password, Role role) {
        if (userRepository.findByUsername(username).isPresent()) {
            return;
        }
        userRepository.save(new UserAccount(username, displayName, passwordEncoder.encode(password), role));
        log.info("Created local {} account '{}'", role, username);
    }
}
