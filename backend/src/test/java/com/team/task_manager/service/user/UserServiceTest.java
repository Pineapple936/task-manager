package com.team.task_manager.service.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.team.task_manager.repository.user.UserRepository;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.security.auth.AuthService;
import java.util.List;
import org.junit.jupiter.api.Test;

class UserServiceTest {
    private final UserRepository repository = mock(UserRepository.class);
    private final UserService service = new UserService(
            repository,
            mock(AuthService.class)
    );

    // Проверяет поиск подстроки логина без учёта регистра
    @Test
    void searchesUsernameSubstring() {
        UserDto user = new UserDto(
                1L,
                "Egor",
                "hash",
                UserRole.USER,
                null
        );
        UserDto other = new UserDto(
                2L,
                "stepa",
                "hash",
                UserRole.USER,
                null
        );
        when(repository.findAll()).thenReturn(List.of(user, other));

        assertEquals(List.of(user), service.searchUsers("GOR"));
        verify(repository).findAll();
    }

    // Проверяет пустой результат при отсутствии подходящих пользователей
    @Test
    void returnsEmptyForMissingUsername() {
        when(repository.findAll()).thenReturn(
                List.of(
                        new UserDto(
                                1L,
                                "egor",
                                "hash",
                                UserRole.USER,
                                null
                        )
                )
        );

        assertEquals(List.of(), service.searchUsers("unknown"));
    }

    // Проверяет поиск в пустом списке пользователей
    @Test
    void searchesEmptyUserList() {
        when(repository.findAll()).thenReturn(List.of());

        assertEquals(List.of(), service.searchUsers("egor"));
    }
}
