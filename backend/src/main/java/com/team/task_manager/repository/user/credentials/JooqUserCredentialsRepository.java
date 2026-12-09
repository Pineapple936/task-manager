package com.team.task_manager.repository.user.credentials;

import static com.team.task_manager.jooq.generated.Tables.USER_CREDENTIALS;

import com.team.task_manager.repository.user.credentials.entity.UserCredentialsDto;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class JooqUserCredentialsRepository implements UserCredentialsRepository {
    private final DSLContext dsl;

    @Override
    public Optional<UserCredentialsDto> findByUserId(
            Long userId
    ) {
        return dsl.selectFrom(USER_CREDENTIALS)
                .where(USER_CREDENTIALS.USER_ID.eq(userId))
                .fetchOptional(JooqUserCredentialsRepository::toDto);
    }

    @Override
    public void create(
            Long userId,
            String passwordHash
    ) {
        dsl.insertInto(USER_CREDENTIALS)
                .set(USER_CREDENTIALS.USER_ID, userId)
                .set(USER_CREDENTIALS.PASSWORD_HASH, passwordHash)
                .execute();
    }

    private static UserCredentialsDto toDto(
            Record record
    ) {
        return new UserCredentialsDto(
                record.get(USER_CREDENTIALS.USER_ID),
                record.get(USER_CREDENTIALS.PASSWORD_HASH)
        );
    }
}
