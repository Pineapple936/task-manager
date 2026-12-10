package com.team.task_manager.repository.user;

import static com.team.task_manager.jooq.generated.Tables.USERS;
import static com.team.task_manager.jooq.generated.enums.UserRole.USER;

import com.team.task_manager.jooq.generated.tables.records.UsersRecord;
import com.team.task_manager.repository.user.entity.UserDto;
import com.team.task_manager.repository.user.entity.UserRole;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class JooqUserRepository implements UserRepository {
    private final DSLContext dsl;

    @Override
    public long count() {
        return dsl.select(
                DSL.count()
                        .cast(Long.class)
        )
                .from(USERS)
                .fetchSingle()
                .value1();
    }

    @Override
    public List<UserDto> findAll() {
        return dsl.selectFrom(USERS)
                .orderBy(USERS.ID)
                .fetch(JooqUserRepository::toDto);
    }

    @Override
    public Optional<UserDto> findById(
            Long userId
    ) {
        return dsl.selectFrom(USERS)
                .where(USERS.ID.eq(userId))
                .fetchOptional(JooqUserRepository::toDto);
    }

    @Override
    public Optional<UserDto> findByUsername(
            String username
    ) {
        return dsl.selectFrom(USERS)
                .where(USERS.USERNAME.eq(username))
                .fetchOptional(JooqUserRepository::toDto);
    }

    @Override
    public UserDto create(
            String username
    ) {
        UsersRecord user = dsl.insertInto(USERS)
                .set(USERS.USERNAME, username)
                .set(USERS.ROLE, USER)
                .returning()
                .fetchSingle();

        return toDto(user);
    }

    @Override
    public boolean updateRole(
            Long userId,
            UserRole role
    ) {
        return dsl.update(USERS)
                .set(
                        USERS.ROLE,
                        com.team.task_manager.jooq.generated.enums.UserRole.valueOf(role.name())
                )
                .where(USERS.ID.eq(userId))
                .execute() > 0;
    }

    @Override
    public void deleteById(
            Long userId
    ) {
        dsl.deleteFrom(USERS)
                .where(USERS.ID.eq(userId))
                .execute();
    }

    private static UserDto toDto(
            Record record
    ) {
        return new UserDto(
                record.get(USERS.ID),
                record.get(USERS.USERNAME),
                UserRole.valueOf(
                        record.get(USERS.ROLE)
                                .getLiteral()
                ),
                record.get(USERS.CREATED_AT)
        );
    }
}
