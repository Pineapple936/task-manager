package com.team.task_manager.repository.task.member;

import static com.team.task_manager.jooq.generated.Tables.TASK_MEMBERS;
import static com.team.task_manager.jooq.generated.Tables.USERS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.team.task_manager.jooq.generated.enums.TaskMemberRole;
import com.team.task_manager.repository.task.entity.TaskMemberDto;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockDataProvider;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JooqTaskMemberRepositoryTest {

    // Проверяет получение участников с именами и ролями
    @Test
    void returnsTaskMembersWithUsernamesAndRoles() {
        DSLContext resultDsl = DSL.using(SQLDialect.POSTGRES);
        var result = resultDsl.newResult(
                TASK_MEMBERS.TASK_ID, TASK_MEMBERS.USER_ID, USERS.USERNAME, TASK_MEMBERS.ROLE
        );
        var owner = resultDsl.newRecord(
                TASK_MEMBERS.TASK_ID, TASK_MEMBERS.USER_ID, USERS.USERNAME, TASK_MEMBERS.ROLE
        );
        owner.values(20L, 10L, "egor", TaskMemberRole.owner);
        result.add(owner);

        JooqTaskMemberRepository repository = repository(
                context -> new MockResult[]{new MockResult(
                        1,
                        result
                )}
        );

        assertEquals(
                List.of(
                        new TaskMemberDto(
                                20L,
                                10L,
                                "egor",
                                TaskMemberRole.owner
                        )
                ), repository.findAll(20L)
        );
    }

    // Проверяет один SQL-запрос для списка из одной или ста задач
    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void loadsBatchWithOneQuery(
            int taskCount
    ) {
        AtomicInteger queries = new AtomicInteger();
        DSLContext resultDsl = DSL.using(SQLDialect.POSTGRES);
        var result = resultDsl.newResult(
                TASK_MEMBERS.TASK_ID, TASK_MEMBERS.USER_ID, USERS.USERNAME, TASK_MEMBERS.ROLE
        );
        var row = resultDsl.newRecord(
                TASK_MEMBERS.TASK_ID, TASK_MEMBERS.USER_ID, USERS.USERNAME, TASK_MEMBERS.ROLE
        );
        row.values(20L, 10L, "egor", TaskMemberRole.owner);
        result.add(row);
        JooqTaskMemberRepository repository = repository(context -> {
            queries.incrementAndGet();
            assertEquals(taskCount, context.bindings().length);
            return new MockResult[]{new MockResult(
                    1,
                    result
            )};
        });
        List<Long> taskIds = LongStream.range(20, 20 + taskCount)
                .boxed()
                .toList();

        assertEquals(
                List.of(
                        new TaskMemberDto(
                                20L,
                                10L,
                                "egor",
                                TaskMemberRole.owner
                        )
                ), repository.findAllByTaskIds(taskIds)
        );
        assertEquals(1, queries.get());
    }

    // Проверяет отсутствие SQL-запроса для пустого списка задач
    @Test
    void emptyBatchDoesNotExecuteQuery() {
        AtomicInteger queries = new AtomicInteger();
        JooqTaskMemberRepository repository = repository(context -> {
            queries.incrementAndGet();
            return new MockResult[]{new MockResult(0)};
        });

        assertEquals(List.of(), repository.findAllByTaskIds(List.of()));
        assertEquals(0, queries.get());
    }

    // Проверяет передачу роли при добавлении участника
    @Test
    void addsMemberWithRequestedRole() {
        JooqTaskMemberRepository repository = repository(context -> {
            assertTrue(
                    context.sql()
                            .contains("\"task_members\"")
            );
            assertEquals("20", String.valueOf(context.bindings()[0]));
            assertEquals("30", String.valueOf(context.bindings()[1]));
            assertEquals("editor", String.valueOf(context.bindings()[2]));
            return new MockResult[]{new MockResult(1)};
        });

        repository.add(20L, 30L, TaskMemberRole.editor);
    }

    // Проверяет результат изменения роли и удаления участника
    @Test
    void reportsRoleUpdateAndMemberDeletion() {
        JooqTaskMemberRepository repository = repository(
                context -> new MockResult[]{new MockResult(1)}
        );

        assertTrue(repository.updateRole(20L, 30L, TaskMemberRole.viewer));
        assertTrue(repository.delete(20L, 30L));
    }

    private static JooqTaskMemberRepository repository(
            MockDataProvider provider
    ) {
        return new JooqTaskMemberRepository(
                DSL.using(new MockConnection(provider), SQLDialect.POSTGRES)
        );
    }
}
