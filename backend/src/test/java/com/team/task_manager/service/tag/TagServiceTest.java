package com.team.task_manager.service.tag;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.team.task_manager.controller.error.exception.tag.TagAccessDeniedException;
import com.team.task_manager.controller.error.exception.tag.TagNotFoundException;
import com.team.task_manager.controller.error.exception.tag.TagAlreadyExistsException;
import com.team.task_manager.repository.tag.TagRepository;
import com.team.task_manager.repository.tag.entity.TagWithOwnerDto;
import com.team.task_manager.repository.tag.entity.TagDto;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.tag.entity.TagScope;
import com.team.task_manager.service.user.UserService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DuplicateKeyException;

class TagServiceTest {
    private final TagRepository repository = mock(TagRepository.class);
    private final UserService userService = mock(UserService.class);
    private final TagService service = new TagService(
            repository,
            userService
    );

    @BeforeEach
    void setUp() {
        when(userService.findById(7L)).thenReturn(
                new UserDto(
                        7L,
                        "egor",
                        "hash",
                        UserRole.USER,
                        null
                )
        );
    }

    // Проверяет создание личного тега с удалением пробелов по краям названия
    @Test
    void createsPersonalTag() {
        TagDto tag = new TagDto(
                1L,
                "Курсовая",
                7L
        );
        when(repository.create("Курсовая", 7L)).thenReturn(Optional.of(tag));

        assertEquals(tag, service.create("  Курсовая  ", 7L));
        verify(repository).create("Курсовая", 7L);
    }

    // Проверяет ошибку при конфликте названия личного тега
    @Test
    void rejectsDuplicatePersonalTag() {
        when(repository.create("Курсовая", 7L)).thenReturn(Optional.empty());

        assertThrows(TagAlreadyExistsException.class, () -> service.create("Курсовая", 7L));
    }

    // Проверяет переименование собственного тега и удаление пробелов по краям
    @Test
    void updatesOwnTag() {
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Тег",
                                7L,
                                "egor"
                        )
                )
        );
        when(repository.update(1L, "Новое название")).thenReturn(true);

        service.update(1L, "  Новое название  ", 7L);

        verify(repository).update(1L, "Новое название");
    }

    // Проверяет удаление собственного тега
    @Test
    void deletesOwnTag() {
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Тег",
                                7L,
                                "egor"
                        )
                )
        );

        service.delete(1L, 7L);

        verify(repository).deleteById(1L);
    }

    // Проверяет успешное удаление уже отсутствующего тега без записи в БД
    @Test
    void allowsDeletingMissingTag() {
        when(repository.findById(1L)).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.delete(1L, 7L));
        verify(repository, never()).deleteById(anyLong());
    }

    // Проверяет запрет изменения и удаления чужого и общего тега без записи в БД
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {8L})
    void rejectsChangingForeignAndSharedTags(
            Long ownerUserId
    ) {
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Тег",
                                ownerUserId,
                                null
                        )
                )
        );

        assertThrows(
                TagAccessDeniedException.class, () -> service.update(1L, "Новое название", 7L)
        );
        assertThrows(TagAccessDeniedException.class, () -> service.delete(1L, 7L));
        verify(repository, never()).update(anyLong(), anyString());
        verify(repository, never()).deleteById(anyLong());
    }

    // Проверяет ошибку при переименовании отсутствующего тега
    @Test
    void rejectsUpdatingMissingTag() {
        when(repository.findById(1L)).thenReturn(Optional.empty());

        assertThrows(TagNotFoundException.class, () -> service.update(1L, "Новое название", 7L));
        verify(repository, never()).update(anyLong(), anyString());
    }

    // Проверяет ошибку, если тег удалён после проверки существования
    @Test
    void rejectsUpdateAfterDeletion() {
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Тег",
                                7L,
                                "egor"
                        )
                )
        );
        when(repository.update(1L, "Новое название")).thenReturn(false);

        assertThrows(TagNotFoundException.class, () -> service.update(1L, "Новое название", 7L));
    }

    // Проверяет преобразование конфликта уникальности БД в ошибку дублирования тега
    @Test
    void rejectsDuplicateNameOnUpdate() {
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Тег",
                                7L,
                                "egor"
                        )
                )
        );
        when(repository.update(1L, "Занято")).thenThrow(new DuplicateKeyException("duplicate"));

        assertThrows(TagAlreadyExistsException.class, () -> service.update(1L, "Занято", 7L));
    }

    // Проверяет получение тегов для назначения от имени текущего пользователя
    @Test
    void returnsAllTags() {
        List<TagWithOwnerDto> tags = List.of(
                new TagWithOwnerDto(
                        1L,
                        "Работа",
                        null,
                        null
                ),
                new TagWithOwnerDto(
                        2L,
                        "Учёба",
                        7L,
                        "egor"
                )
        );
        when(repository.findAll(7L)).thenReturn(tags);

        assertEquals(tags, service.findAll(7L, TagScope.ASSIGNABLE));
        verify(repository).findAll(7L);
    }

    // Проверяет получение тегов для фильтрации от имени текущего пользователя
    @Test
    void returnsVisibleTags() {
        List<TagWithOwnerDto> tags = List.of(
                new TagWithOwnerDto(
                        3L,
                        "Совместная работа",
                        8L,
                        "stepa"
                )
        );
        when(repository.findVisible(7L)).thenReturn(tags);

        assertEquals(tags, service.findAll(7L, TagScope.VISIBLE));
        verify(repository).findVisible(7L);
    }

    // Проверяет существование тега без загрузки данных владельца
    @Test
    void acceptsExistingTagWithoutLoadingOwner() {
        when(repository.existsById(1L)).thenReturn(true);

        assertDoesNotThrow(() -> service.requireExists(1L));
        verify(repository).existsById(1L);
        verify(repository, never()).findById(anyLong());
    }

    // Проверяет разрешение назначать общий или собственный тег
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {7L})
    void allowsSharedAndOwnTags(
            Long ownerUserId
    ) {
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Тег",
                                ownerUserId,
                                ownerUserId == null ? null : "egor"
                        )
                )
        );

        assertDoesNotThrow(() -> service.requireAssignable(1L, 7L));
    }

    // Проверяет запрет назначения чужого личного тега
    @Test
    void rejectsAnotherUsersTag() {
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Чужой тег",
                                8L,
                                "stepa"
                        )
                )
        );

        assertThrows(TagAccessDeniedException.class, () -> service.requireAssignable(1L, 7L));
    }

    // Проверяет получение полного каталога тегов для административной ручки
    @Test
    void returnsFullCatalog() {
        List<TagWithOwnerDto> tags = List.of(
                new TagWithOwnerDto(
                        1L,
                        "Чужой тег",
                        8L,
                        "stepa"
                )
        );
        when(repository.findAll()).thenReturn(tags);

        assertEquals(tags, service.findAll());
        verify(repository).findAll();
        verify(repository, never()).findAll(anyLong());
        verify(repository, never()).findVisible(anyLong());
        verifyNoInteractions(userService);
    }

    // Проверяет разрешение администратору назначать чужой личный тег
    @Test
    void adminCanAssignAnotherUsersTag() {
        when(userService.findById(7L)).thenReturn(
                new UserDto(
                        7L,
                        "admin",
                        "hash",
                        UserRole.ADMIN,
                        null
                )
        );
        when(repository.findById(1L)).thenReturn(
                Optional.of(
                        new TagWithOwnerDto(
                                1L,
                                "Чужой тег",
                                8L,
                                "stepa"
                        )
                )
        );

        assertDoesNotThrow(() -> service.requireAssignable(1L, 7L));
    }

    // Проверяет исключение при проверке или назначении отсутствующего тега
    @Test
    void rejectsMissingTag() {
        when(repository.findById(1L)).thenReturn(Optional.empty());
        when(repository.existsById(1L)).thenReturn(false);

        assertThrows(TagNotFoundException.class, () -> service.requireExists(1L));
        assertThrows(TagNotFoundException.class, () -> service.requireAssignable(1L, 7L));
    }
}
