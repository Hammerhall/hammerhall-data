-- game-data-v1 — ключи, проверки, внешние ключи, индексы. Выполнять после загрузки данных.
-- Сгенерировано из описания схемы; руками не править.

-- первичные ключи
ALTER TABLE games ADD CONSTRAINT games_pkey PRIMARY KEY (id);
ALTER TABLE players ADD CONSTRAINT players_pkey PRIMARY KEY (id);
ALTER TABLE matches ADD CONSTRAINT matches_pkey PRIMARY KEY (id);
ALTER TABLE participants ADD CONSTRAINT participants_pkey PRIMARY KEY (match_id, seat);
ALTER TABLE ticks ADD CONSTRAINT ticks_pkey PRIMARY KEY (match_id, tick_no);
ALTER TABLE tick_positions ADD CONSTRAINT tick_positions_pkey PRIMARY KEY (match_id, tick_no, seat);
ALTER TABLE mailbox_messages ADD CONSTRAINT mailbox_messages_pkey PRIMARY KEY (match_id, seat, seq);
ALTER TABLE replication_frames ADD CONSTRAINT replication_frames_pkey PRIMARY KEY (match_id, tick_no, seat);

-- уникальность
ALTER TABLE games ADD CONSTRAINT games_title_key UNIQUE (title);
ALTER TABLE players ADD CONSTRAINT players_movie_user_id_key UNIQUE (movie_user_id);
ALTER TABLE players ADD CONSTRAINT players_movie_subscription_id_key UNIQUE (movie_subscription_id);
ALTER TABLE participants ADD CONSTRAINT participants_match_id_player_id_key UNIQUE (match_id, player_id);

-- допустимые значения и проверки
ALTER TABLE players ADD CONSTRAINT players_access_check CHECK (access_from < access_until);
ALTER TABLE matches ADD CONSTRAINT matches_clock_check CHECK (tick_ms > 0 AND tick_count > 0);
ALTER TABLE participants ADD CONSTRAINT participants_position_check CHECK (spawn_x BETWEEN 0 AND 31 AND spawn_y BETWEEN 0 AND 31);
ALTER TABLE tick_positions ADD CONSTRAINT tick_positions_grid_check CHECK (x BETWEEN 0 AND 31 AND y BETWEEN 0 AND 31);
ALTER TABLE mailbox_messages ADD CONSTRAINT mailbox_messages_status_check CHECK (status IN ('applied', 'expired'));
ALTER TABLE mailbox_messages ADD CONSTRAINT mailbox_messages_movement_check CHECK (abs(dx) + abs(dy) = 1);
ALTER TABLE mailbox_messages ADD CONSTRAINT mailbox_messages_applied_check CHECK ((status = 'applied') = (applied_tick IS NOT NULL));
ALTER TABLE replication_frames ADD CONSTRAINT replication_frames_status_check CHECK (status IN ('received', 'lost'));
ALTER TABLE replication_frames ADD CONSTRAINT replication_frames_delivery_check CHECK ((status = 'received') = (received_ms IS NOT NULL));

-- внешние ключи
ALTER TABLE matches ADD CONSTRAINT matches_game_id_fkey FOREIGN KEY (game_id) REFERENCES games (id);
ALTER TABLE participants ADD CONSTRAINT participants_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id);
ALTER TABLE participants ADD CONSTRAINT participants_player_id_fkey FOREIGN KEY (player_id) REFERENCES players (id);
ALTER TABLE ticks ADD CONSTRAINT ticks_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id);
ALTER TABLE tick_positions ADD CONSTRAINT tick_positions_match_id_tick_no_fkey FOREIGN KEY (match_id, tick_no) REFERENCES ticks (match_id, tick_no);
ALTER TABLE tick_positions ADD CONSTRAINT tick_positions_match_id_seat_fkey FOREIGN KEY (match_id, seat) REFERENCES participants (match_id, seat);
ALTER TABLE mailbox_messages ADD CONSTRAINT mailbox_messages_match_id_seat_fkey FOREIGN KEY (match_id, seat) REFERENCES participants (match_id, seat);
ALTER TABLE mailbox_messages ADD CONSTRAINT mailbox_messages_match_id_client_tick_fkey FOREIGN KEY (match_id, client_tick) REFERENCES ticks (match_id, tick_no);
ALTER TABLE mailbox_messages ADD CONSTRAINT mailbox_messages_match_id_applied_tick_fkey FOREIGN KEY (match_id, applied_tick) REFERENCES ticks (match_id, tick_no);
ALTER TABLE replication_frames ADD CONSTRAINT replication_frames_match_id_tick_no_fkey FOREIGN KEY (match_id, tick_no) REFERENCES ticks (match_id, tick_no);
ALTER TABLE replication_frames ADD CONSTRAINT replication_frames_match_id_seat_fkey FOREIGN KEY (match_id, seat) REFERENCES participants (match_id, seat);

-- индексы (внешние ключи и поиск по времени)
CREATE INDEX matches_game_id_idx ON matches (game_id);
CREATE INDEX matches_started_at_idx ON matches (started_at);
CREATE INDEX participants_player_id_idx ON participants (player_id);
CREATE INDEX tick_positions_match_id_seat_idx ON tick_positions (match_id, seat);
CREATE INDEX mailbox_messages_match_id_client_tick_idx ON mailbox_messages (match_id, client_tick);
CREATE INDEX mailbox_messages_match_id_applied_tick_idx ON mailbox_messages (match_id, applied_tick);
CREATE INDEX replication_frames_match_id_seat_idx ON replication_frames (match_id, seat);
