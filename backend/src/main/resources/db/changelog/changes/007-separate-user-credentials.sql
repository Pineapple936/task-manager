--liquibase formatted sql

--changeset task-manager:007-separate-user-credentials
CREATE TABLE user_credentials (
  user_id BIGINT PRIMARY KEY,
  password_hash VARCHAR(255) NOT NULL,
  CONSTRAINT fk_user_credentials_user
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

INSERT INTO user_credentials (user_id, password_hash)
SELECT id, password_hash FROM users;

ALTER TABLE users DROP COLUMN password_hash;

--rollback ALTER TABLE users ADD COLUMN password_hash VARCHAR(255);
--rollback UPDATE users SET password_hash = user_credentials.password_hash FROM user_credentials WHERE users.id = user_credentials.user_id;
--rollback ALTER TABLE users ALTER COLUMN password_hash SET NOT NULL;
--rollback DROP TABLE user_credentials;
