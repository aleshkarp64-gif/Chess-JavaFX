CREATE TABLE IF NOT EXISTS players (
    id INTEGER PRIMARY KEY,
    nick TEXT NOT NULL,
    nick_key TEXT NOT NULL UNIQUE,
    salt BLOB NOT NULL,
    password_hash BLOB NOT NULL,
    elo INTEGER NOT NULL DEFAULT 1200
);

CREATE TABLE IF NOT EXISTS friendships (
    sender INTEGER NOT NULL REFERENCES players(id),
    recipient INTEGER NOT NULL REFERENCES players(id),
    state TEXT NOT NULL CHECK (state IN ('pending', 'accepted', 'declined')),
    CHECK(sender <> recipient)
);

CREATE UNIQUE INDEX IF NOT EXISTS friendship_pair
    ON friendships(min(sender, recipient), max(sender, recipient));

CREATE TABLE IF NOT EXISTS rated_games (
    id TEXT PRIMARY KEY NOT NULL,
    finished_at_ms INTEGER NOT NULL,
    white_id INTEGER NOT NULL REFERENCES players(id),
    black_id INTEGER NOT NULL REFERENCES players(id),
    white_before INTEGER NOT NULL,
    black_before INTEGER NOT NULL,
    white_delta INTEGER NOT NULL,
    result TEXT NOT NULL,
    reason TEXT NOT NULL,
    CHECK(white_id <> black_id)
);
