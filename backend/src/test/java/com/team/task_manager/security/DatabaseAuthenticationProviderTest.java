package com.team.task_manager.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.credentials.UserCredentialsRepository;
import com.team.task_manager.repository.user.credentials.entity.UserCredentialsDto;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.service.security.DatabaseAuthenticationProvider;
import com.team.task_manager.service.security.entity.AuthenticatedUser;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class DatabaseAuthenticationProviderTest {
    private final UserRepository repository = mock(UserRepository.class);
    private final UserCredentialsRepository credentialsRepository = mock(
            UserCredentialsRepository.class
    );
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final DatabaseAuthenticationProvider provider = new DatabaseAuthenticationProvider(
            repository,
            credentialsRepository,
            encoder
    );

    @BeforeEach
    void setUp() {
        UserDto user = new UserDto(
                1L,
                "egor",
                UserRole.USER,
                null
        );
        when(repository.findByUsername("egor")).thenReturn(Optional.of(user));
        when(credentialsRepository.findByUserId(1L)).thenReturn(
                Optional.of(
                        new UserCredentialsDto(
                                1L,
                                encoder.encode("password123")
                        )
                )
        );
    }

    // Проверяет успешный вход с правильным паролем
    @Test
    void acceptsCorrectPassword() {
        var token = UsernamePasswordAuthenticationToken.unauthenticated("egor", "password123");

        var authentication = provider.authenticate(token);

        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        assertTrue(authentication.isAuthenticated());
        assertEquals(1L, user.id());
        assertEquals("egor", user.username());
        assertEquals(UserRole.USER, user.role());
        assertEquals(
                java.util.List.of("ROLE_USER"), authentication.getAuthorities()
                        .stream()
                        .map(authority -> authority.getAuthority())
                        .toList()
        );
    }

    // Проверяет назначение полномочий администратора из роли в БД
    @Test
    void assignsAdminAuthority() {
        when(repository.findByUsername("admin")).thenReturn(
                Optional.of(
                        new UserDto(
                                2L,
                                "admin",
                                UserRole.ADMIN,
                                null
                        )
                )
        );

        when(credentialsRepository.findByUserId(2L)).thenReturn(
                Optional.of(
                        new UserCredentialsDto(
                                2L,
                                encoder.encode("password123")
                        )
                )
        );
        var authentication = provider.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("admin", "password123")
        );

        assertEquals(UserRole.ADMIN, ((AuthenticatedUser) authentication.getPrincipal()).role());
        assertEquals(
                java.util.List.of("ROLE_ADMIN"), authentication.getAuthorities()
                        .stream()
                        .map(authority -> authority.getAuthority())
                        .toList()
        );
    }

    // Проверяет отказ при неверном пароле
    @Test
    void rejectsIncorrectPassword() {
        var token = UsernamePasswordAuthenticationToken.unauthenticated("egor", "incorrect");

        assertThrows(BadCredentialsException.class, () -> provider.authenticate(token));
    }

    // Проверяет отказ при неизвестном пользователе
    @Test
    void rejectsUnknownUser() {
        var token = UsernamePasswordAuthenticationToken.unauthenticated("unknown", "password123");

        assertThrows(BadCredentialsException.class, () -> provider.authenticate(token));
    }
}
