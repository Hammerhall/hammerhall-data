-- sport-data-v1 — ключи, проверки, внешние ключи, индексы. Выполнять после загрузки данных.
-- Сгенерировано из описания схемы; руками не править.

-- первичные ключи
ALTER TABLE competitions ADD CONSTRAINT competitions_pkey PRIMARY KEY (id);
ALTER TABLE teams ADD CONSTRAINT teams_pkey PRIMARY KEY (id);
ALTER TABLE players ADD CONSTRAINT players_pkey PRIMARY KEY (id);
ALTER TABLE matches ADD CONSTRAINT matches_pkey PRIMARY KEY (id);
ALTER TABLE lineups ADD CONSTRAINT lineups_pkey PRIMARY KEY (match_id, player_id);
ALTER TABLE events ADD CONSTRAINT events_pkey PRIMARY KEY (match_id, seq);
ALTER TABLE shots ADD CONSTRAINT shots_pkey PRIMARY KEY (match_id, event_seq);
ALTER TABLE viewers ADD CONSTRAINT viewers_pkey PRIMARY KEY (id);
ALTER TABLE broadcasts ADD CONSTRAINT broadcasts_pkey PRIMARY KEY (match_id);
ALTER TABLE viewing_sessions ADD CONSTRAINT viewing_sessions_pkey PRIMARY KEY (match_id, viewer_id);

-- уникальность
ALTER TABLE teams ADD CONSTRAINT teams_name_key UNIQUE (name);
ALTER TABLE players ADD CONSTRAINT players_team_id_shirt_no_key UNIQUE (team_id, shirt_no);
ALTER TABLE matches ADD CONSTRAINT matches_competition_id_home_team_id_away_team_id_key UNIQUE (competition_id, home_team_id, away_team_id);
ALTER TABLE viewers ADD CONSTRAINT viewers_movie_user_id_key UNIQUE (movie_user_id);
ALTER TABLE viewers ADD CONSTRAINT viewers_movie_subscription_id_key UNIQUE (movie_subscription_id);

-- допустимые значения и проверки
ALTER TABLE players ADD CONSTRAINT players_role_check CHECK (role IN ('gk', 'def', 'mid', 'fwd'));
ALTER TABLE matches ADD CONSTRAINT matches_result_check CHECK (home_team_id <> away_team_id AND home_goals >= 0 AND away_goals >= 0);
ALTER TABLE events ADD CONSTRAINT events_kind_check CHECK (kind IN ('period_start', 'pass', 'shot', 'goal', 'period_end'));
ALTER TABLE events ADD CONSTRAINT events_timing_check CHECK (half BETWEEN 1 AND 2 AND clock_sec BETWEEN 0 AND 2700 AND received_at >= occurred_at);
ALTER TABLE events ADD CONSTRAINT events_kind_fields_check CHECK ((kind IN ('period_start','period_end')) = (player_id IS NULL) AND (player_id IS NULL) = (team_id IS NULL) AND (kind = 'pass') = (recipient_id IS NOT NULL AND completed IS NOT NULL) AND (recipient_id IS NULL) = (completed IS NULL) AND (kind = 'goal') = (shot_seq IS NOT NULL));
ALTER TABLE shots ADD CONSTRAINT shots_outcome_check CHECK (outcome IN ('goal', 'saved', 'off_target'));
ALTER TABLE shots ADD CONSTRAINT shots_ranges_check CHECK (x BETWEEN 0 AND 100 AND y BETWEEN 0 AND 68 AND xg_permille BETWEEN 0 AND 1000);
ALTER TABLE viewers ADD CONSTRAINT viewers_access_check CHECK (access_from < access_until);
ALTER TABLE broadcasts ADD CONSTRAINT broadcasts_period_check CHECK (stream_started_at < stream_ended_at);
ALTER TABLE viewing_sessions ADD CONSTRAINT viewing_sessions_device_check CHECK (device IN ('tv', 'mobile', 'web'));
ALTER TABLE viewing_sessions ADD CONSTRAINT viewing_sessions_period_check CHECK (joined_at < left_at);

-- внешние ключи
ALTER TABLE teams ADD CONSTRAINT teams_competition_id_fkey FOREIGN KEY (competition_id) REFERENCES competitions (id);
ALTER TABLE players ADD CONSTRAINT players_team_id_fkey FOREIGN KEY (team_id) REFERENCES teams (id);
ALTER TABLE matches ADD CONSTRAINT matches_competition_id_fkey FOREIGN KEY (competition_id) REFERENCES competitions (id);
ALTER TABLE matches ADD CONSTRAINT matches_home_team_id_fkey FOREIGN KEY (home_team_id) REFERENCES teams (id);
ALTER TABLE matches ADD CONSTRAINT matches_away_team_id_fkey FOREIGN KEY (away_team_id) REFERENCES teams (id);
ALTER TABLE lineups ADD CONSTRAINT lineups_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id);
ALTER TABLE lineups ADD CONSTRAINT lineups_player_id_fkey FOREIGN KEY (player_id) REFERENCES players (id);
ALTER TABLE events ADD CONSTRAINT events_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id);
ALTER TABLE events ADD CONSTRAINT events_team_id_fkey FOREIGN KEY (team_id) REFERENCES teams (id);
ALTER TABLE events ADD CONSTRAINT events_match_id_player_id_fkey FOREIGN KEY (match_id, player_id) REFERENCES lineups (match_id, player_id);
ALTER TABLE events ADD CONSTRAINT events_match_id_recipient_id_fkey FOREIGN KEY (match_id, recipient_id) REFERENCES lineups (match_id, player_id);
ALTER TABLE events ADD CONSTRAINT events_match_id_shot_seq_fkey FOREIGN KEY (match_id, shot_seq) REFERENCES events (match_id, seq);
ALTER TABLE shots ADD CONSTRAINT shots_match_id_event_seq_fkey FOREIGN KEY (match_id, event_seq) REFERENCES events (match_id, seq);
ALTER TABLE broadcasts ADD CONSTRAINT broadcasts_match_id_fkey FOREIGN KEY (match_id) REFERENCES matches (id);
ALTER TABLE viewing_sessions ADD CONSTRAINT viewing_sessions_match_id_fkey FOREIGN KEY (match_id) REFERENCES broadcasts (match_id);
ALTER TABLE viewing_sessions ADD CONSTRAINT viewing_sessions_viewer_id_fkey FOREIGN KEY (viewer_id) REFERENCES viewers (id);

-- индексы (внешние ключи и поиск по времени)
CREATE INDEX teams_competition_id_idx ON teams (competition_id);
CREATE INDEX matches_home_team_id_idx ON matches (home_team_id);
CREATE INDEX matches_away_team_id_idx ON matches (away_team_id);
CREATE INDEX matches_kickoff_at_idx ON matches (kickoff_at);
CREATE INDEX lineups_player_id_idx ON lineups (player_id);
CREATE INDEX events_team_id_idx ON events (team_id);
CREATE INDEX events_match_id_player_id_idx ON events (match_id, player_id);
CREATE INDEX events_match_id_recipient_id_idx ON events (match_id, recipient_id);
CREATE INDEX events_match_id_shot_seq_idx ON events (match_id, shot_seq);
CREATE INDEX events_received_at_idx ON events (received_at);
CREATE INDEX viewing_sessions_viewer_id_idx ON viewing_sessions (viewer_id);
