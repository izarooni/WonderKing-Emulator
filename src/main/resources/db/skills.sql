create table if not exists player_skills
(
    player_id      int              not null,
    skill_id       smallint         not null,
    level          tinyint          not null,
    cooldown_until bigint default 0 not null,
    primary key (player_id, skill_id),
    constraint fk_player_skills_players foreign key (player_id) references players (id) on delete cascade
);

create table if not exists player_skill_info
(
    player_id    int           not null,
    skill_points int default 0 not null,
    keyboard     varbinary(498),
    primary key (player_id),
    constraint fk_player_skill_info_players foreign key (player_id) references players (id) on delete cascade
);

create table if not exists player_hotkeys
(
    player_id int      not null,
    slot      tinyint  not null,
    type      tinyint  not null,
    target_id smallint not null,
    primary key (player_id, slot),
    constraint fk_player_hotkeys_players foreign key (player_id) references players (id) on delete cascade
);
