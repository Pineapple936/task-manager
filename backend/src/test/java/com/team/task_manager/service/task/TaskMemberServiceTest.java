package com.team.task_manager.service.task;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.team.task_manager.controller.error.exception.task.InvalidTaskMemberRoleException;
import com.team.task_manager.controller.error.exception.task.TaskAccessDeniedException;
import com.team.task_manager.controller.error.exception.task.TaskMemberAlreadyExistsException;
import com.team.task_manager.controller.error.exception.user.UserNotFoundException;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskMemberDto;
import com.team.task_manager.repository.task.member.TaskMemberRepository;
import com.team.task_manager.service.user.UserService;
import com.team.task_manager.repository.user.entity.UserDto;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TaskMemberServiceTest {
    private static final Long TASK_ID = 20L;
    private static final Long OWNER_ID = 10L;
    private static final Long MEMBER_ID = 30L;
    private static final UserDto OWNER = new UserDto(
            OWNER_ID,
            "egor",
            "hash",
            UserRole.USER,
            null
    );
    private static final UserDto MEMBER = new UserDto(
            MEMBER_ID,
            "stepa",
            "hash",
            UserRole.USER,
            null
    );

    private TaskRepository taskRepository;
    private TaskMemberRepository taskMemberRepository;
    private UserService userService;
    private TaskMemberService service;

    @BeforeEach
    void setUp() {
        taskRepository = mock(TaskRepository.class);
        taskMemberRepository = mock(TaskMemberRepository.class);
        userService = mock(UserService.class);
        service = new TaskMemberService(
                taskRepository,
                taskMemberRepository,
                userService
        );
        when(userService.findById(OWNER_ID)).thenReturn(OWNER);
        when(userService.findById(MEMBER_ID)).thenReturn(MEMBER);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task()));
    }

    // Проверяет пакетную загрузку и группировку участников без отдельных проверок
    // каждой задачи
    @Test
    void returnsGroupedMembersForSeveralTasks() {
        var firstOwner = new TaskMemberDto(
                TASK_ID,
                OWNER_ID,
                "egor",
                TaskMemberRole.owner
        );
        var secondOwner = new TaskMemberDto(
                21L,
                MEMBER_ID,
                "stepa",
                TaskMemberRole.owner
        );
        var secondViewer = new TaskMemberDto(
                21L,
                OWNER_ID,
                "egor",
                TaskMemberRole.viewer
        );
        List<Long> taskIds = List.of(TASK_ID, 21L);
        when(taskMemberRepository.findAllByTaskIds(taskIds))
                .thenReturn(List.of(firstOwner, secondOwner, secondViewer));

        assertEquals(
                Map.of(TASK_ID, List.of(firstOwner), 21L, List.of(secondOwner, secondViewer)),
                service.findAllByTaskIds(taskIds, OWNER_ID)
        );
        verify(taskMemberRepository).findAllByTaskIds(taskIds);
        verifyNoMoreInteractions(taskMemberRepository);
        verifyNoInteractions(taskRepository);
    }

    // Проверяет отказ, если хотя бы одна запрошенная задача недоступна пользователю
    @Test
    void deniesBatchContainingInaccessibleTask() {
        List<Long> taskIds = List.of(TASK_ID, 21L);
        when(taskMemberRepository.findAllByTaskIds(taskIds)).thenReturn(
                List.of(
                        new TaskMemberDto(
                                TASK_ID,
                                OWNER_ID,
                                "egor",
                                TaskMemberRole.owner
                        ),
                        new TaskMemberDto(
                                21L,
                                MEMBER_ID,
                                "stepa",
                                TaskMemberRole.owner
                        )
                )
        );

        assertThrows(
                TaskAccessDeniedException.class, () -> service.findAllByTaskIds(taskIds, OWNER_ID)
        );
        verify(taskMemberRepository).findAllByTaskIds(taskIds);
        verifyNoMoreInteractions(taskMemberRepository);
        verifyNoInteractions(taskRepository);
    }

    // Проверяет пакетное чтение администратором без участия в задачах
    @Test
    void adminReadsMembersWithoutMembership() {
        when(userService.findById(OWNER_ID)).thenReturn(
                new UserDto(
                        OWNER_ID,
                        "admin",
                        "hash",
                        UserRole.ADMIN,
                        null
                )
        );
        var member = new TaskMemberDto(
                TASK_ID,
                MEMBER_ID,
                "stepa",
                TaskMemberRole.owner
        );
        when(taskMemberRepository.findAllByTaskIds(List.of(TASK_ID))).thenReturn(List.of(member));

        assertEquals(
                Map.of(TASK_ID, List.of(member)),
                service.findAllByTaskIds(List.of(TASK_ID), OWNER_ID)
        );
        verifyNoInteractions(taskRepository);
    }

    // Проверяет отсутствие обращений к БД для пустого списка задач
    @Test
    void emptyBatchDoesNotLoadAnything() {
        assertEquals(Map.of(), service.findAllByTaskIds(List.of(), OWNER_ID));

        verifyNoInteractions(taskMemberRepository, taskRepository, userService);
    }

    // Проверяет выдачу участников пользователю с доступом к задаче
    @Test
    void returnsMembersToTaskParticipant() {
        List<TaskMemberDto> members = List.of(
                new TaskMemberDto(
                        TASK_ID,
                        OWNER_ID,
                        "egor",
                        TaskMemberRole.owner
                )
        );
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.viewer));
        when(taskMemberRepository.findAll(TASK_ID)).thenReturn(members);

        assertEquals(members, service.findAll(TASK_ID, MEMBER_ID));
    }

    // Проверяет запрет просмотра участников без доступа к задаче
    @Test
    void deniesMembersToUserWithoutAccess() {
        assertThrows(TaskAccessDeniedException.class, () -> service.findAll(TASK_ID, MEMBER_ID));
    }

    // Проверяет добавление редактора владельцем по ID пользователя
    @Test
    void ownerAddsEditorByUserId() {
        allowOwner();
        UserDto member = new UserDto(
                MEMBER_ID,
                "stepa",
                "hash",
                UserRole.USER,
                null
        );
        when(userService.findById(MEMBER_ID)).thenReturn(member);

        service.add(TASK_ID, MEMBER_ID, TaskMemberRole.editor, OWNER_ID);

        verify(taskMemberRepository).add(TASK_ID, MEMBER_ID, TaskMemberRole.editor);
    }

    // Проверяет запрет добавления несуществующего пользователя
    @Test
    void rejectsMissingUser() {
        allowOwner();
        when(userService.findById(MEMBER_ID)).thenThrow(new UserNotFoundException(MEMBER_ID));

        assertThrows(
                UserNotFoundException.class,
                () -> service.add(TASK_ID, MEMBER_ID, TaskMemberRole.viewer, OWNER_ID)
        );
    }

    // Проверяет запрет повторного добавления участника
    @Test
    void rejectsDuplicateMember() {
        allowOwner();
        UserDto member = new UserDto(
                MEMBER_ID,
                "stepa",
                "hash",
                UserRole.USER,
                null
        );
        when(userService.findById(MEMBER_ID)).thenReturn(member);
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.viewer));

        assertThrows(
                TaskMemberAlreadyExistsException.class,
                () -> service.add(TASK_ID, MEMBER_ID, TaskMemberRole.editor, OWNER_ID)
        );
    }

    // Проверяет запрет назначения роли владельца новому участнику
    @Test
    void rejectsAssigningOwnerRole() {
        allowOwner();

        assertThrows(
                InvalidTaskMemberRoleException.class,
                () -> service.add(TASK_ID, MEMBER_ID, TaskMemberRole.owner, OWNER_ID)
        );
        verify(userService, never()).findById(MEMBER_ID);
    }

    // Проверяет запрет удаления участников редактором и наблюдателем
    @ParameterizedTest
    @EnumSource(
            value = TaskMemberRole.class,
            names = {"editor", "viewer"}
    )
    void participantCannotManageMembers(
            TaskMemberRole role
    ) {
        when(taskMemberRepository.findRole(TASK_ID, OWNER_ID)).thenReturn(Optional.of(role));

        assertThrows(
                TaskAccessDeniedException.class, () -> service.delete(TASK_ID, MEMBER_ID, OWNER_ID)
        );
        verify(taskMemberRepository, never()).delete(TASK_ID, MEMBER_ID);
    }

    // Проверяет смену роли редактора на наблюдателя владельцем
    @Test
    void ownerChangesEditorToViewer() {
        allowOwner();
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.editor));
        when(taskMemberRepository.updateRole(TASK_ID, MEMBER_ID, TaskMemberRole.viewer))
                .thenReturn(true);

        service.updateRole(TASK_ID, MEMBER_ID, TaskMemberRole.viewer, OWNER_ID);

        verify(taskMemberRepository).updateRole(TASK_ID, MEMBER_ID, TaskMemberRole.viewer);
    }

    // Проверяет запрет изменения собственной роли владельцем
    @Test
    void ownerCannotChangeOwnRole() {
        allowOwner();

        assertThrows(
                InvalidTaskMemberRoleException.class,
                () -> service.updateRole(TASK_ID, OWNER_ID, TaskMemberRole.viewer, OWNER_ID)
        );
    }

    // Проверяет запрет удаления владельцем самого себя
    @Test
    void ownerCannotRemoveSelf() {
        allowOwner();

        assertThrows(
                InvalidTaskMemberRoleException.class,
                () -> service.delete(TASK_ID, OWNER_ID, OWNER_ID)
        );
        verify(taskMemberRepository, never()).delete(TASK_ID, OWNER_ID);
    }

    // Проверяет удаление участника владельцем
    @Test
    void ownerRemovesMember() {
        allowOwner();
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.viewer));
        when(taskMemberRepository.delete(TASK_ID, MEMBER_ID)).thenReturn(true);

        service.delete(TASK_ID, MEMBER_ID, OWNER_ID);

        verify(taskMemberRepository).delete(TASK_ID, MEMBER_ID);
    }

    // Проверяет успешное удаление отсутствующего участника без поиска задачи
    @Test
    void allowsRemovingMissingMember() {
        allowOwner();

        assertDoesNotThrow(() -> service.delete(TASK_ID, MEMBER_ID, OWNER_ID));
        verify(taskMemberRepository, never()).delete(TASK_ID, MEMBER_ID);
        verifyNoInteractions(taskRepository);
    }

    // Проверяет повторное удаление участника после исчезновения его роли
    @Test
    void repeatedMemberDeletionDoesNotFail() {
        allowOwner();
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.viewer), Optional.empty());

        service.delete(TASK_ID, MEMBER_ID, OWNER_ID);
        service.delete(TASK_ID, MEMBER_ID, OWNER_ID);

        verify(taskMemberRepository).delete(TASK_ID, MEMBER_ID);
        verifyNoInteractions(taskRepository);
    }

    // Проверяет выход без поиска задачи и участника при отсутствии доступа
    @Test
    void deletingWithoutMembershipDoesNothing() {
        assertDoesNotThrow(() -> service.delete(TASK_ID, MEMBER_ID, OWNER_ID));

        verify(taskMemberRepository, never()).findRole(TASK_ID, MEMBER_ID);
        verify(taskMemberRepository, never()).delete(TASK_ID, MEMBER_ID);
        verifyNoInteractions(taskRepository);
    }

    // Проверяет разрешение удаления связей владельцу и редактору
    @ParameterizedTest
    @EnumSource(
            value = TaskMemberRole.class,
            names = {"owner", "editor"}
    )
    void allowsDeletingLinksWithEditorAccess(
            TaskMemberRole role
    ) {
        when(taskMemberRepository.findRole(TASK_ID, OWNER_ID)).thenReturn(Optional.of(role));

        assertTrue(service.checkDeletionAccess(TASK_ID, OWNER_ID, TaskMemberRole.editor));
        verifyNoInteractions(taskRepository);
    }

    // Проверяет запрет удаления связей наблюдателем
    @Test
    void viewerCannotDeleteLinks() {
        when(taskMemberRepository.findRole(TASK_ID, OWNER_ID))
                .thenReturn(Optional.of(TaskMemberRole.viewer));

        assertThrows(
                TaskAccessDeniedException.class,
                () -> service.checkDeletionAccess(TASK_ID, OWNER_ID, TaskMemberRole.editor)
        );
    }

    // Проверяет отказ от удаления без роли независимо от существования задачи
    @ParameterizedTest
    @EnumSource(
            value = TaskMemberRole.class,
            names = {"owner", "editor"}
    )
    void skipsDeletionWithoutMembership(
            TaskMemberRole requiredRole
    ) {
        assertFalse(service.checkDeletionAccess(TASK_ID, OWNER_ID, requiredRole));
        verifyNoInteractions(taskRepository);
    }

    // Проверяет разрешение администратору без поиска задачи и участия
    @ParameterizedTest
    @EnumSource(
            value = TaskMemberRole.class,
            names = {"owner", "editor"}
    )
    void adminCanDeleteWithoutMembership(
            TaskMemberRole requiredRole
    ) {
        when(userService.findById(OWNER_ID)).thenReturn(
                new UserDto(
                        OWNER_ID,
                        "admin",
                        "hash",
                        UserRole.ADMIN,
                        null
                )
        );

        assertTrue(service.checkDeletionAccess(TASK_ID, OWNER_ID, requiredRole));
        verifyNoInteractions(taskRepository, taskMemberRepository);
    }

    // Проверяет право наблюдателя читать задачу
    @Test
    void viewerCanReadTask() {
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.viewer));

        assertDoesNotThrow(() -> service.requireAccess(TASK_ID, MEMBER_ID));
    }

    // Проверяет запрет редактирования для наблюдателя
    @Test
    void viewerCannotEditTask() {
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.viewer));

        assertThrows(
                TaskAccessDeniedException.class, () -> service.requireEditor(TASK_ID, MEMBER_ID)
        );
    }

    // Проверяет право редактора изменять задачу
    @Test
    void editorCanEditTask() {
        when(taskMemberRepository.findRole(TASK_ID, MEMBER_ID))
                .thenReturn(Optional.of(TaskMemberRole.editor));

        assertDoesNotThrow(() -> service.requireEditor(TASK_ID, MEMBER_ID));
    }

    // Проверяет право владельца изменять задачу
    @Test
    void ownerCanEditTask() {
        allowOwner();

        assertDoesNotThrow(() -> service.requireEditor(TASK_ID, OWNER_ID));
    }

    private void allowOwner() {
        when(taskMemberRepository.findRole(TASK_ID, OWNER_ID))
                .thenReturn(Optional.of(TaskMemberRole.owner));
    }

    private static TaskDto task() {
        return new TaskDto(
                TASK_ID,
                OWNER_ID,
                "Task",
                "Description",
                1,
                null,
                null,
                null,
                null
        );
    }
}
