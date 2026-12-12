package com.courserag.backend.auth;

import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import com.courserag.backend.user.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private final UserAccountRepository userRepository = mock(UserAccountRepository.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final JwtService jwtService = mock(JwtService.class);
    private final AuthService authService = new AuthService(userRepository, passwordEncoder, jwtService);

    @Test
    void unknownUsernameStillVerifiesPasswordAgainstPlaceholderHash() {
        when(passwordEncoder.encode(anyString())).thenReturn("placeholder-hash");
        AuthService service = new AuthService(userRepository, passwordEncoder, jwtService);
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());
        when(passwordEncoder.matches("secret", "placeholder-hash")).thenReturn(false);

        assertThatThrownBy(() -> service.login(new LoginRequest("ghost", "secret")))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getCode()).isEqualTo("INVALID_CREDENTIALS"));

        verify(passwordEncoder).matches("secret", "placeholder-hash");
        verify(jwtService, never()).generateToken(any());
    }

    @Test
    void existingAccountUsesStoredHashAndReturnsToken() {
        UserAccount teacher = new UserAccount("teacher", "林老师", "stored-hash", Role.TEACHER);
        ReflectionTestUtils.setField(teacher, "id", UUID.randomUUID());
        when(userRepository.findByUsername("teacher")).thenReturn(Optional.of(teacher));
        when(passwordEncoder.matches("correct", "stored-hash")).thenReturn(true);
        when(jwtService.generateToken(teacher)).thenReturn(new JwtService.JwtToken("token", 7200));

        AuthResponse response = authService.login(new LoginRequest("teacher", "correct"));

        assertThat(response.token()).isEqualTo("token");
        verify(passwordEncoder).matches("correct", "stored-hash");
    }

    @Test
    void wrongPasswordForExistingAccountIsRejected() {
        UserAccount teacher = new UserAccount("teacher", "林老师", "stored-hash", Role.TEACHER);
        when(userRepository.findByUsername("teacher")).thenReturn(Optional.of(teacher));
        when(passwordEncoder.matches("wrong", "stored-hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("teacher", "wrong")))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getCode()).isEqualTo("INVALID_CREDENTIALS"));
    }

    @Test
    void realEncoderAcceptsPasswordShorterThanSeventyTwoBytes() {
        PasswordEncoder realEncoder = new BCryptPasswordEncoder(4);
        AuthService service = new AuthService(userRepository, realEncoder, jwtService);
        UserAccount student = new UserAccount("student", "学生", realEncoder.encode("pw"), Role.STUDENT);
        ReflectionTestUtils.setField(student, "id", UUID.randomUUID());
        when(userRepository.findByUsername("student")).thenReturn(Optional.of(student));
        when(jwtService.generateToken(student)).thenReturn(new JwtService.JwtToken("token", 7200));

        assertThat(service.login(new LoginRequest("student", "pw")).token()).isEqualTo("token");
    }
}
