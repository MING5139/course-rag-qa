package com.courserag.backend.auth;

import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.ApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LocalAccountInitializerTest {
    @Mock UserAccountRepository userRepository;
    @Mock PasswordEncoder passwordEncoder;

    @Test
    void createsBothAccountsWhenTheyDoNotExistYet() {
        LocalAccountInitializer initializer = initializer(properties("teacher", "student"));
        when(userRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        when(passwordEncoder.encode(anyString())).thenReturn("hash");

        initializer.run(mock(ApplicationArguments.class));

        ArgumentCaptor<UserAccount> saved = ArgumentCaptor.forClass(UserAccount.class);
        verify(userRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues())
                .extracting(UserAccount::getUsername, UserAccount::getRole)
                .containsExactlyInAnyOrder(
                        tuple("teacher", Role.TEACHER),
                        tuple("student", Role.STUDENT));
    }

    @Test
    void refusesToStartWhenUsernameCannotBeUsedToLogIn() {
        LocalAccountInitializer initializer = initializer(properties("teacher@x", "student"));

        assertThatThrownBy(() -> initializer.run(mock(ApplicationArguments.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LOCAL_TEACHER_USERNAME");
        verify(userRepository, never()).save(any());
    }

    @Test
    void refusesToStartWhenUsernameCarriesSurroundingWhitespace() {
        LocalAccountInitializer initializer = initializer(properties("teacher", " student "));

        assertThatThrownBy(() -> initializer.run(mock(ApplicationArguments.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LOCAL_STUDENT_USERNAME");
        verify(userRepository, never()).save(any());
    }

    @Test
    void keepsExistingAccountsUntouched() {
        LocalAccountInitializer initializer = initializer(properties("teacher", "student"));
        when(userRepository.findByUsername(anyString()))
                .thenReturn(Optional.of(mock(UserAccount.class)));

        initializer.run(mock(ApplicationArguments.class));

        verify(userRepository, never()).save(any());
    }

    private LocalAccountInitializer initializer(LocalAccountProperties properties) {
        return new LocalAccountInitializer(properties, userRepository, passwordEncoder);
    }

    private LocalAccountProperties properties(String teacherUsername, String studentUsername) {
        return new LocalAccountProperties(
                teacherUsername, "林老师", "TeacherDemo123!",
                studentUsername, "张小明", "StudentDemo123!");
    }
}
