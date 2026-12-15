CREATE TABLE IF NOT EXISTS games (
    id TEXT NOT NULL PRIMARY KEY,
    finished_at_ms INTEGER NOT NULL,
    winner TEXT CHECK (winner IN ('WHITE', 'BLACK')),
    end_reason TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS game_moves (
    game_id TEXT NOT NULL REFERENCES games(id),
    ply INTEGER NOT NULL CHECK (ply >= 0),
    from_square TEXT NOT NULL,
    to_square TEXT NOT NULL,
    piece_color TEXT NOT NULL,
    piece_type TEXT NOT NULL,
    captured_color TEXT,
    captured_type TEXT,
    promotion TEXT,
    en_passant INTEGER NOT NULL CHECK (en_passant IN (0, 1)),
    PRIMARY KEY (game_id, ply)
);

-- С версии 1.5.0. Отдельная таблица добавляется к базе 1.4.1 без изменения старых строк.
-- Нет строки — условия неизвестны (старая запись). timed = 0 — партия «Без времени».
CREATE TABLE IF NOT EXISTS game_clocks (
    game_id TEXT NOT NULL PRIMARY KEY REFERENCES games(id),
    timed INTEGER NOT NULL CHECK (timed IN (0, 1)),
    initial_ms INTEGER NOT NULL CHECK (initial_ms >= 0),
    increment_ms INTEGER NOT NULL CHECK (increment_ms >= 0),
    white_left_ms INTEGER NOT NULL CHECK (white_left_ms >= 0),
    black_left_ms INTEGER NOT NULL CHECK (black_left_ms >= 0)
);
