package com.team.task_manager.service.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.team.task_manager.controller.error.exception.auth.UsernameAlreadyExistsException;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.credentials.UserCredentialsRepository;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.service.security.auth.AuthService;
import com.team.task_manager.service.security.auth.entity.CredentialsDto;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AuthServiceTest {
    private final UserRepository repository = mock(UserRepository.class);
    private final UserCredentialsRepository credentialsRepository = mock(
            UserCredentialsRepository.class
    );
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final AuthService service = new AuthService(
            repository,
            credentialsRepository,
            encoder
    );

    // Проверяет регистрацию с хешем вместо открытого пароля
    @Test
    void registersUserWithHashedPassword() {
        UserDto savedUser = new UserDto(
                1L,
                "egor",
                UserRole.USER,
                null
        );
        when(repository.create("egor")).thenReturn(savedUser);

        UserDto result = service.register(
                new CredentialsDto(
                        "egor",
                        "password123"
                )
        );

        ArgumentCaptor<String> passwordHash = ArgumentCaptor.forClass(String.class);
        verify(repository).create("egor");
        verify(credentialsRepository).create(eq(1L), passwordHash.capture());
        assertEquals(savedUser, result);
        assertEquals(UserRole.USER, result.role());
        assertNotEquals("password123", passwordHash.getValue());
        assertTrue(encoder.matches("password123", passwordHash.getValue()));
    }

    // Проверяет запрет регистрации занятого имени пользователя
    @Test
    void rejectsDuplicateUsername() {
        when(repository.findByUsername("egor")).thenReturn(
                Optional.of(
                        new UserDto(
                                1L,
                                "egor",
                                UserRole.USER,
                                null
                        )
                )
        );

        assertThrows(
                UsernameAlreadyExistsException.class,
                () -> service.register(
                        new CredentialsDto(
                                "egor",
                                "password123"
                        )
                )
        );
        verify(repository, never()).create(anyString());
        verifyNoInteractions(credentialsRepository);
    }
}
