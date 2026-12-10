package com.team.task_manager.service.task;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.team.task_manager.controller.error.exception.tag.TagAccessDeniedException;
import com.team.task_manager.controller.error.exception.tag.TagNotFoundException;
import com.team.task_manager.controller.error.exception.tag.TaskTagAlreadyExistsException;
import com.team.task_manager.controller.error.exception.task.*;
import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.jooq.generated.enums.TaskStatus;
import com.team.task_manager.repository.task.TaskRepository;
import com.team.task_manager.repository.task.algorithm.entity.TaskAlgorithmSettingsDto;
import com.team.task_manager.repository.task.entity.TaskDependencyDto;
import com.team.task_manager.repository.task.entity.TaskDto;
import com.team.task_manager.repository.task.entity.TaskUpdateDto;
import com.team.task_manager.service.tag.TagService;
import com.team.task_manager.service.user.UserService;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import com.team.task_manager.service.task.entity.filter.TaskFilterCriteria;
import com.team.task_manager.service.task.entity.sort.*;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TaskServiceTest {
    private static final UserDto ACCESS = new UserDto(
            10L,
            "egor",
            UserRole.USER,
            null
    );
    private final TaskRepository repository = mock(TaskRepository.class);
    private final TagService tagService = mock(TagService.class);
    private final TaskMemberService memberService = mock(TaskMemberService.class);
    private final TaskSorter sorter = spy(new TaskSorter());
    private final UserService userService = mock(UserService.class);
    private final TaskAlgorithmSettingsService settingsService = mock(
            TaskAlgorithmSettingsService.class
    );
    private final TaskService service = new TaskService(
            repository,
            tagService,
            memberService,
            new TaskFilter(),
            sorter,
            userService,
            settingsService
    );
    private final TaskDto task = new TaskDto(
            20L,
            10L,
            "Task",
            "Description",
            5,
            TaskStatus.planned,
            null,
            null,
            null
    );
    private final TaskUpdateDto update = new TaskUpdateDto(
            "Changed",
            "Description",
            5,
            TaskStatus.planned,
            null,
            null
    );

    @BeforeEach
    void setUp() {
        when(userService.findById(10L)).thenReturn(ACCESS);
        when(repository.findById(20L)).thenReturn(Optional.of(task));
        when(memberService.checkDeletionAccess(eq(20L), anyLong(), any())).thenReturn(true);
    }

    // Проверяет назначение текущего пользователя автором и владельцем новой задачи
    @Test
    void createsTaskAndAddsOwner() {
        TaskDto input = new TaskDto(
                null,
                999L,
                "Task",
                "Description",
                5,
                TaskStatus.planned,
                null,
                90,
                null,
                null,
                List.of(),
                List.of()
        );
        TaskDto expected = new TaskDto(
                null,
                10L,
                "Task",
                "Description",
                5,
                TaskStatus.planned,
                null,
                90,
                null,
                null,
                List.of(),
                List.of()
        );
        when(repository.create(expected)).thenReturn(task);

        assertEquals(task, service.create(input, 10L));
        verify(repository).create(expected);
        verify(memberService).addOwner(20L, 10L);
    }

    // Проверяет передачу задач на массовое сохранение и добавление владельцев
    @Test
    void importsTasksAndAddsOwners() {
        List<TaskDto> tasks = List.of(task);
        when(repository.createAll(tasks, 10L)).thenReturn(List.of(20L));

        service.createAll(tasks, 10L);

        verify(repository).createAll(tasks, 10L);
        verify(memberService).addOwners(List.of(20L), 10L);
    }

    // Проверяет отсутствие сохранения задач и владельцев при пустом импорте
    @Test
    void emptyImportDoesNotSaveAnything() {
        service.createAll(List.of(), 10L);

        verify(repository, never()).createAll(anyList(), anyLong());
        verifyNoInteractions(memberService);
    }

    // Проверяет получение задач текущего пользователя
    @Test
    void returnsUserTasks() {
        when(repository.findAllByUserId(10L)).thenReturn(List.of(task));

        assertEquals(List.of(task), service.findAll(10L));
    }

    // Проверяет выдачу задач без выбранного поля сортировки
    @ParameterizedTest
    @EnumSource(UserRole.class)
    void returnsTasksWithoutSortingWhenSortFieldIsMissing(
            UserRole role
    ) {
        when(userService.findById(ACCESS.id())).thenReturn(
                new UserDto(
                        ACCESS.id(),
                        ACCESS.username(),
                        role,
                        null
                )
        );
        List<Long> userIds = List.of(999L, 998L);
        if (role == UserRole.ADMIN) {
            when(repository.findAllByUserIds(userIds)).thenReturn(List.of(task));
        } else {
            when(repository.findAllByUserId(10L)).thenReturn(List.of(task));
        }

        TaskFilterCriteria criteria = new TaskFilterCriteria(
                null,
                null,
                null,
                null
        );
        var result = service.findAll(
                ACCESS.id(), userIds, criteria, null, SortDirection.ASC, SortAlgorithm.MERGE
        );

        assertEquals(List.of(task), result.result());
        assertNull(result.executionTimeMs());
        if (role == UserRole.ADMIN) {
            verify(repository).findAllByUserIds(userIds);
            verify(repository, never()).findAllByUserId(any());
            when(repository.findAll()).thenReturn(List.of(task));
            assertEquals(
                    List.of(task),
                    service.findAll(
                            ACCESS.id(), null, criteria, null, SortDirection.ASC,
                            SortAlgorithm.MERGE
                    )
                            .result()
            );
            assertEquals(
                    List.of(task),
                    service.findAll(
                            ACCESS.id(), List.of(), criteria, null, SortDirection.ASC,
                            SortAlgorithm.MERGE
                    )
                            .result()
            );
            verify(repository, times(2)).findAll();
        } else {
            verify(repository).findAllByUserId(10L);
            verify(repository, never()).findAllByUserIds(anyList());
            verify(repository, never()).findAll();
        }
        verifyNoInteractions(settingsService);
    }

    // Проверяет применение фильтра и заданного администратором алгоритма сортировки
    @ParameterizedTest
    @EnumSource(SortAlgorithm.class)
    void filtersAndSortsUserTasks(
            SortAlgorithm algorithm
    ) {
        when(settingsService.find()).thenReturn(
                new TaskAlgorithmSettingsDto(
                        algorithm,
                        TopNAlgorithm.BST
                )
        );
        TaskDto lowPriority = new TaskDto(
                21L,
                10L,
                "Other",
                "",
                1,
                TaskStatus.planned,
                null,
                null,
                null
        );
        when(repository.findAllByUserId(10L)).thenReturn(List.of(lowPriority, task));

        var result = service.findAll(
                ACCESS.id(), null, new TaskFilterCriteria(
                        TaskStatus.planned,
                        5,
                        null,
                        null
                ), TaskSortField.PRIORITY, SortDirection.DESC, SortAlgorithm.QUICK
        );

        assertEquals(List.of(task), result.result());
        assertNotNull(result.executionTimeMs());
        assertTrue(result.executionTimeMs() >= 0);
        assertEquals(
                List.of(task),
                service.findAll(
                        ACCESS.id(), new TaskFilterCriteria(
                                TaskStatus.planned,
                                5,
                                null,
                                null
                        ), TaskSortField.PRIORITY, SortDirection.DESC
                )
        );
        verify(sorter, times(2))
                .sort(List.of(task), algorithm, TaskSortField.PRIORITY, SortDirection.DESC);
    }

    // Проверяет получение задачи по ID с проверкой доступа
    @Test
    void returnsTaskById() {
        assertEquals(task, service.findById(20L, ACCESS.id()));
        verify(memberService).requireAccess(20L, 10L);
    }

    // Проверяет исключение для отсутствующей задачи
    @Test
    void rejectsMissingTask() {
        assertThrows(TaskNotFoundException.class, () -> service.findById(999L, ACCESS.id()));
    }

    // Проверяет запрет чтения задачи без доступа
    @Test
    void rejectsReadingWithoutAccess() {
        doThrow(new TaskAccessDeniedException(20L)).when(memberService)
                .requireAccess(20L, 10L);

        assertThrows(TaskAccessDeniedException.class, () -> service.findById(20L, ACCESS.id()));
    }

    // Проверяет передачу изменения названия в репозиторий
    @Test
    void updatesTaskName() {
        when(repository.update(20L, update)).thenReturn(Optional.of(task));

        assertEquals(task, service.update(20L, update, ACCESS.id()));
        verify(memberService).requireEditor(20L, 10L);
        verify(repository).update(20L, update);
    }

    // Проверяет запрет изменения задачи без права редактирования
    @Test
    void rejectsUpdateWithoutEditorRole() {
        doThrow(new TaskAccessDeniedException(20L)).when(memberService)
                .requireEditor(20L, 10L);

        assertThrows(
                TaskAccessDeniedException.class, () -> service.update(20L, update, ACCESS.id())
        );
        verify(repository, never()).update(anyLong(), any());
    }

    // Проверяет запрет изменения отсутствующей задачи
    @Test
    void rejectsUpdateOfMissingTask() {
        assertThrows(TaskNotFoundException.class, () -> service.update(999L, update, ACCESS.id()));
    }

    // Проверяет ошибку, если задача исчезла во время обновления
    @Test
    void rejectsTaskDisappearingDuringUpdate() {
        when(repository.update(20L, update)).thenReturn(Optional.empty());

        assertThrows(TaskNotFoundException.class, () -> service.update(20L, update, ACCESS.id()));
    }

    // Проверяет запрет завершения задачи с запланированной зависимостью
    @Test
    void rejectsCompletionWithPlannedDependency() {
        TaskDto dependent = task.withDependencies(
                List.of(
                        new TaskDependencyDto(
                                30L,
                                "Dependency",
                                TaskStatus.planned
                        )
                )
        );
        when(repository.findById(20L)).thenReturn(Optional.of(dependent));
        TaskUpdateDto completion = new TaskUpdateDto(
                "Task",
                "Description",
                5,
                TaskStatus.completed,
                null,
                null
        );

        assertThrows(
                TaskCompletionBlockedException.class,
                () -> service.update(20L, completion, ACCESS.id())
        );
        verify(repository, never()).update(anyLong(), any());
    }

    // Проверяет запрет завершения задачи с начатой зависимостью
    @Test
    void rejectsCompletionWithStartedDependency() {
        TaskDto dependent = task.withDependencies(
                List.of(
                        new TaskDependencyDto(
                                30L,
                                "Dependency",
                                TaskStatus.started
                        )
                )
        );
        when(repository.findById(20L)).thenReturn(Optional.of(dependent));
        TaskUpdateDto completion = new TaskUpdateDto(
                "Task",
                "Description",
                5,
                TaskStatus.completed,
                null,
                null
        );

        assertThrows(
                TaskCompletionBlockedException.class,
                () -> service.update(20L, completion, ACCESS.id())
        );
        verify(repository, never()).update(anyLong(), any());
    }

    // Проверяет завершение задачи с выполненной зависимостью
    @Test
    void completesTaskWithCompletedDependency() {
        TaskDto dependent = task.withDependencies(
                List.of(
                        new TaskDependencyDto(
                                30L,
                                "Dependency",
                                TaskStatus.completed
                        )
                )
        );
        when(repository.findById(20L)).thenReturn(Optional.of(dependent));
        TaskUpdateDto completion = new TaskUpdateDto(
                "Task",
                "Description",
                5,
                TaskStatus.completed,
                null,
                null
        );
        when(repository.update(20L, completion)).thenReturn(Optional.of(task));

        assertEquals(
                dependent.dependencies(), service.update(20L, completion, ACCESS.id())
                        .dependencies()
        );
        verify(repository).update(20L, completion);
    }

    // Проверяет завершение задачи без зависимостей
    @Test
    void completesTaskWithoutDependencies() {
        TaskUpdateDto completion = new TaskUpdateDto(
                "Task",
                "Description",
                5,
                TaskStatus.completed,
                null,
                null
        );
        when(repository.update(20L, completion)).thenReturn(Optional.of(task));

        service.update(20L, completion, ACCESS.id());

        verify(repository).update(20L, completion);
    }

    // Проверяет возможность переименования при невыполненной зависимости
    @Test
    void allowsRenamingTaskWithUnfinishedDependency() {
        when(repository.findById(20L)).thenReturn(
                Optional.of(
                        task.withDependencies(
                                List.of(
                                        new TaskDependencyDto(
                                                30L,
                                                "Dependency",
                                                TaskStatus.planned
                                        )
                                )
                        )
                )
        );
        when(repository.update(20L, update)).thenReturn(Optional.of(task));

        service.update(20L, update, ACCESS.id());

        verify(repository).update(20L, update);
    }

    // Проверяет передачу явного удаления дедлайна в репозиторий
    @Test
    void passesExplicitNullDeadlineToRepository() {
        TaskUpdateDto clearDeadline = new TaskUpdateDto(
                "Task",
                "Description",
                5,
                TaskStatus.planned,
                null,
                null
        );
        when(repository.update(20L, clearDeadline)).thenReturn(Optional.of(task));

        service.update(20L, clearDeadline, ACCESS.id());

        verify(repository).update(20L, clearDeadline);
    }

    // Проверяет удаление задачи с переносом её зависимостей на потомка
    @Test
    void deletesTaskAndReconnectsDependencies() {
        when(repository.findDependencyIds(20L)).thenReturn(List.of(1L, 2L));
        when(repository.findDependentIds(20L)).thenReturn(List.of(30L));

        service.delete(20L, ACCESS.id());

        verify(memberService).checkDeletionAccess(20L, 10L, TaskMemberRole.owner);
        verify(repository, never()).findById(anyLong());
        verify(repository).addDependencyIfAbsent(30L, 1L);
        verify(repository).addDependencyIfAbsent(30L, 2L);
        verify(repository).deleteById(20L);
    }

    // Проверяет отсутствие связи с собой при переносе зависимостей
    @Test
    void doesNotReconnectTaskToItself() {
        when(repository.findDependencyIds(20L)).thenReturn(List.of(30L));
        when(repository.findDependentIds(20L)).thenReturn(List.of(30L));

        service.delete(20L, ACCESS.id());

        verify(repository, never()).addDependencyIfAbsent(30L, 30L);
        verify(repository).deleteById(20L);
    }

    // Проверяет отсутствие поиска и удаления, если нет записи об участии
    @Test
    void deletingMissingTaskDoesNothing() {
        service.delete(999L, ACCESS.id());

        verify(memberService).checkDeletionAccess(999L, 10L, TaskMemberRole.owner);
        verifyNoInteractions(repository);
    }

    // Проверяет запрет удаления задачи без роли владельца
    @Test
    void rejectsDeleteWithoutOwnerRole() {
        doThrow(new TaskAccessDeniedException(20L)).when(memberService)
                .checkDeletionAccess(20L, 10L, TaskMemberRole.owner);

        assertThrows(TaskAccessDeniedException.class, () -> service.delete(20L, ACCESS.id()));
        verify(repository, never()).deleteById(anyLong());
    }

    // Проверяет повторное удаление после исчезновения записи об участии
    @Test
    void repeatedTaskDeletionDoesNotFail() {
        when(memberService.checkDeletionAccess(20L, 10L, TaskMemberRole.owner))
                .thenReturn(true, false);

        service.delete(20L, 10L);
        service.delete(20L, 10L);

        verify(repository).deleteById(20L);
        verify(repository, never()).findById(anyLong());
    }

    // Проверяет добавление зависимости с проверкой прав на обе задачи
    @Test
    void addsDependency() {
        when(repository.findById(30L)).thenReturn(Optional.of(task));

        service.addDependency(20L, 30L, ACCESS.id());

        verify(memberService).requireEditor(20L, 10L);
        verify(memberService).requireAccess(30L, 10L);
        verify(repository).addDependency(20L, 30L);
    }

    // Проверяет запрет зависимости от недоступной задачи
    @Test
    void rejectsDependencyWithoutAccessToTarget() {
        when(repository.findById(30L)).thenReturn(Optional.of(task));
        doThrow(new TaskAccessDeniedException(30L)).when(memberService)
                .requireAccess(30L, 10L);

        assertThrows(
                TaskAccessDeniedException.class, () -> service.addDependency(20L, 30L, ACCESS.id())
        );
        verify(repository, never()).addDependency(anyLong(), anyLong());
    }

    // Проверяет запрет зависимости задачи от самой себя
    @Test
    void rejectsDependencyOnItself() {
        assertThrows(
                TaskSelfDependencyException.class,
                () -> service.addDependency(20L, 20L, ACCESS.id())
        );
    }

    // Проверяет запрет повторного добавления зависимости
    @Test
    void rejectsDuplicateDependency() {
        when(repository.findById(30L)).thenReturn(Optional.of(task));
        when(repository.dependencyExists(20L, 30L)).thenReturn(true);

        assertThrows(
                TaskDependencyAlreadyExistsException.class,
                () -> service.addDependency(20L, 30L, ACCESS.id())
        );
    }

    // Проверяет запрет зависимости от отсутствующей задачи
    @Test
    void rejectsMissingDependencyTask() {
        assertThrows(
                TaskNotFoundException.class, () -> service.addDependency(20L, 999L, ACCESS.id())
        );
    }

    // Проверяет запрет добавления зависимости без права редактирования
    @Test
    void rejectsDependencyWithoutEditorRole() {
        doThrow(new TaskAccessDeniedException(20L)).when(memberService)
                .requireEditor(20L, 10L);

        assertThrows(
                TaskAccessDeniedException.class, () -> service.addDependency(20L, 30L, ACCESS.id())
        );
    }

    // Проверяет запрет связи, создающей цикл зависимостей
    @Test
    void rejectsDependencyCycle() {
        when(repository.findById(30L)).thenReturn(Optional.of(task));
        when(repository.findAllDependencyEdges()).thenReturn(List.of(List.of(30L, 20L)));

        assertThrows(
                TaskDependencyCycleException.class,
                () -> service.addDependency(20L, 30L, ACCESS.id())
        );
        verify(repository, never()).addDependency(anyLong(), anyLong());
    }

    // Проверяет удаление зависимости с проверкой права редактирования
    @Test
    void deletesDependency() {
        when(repository.deleteDependency(20L, 30L)).thenReturn(true);

        service.deleteDependency(20L, 30L, ACCESS.id());

        verify(memberService).checkDeletionAccess(20L, 10L, TaskMemberRole.editor);
        verify(repository).deleteDependency(20L, 30L);
        verify(repository, never()).findById(anyLong());
    }

    // Проверяет успешное удаление уже отсутствующей зависимости
    @Test
    void allowsDeletingMissingDependency() {
        assertDoesNotThrow(() -> service.deleteDependency(20L, 30L, ACCESS.id()));
        assertDoesNotThrow(() -> service.deleteDependency(20L, 30L, ACCESS.id()));
        verify(repository, times(2)).deleteDependency(20L, 30L);
    }

    // Проверяет запрет удаления зависимости без права редактирования
    @Test
    void rejectsDeletingDependencyWithoutEditorRole() {
        doThrow(new TaskAccessDeniedException(20L)).when(memberService)
                .checkDeletionAccess(20L, 10L, TaskMemberRole.editor);

        assertThrows(
                TaskAccessDeniedException.class,
                () -> service.deleteDependency(20L, 30L, ACCESS.id())
        );
        verify(repository, never()).deleteDependency(anyLong(), anyLong());
    }

    // Проверяет отсутствие поиска и удаления связей без записи об участии
    @Test
    void deletingLinksWithoutMembershipDoesNothing() {
        service.deleteDependency(999L, 30L, 10L);
        service.deleteTag(999L, 1L, 10L);

        verify(memberService, times(2)).checkDeletionAccess(999L, 10L, TaskMemberRole.editor);
        verifyNoInteractions(repository, tagService);
    }

    // Проверяет право назначения тега перед добавлением к задаче
    @Test
    void addsTag() {
        service.addTag(20L, 1L, 10L);

        verify(memberService).requireEditor(20L, 10L);
        verify(tagService).requireAssignable(1L, 10L);
        verify(repository).addTag(20L, 1L);
    }

    // Проверяет добавление и удаление тега администратором без участия в задаче
    @Test
    void adminChangesTagsWithoutMembership() {
        when(userService.findById(99L)).thenReturn(
                new UserDto(
                        99L,
                        "admin",
                        UserRole.ADMIN,
                        null
                )
        );

        service.addTag(20L, 1L, 99L);
        service.deleteTag(20L, 1L, 99L);
        service.deleteTag(20L, 1L, 99L);

        verify(repository).addTag(20L, 1L);
        verify(repository, times(2)).deleteTag(20L, 1L);
        verify(tagService).requireAssignable(1L, 99L);
        verify(memberService, times(2)).checkDeletionAccess(20L, 99L, TaskMemberRole.editor);
    }

    // Проверяет ошибку добавления и успешное снятие тега отсутствующей задачи
    @Test
    void adminCannotTagMissingTask() {
        when(userService.findById(99L)).thenReturn(
                new UserDto(
                        99L,
                        "admin",
                        UserRole.ADMIN,
                        null
                )
        );
        when(memberService.checkDeletionAccess(999L, 99L, TaskMemberRole.editor)).thenReturn(true);

        assertThrows(TaskNotFoundException.class, () -> service.addTag(999L, 1L, 99L));
        assertDoesNotThrow(() -> service.deleteTag(999L, 1L, 99L));

        verify(repository, never()).addTag(anyLong(), anyLong());
        verify(repository).deleteTag(999L, 1L);
    }

    // Проверяет сохранение ошибок отсутствующего и повторного тега для
    // администратора
    @Test
    void adminCannotAddMissingOrDuplicateTag() {
        when(userService.findById(99L)).thenReturn(
                new UserDto(
                        99L,
                        "admin",
                        UserRole.ADMIN,
                        null
                )
        );
        doThrow(new TagNotFoundException(999L)).when(tagService)
                .requireAssignable(999L, 99L);
        when(repository.taskTagExists(20L, 1L)).thenReturn(true);

        assertThrows(TagNotFoundException.class, () -> service.addTag(20L, 999L, 99L));
        assertThrows(TaskTagAlreadyExistsException.class, () -> service.addTag(20L, 1L, 99L));

        verify(repository, never()).addTag(anyLong(), anyLong());
        verify(repository, never()).deleteTag(anyLong(), anyLong());
    }

    // Проверяет исключение для отсутствующего тега
    @Test
    void rejectsMissingTag() {
        doThrow(new TagNotFoundException(1L)).when(tagService)
                .requireAssignable(1L, 10L);

        assertThrows(TagNotFoundException.class, () -> service.addTag(20L, 1L, 10L));
        verify(repository, never()).addTag(anyLong(), anyLong());
    }

    // Проверяет, что отказ в назначении чужого тега не создаёт связь с задачей
    @Test
    void rejectsAnotherUsersTag() {
        doThrow(new TagAccessDeniedException(1L)).when(tagService)
                .requireAssignable(1L, 10L);

        assertThrows(TagAccessDeniedException.class, () -> service.addTag(20L, 1L, 10L));

        verify(repository, never()).taskTagExists(anyLong(), anyLong());
        verify(repository, never()).addTag(anyLong(), anyLong());
    }

    // Проверяет запрет повторного добавления тега к задаче
    @Test
    void rejectsDuplicateTag() {
        when(repository.taskTagExists(20L, 1L)).thenReturn(true);

        assertThrows(TaskTagAlreadyExistsException.class, () -> service.addTag(20L, 1L, 10L));
    }

    // Проверяет запрет изменения тегов без права редактирования
    @Test
    void rejectsTagChangeWithoutEditorRole() {
        doThrow(new TaskAccessDeniedException(20L)).when(memberService)
                .requireEditor(20L, 10L);
        doThrow(new TaskAccessDeniedException(20L)).when(memberService)
                .checkDeletionAccess(20L, 10L, TaskMemberRole.editor);

        assertThrows(TaskAccessDeniedException.class, () -> service.addTag(20L, 1L, 10L));
        assertThrows(TaskAccessDeniedException.class, () -> service.deleteTag(20L, 1L, 10L));
        verify(repository, never()).addTag(anyLong(), anyLong());
        verify(repository, never()).deleteTag(anyLong(), anyLong());
        verifyNoInteractions(tagService);
    }

    // Проверяет удаление тега из задачи
    @Test
    void deletesTag() {
        service.deleteTag(20L, 1L, 10L);

        verify(memberService).checkDeletionAccess(20L, 10L, TaskMemberRole.editor);
        verifyNoInteractions(tagService);
        verify(repository, never()).findById(anyLong());
        verify(repository).deleteTag(20L, 1L);
    }

    // Проверяет повторное удаление привязки без поиска самого тега
    @Test
    void repeatedTagDeletionDoesNotFail() {
        service.deleteTag(20L, 1L, 10L);
        service.deleteTag(20L, 1L, 10L);

        verify(repository, times(2)).deleteTag(20L, 1L);
        verifyNoInteractions(tagService);
    }
}
