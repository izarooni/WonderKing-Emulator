create table if not exists player_jobs
(
    player_id    int               not null,
    job2         tinyint default 0 not null,
    job3         tinyint default 0 not null,
    job4         tinyint default 0 not null,
    stat_points  int     default 0 not null,
    hp           int     default 0 not null,
    mp           int     default 0 not null,
    primary key (player_id),
    constraint fk_player_jobs_players foreign key (player_id) references players (id) on delete cascade
);
-- the highest level doesn't fit in a tinyint
alter table players alter column level smallint default 1 not null;
