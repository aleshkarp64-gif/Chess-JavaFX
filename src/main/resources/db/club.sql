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

-- С версии 1.5.0: контроль и финальные остатки рейтинговой партии, в той же транзакции, что Elo.
CREATE TABLE IF NOT EXISTS rated_game_clocks (
    game_id TEXT NOT NULL PRIMARY KEY REFERENCES rated_games(id),
    timed INTEGER NOT NULL CHECK (timed IN (0, 1)),
    initial_ms INTEGER NOT NULL CHECK (initial_ms >= 0),
    increment_ms INTEGER NOT NULL CHECK (increment_ms >= 0),
    white_left_ms INTEGER NOT NULL CHECK (white_left_ms >= 0),
    black_left_ms INTEGER NOT NULL CHECK (black_left_ms >= 0)
);
