package com.team.task_manager.repository.tag;

import static com.team.task_manager.jooq.generated.Tables.TAGS;
import static com.team.task_manager.jooq.generated.Tables.TASK_MEMBERS;
import static com.team.task_manager.jooq.generated.Tables.TASK_TAGS;
import static com.team.task_manager.jooq.generated.Tables.USERS;

import com.team.task_manager.repository.tag.entity.TagWithOwnerDto;
import com.team.task_manager.repository.tag.entity.TagDto;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class JooqTagRepository implements TagRepository {
    private final DSLContext dsl;

    @Override
    public Optional<TagDto> create(
            String name,
            Long ownerUserId
    ) {
        return dsl.insertInto(TAGS)
                .set(TAGS.NAME, name)
                .set(TAGS.OWNER_USER_ID, ownerUserId)
                .onConflictDoNothing()
                .returningResult(TAGS.ID, TAGS.NAME, TAGS.OWNER_USER_ID)
                .fetchOptional(JooqTagRepository::toDto);
    }

    @Override
    public boolean update(
            Long tagId,
            String name
    ) {
        return dsl.update(TAGS)
                .set(TAGS.NAME, name)
                .where(TAGS.ID.eq(tagId))
                .execute() == 1;
    }

    @Override
    public void deleteById(
            Long tagId
    ) {
        dsl.deleteFrom(TAGS)
                .where(TAGS.ID.eq(tagId))
                .execute();
    }

    @Override
    public List<TagWithOwnerDto> findAll() {
        return dsl.select(TAGS.ID, TAGS.NAME, TAGS.OWNER_USER_ID, USERS.USERNAME)
                .from(TAGS)
                .leftJoin(USERS)
                .on(USERS.ID.eq(TAGS.OWNER_USER_ID))
                .orderBy(TAGS.ID)
                .fetch(JooqTagRepository::toWithOwnerDto);
    }

    @Override
    public List<TagWithOwnerDto> findAll(
            Long userId
    ) {
        return dsl.select(TAGS.ID, TAGS.NAME, TAGS.OWNER_USER_ID, USERS.USERNAME)
                .from(TAGS)
                .leftJoin(USERS)
                .on(USERS.ID.eq(TAGS.OWNER_USER_ID))
                .where(TAGS.OWNER_USER_ID.isNull())
                .or(TAGS.OWNER_USER_ID.eq(userId))
                .orderBy(TAGS.ID)
                .fetch(JooqTagRepository::toWithOwnerDto);
    }

    @Override
    public List<TagWithOwnerDto> findVisible(
            Long userId
    ) {
        return dsl.select(TAGS.ID, TAGS.NAME, TAGS.OWNER_USER_ID, USERS.USERNAME)
                .from(TAGS)
                .leftJoin(USERS)
                .on(USERS.ID.eq(TAGS.OWNER_USER_ID))
                .where(TAGS.OWNER_USER_ID.isNull())
                .or(TAGS.OWNER_USER_ID.eq(userId))
                .orExists(
                        dsl.selectOne()
                                .from(TASK_TAGS)
                                .join(TASK_MEMBERS)
                                .on(TASK_MEMBERS.TASK_ID.eq(TASK_TAGS.TASK_ID))
                                .where(TASK_TAGS.TAG_ID.eq(TAGS.ID))
                                .and(TASK_MEMBERS.USER_ID.eq(userId))
                )
                .orderBy(TAGS.ID)
                .fetch(JooqTagRepository::toWithOwnerDto);
    }

    @Override
    public boolean existsById(
            Long tagId
    ) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from(TAGS)
                        .where(TAGS.ID.eq(tagId))
        );
    }

    @Override
    public Optional<TagWithOwnerDto> findById(
            Long tagId
    ) {
        return dsl.select(TAGS.ID, TAGS.NAME, TAGS.OWNER_USER_ID, USERS.USERNAME)
                .from(TAGS)
                .leftJoin(USERS)
                .on(USERS.ID.eq(TAGS.OWNER_USER_ID))
                .where(TAGS.ID.eq(tagId))
                .fetchOptional(JooqTagRepository::toWithOwnerDto);
    }

    private static TagDto toDto(
            Record record
    ) {
        return new TagDto(
                record.get(TAGS.ID),
                record.get(TAGS.NAME),
                record.get(TAGS.OWNER_USER_ID)
        );
    }

    private static TagWithOwnerDto toWithOwnerDto(
            Record record
    ) {
        return new TagWithOwnerDto(
                record.get(TAGS.ID),
                record.get(TAGS.NAME),
                record.get(TAGS.OWNER_USER_ID),
                record.get(USERS.USERNAME)
        );
    }
}
