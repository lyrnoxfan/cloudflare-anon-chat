-- 2.0: server-side accounts, reusable friend rooms, custom room numbers.
ALTER TABLE anonymous_sessions ADD COLUMN user_id TEXT;
ALTER TABLE rooms ADD COLUMN owner_session TEXT;
ALTER TABLE rooms ADD COLUMN owner_user TEXT;
ALTER TABLE rooms ADD COLUMN friend_code TEXT;

CREATE TABLE accounts (
  id TEXT PRIMARY KEY,
  username TEXT NOT NULL COLLATE NOCASE UNIQUE,
  nickname TEXT NOT NULL,
  password_hash TEXT NOT NULL,
  salt TEXT NOT NULL,
  iterations INTEGER NOT NULL,
  created INTEGER NOT NULL
);
CREATE UNIQUE INDEX accounts_username ON accounts(username COLLATE NOCASE);
CREATE INDEX accounts_nickname ON accounts(nickname);
CREATE INDEX sessions_user ON anonymous_sessions(user_id);
CREATE INDEX rooms_owner_user ON rooms(owner_user);
CREATE INDEX rooms_owner_session ON rooms(owner_session);
