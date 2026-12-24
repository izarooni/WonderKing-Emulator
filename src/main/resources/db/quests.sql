create table if not exists quest_progress
(
    player_id       int                   not null,
    quest_id        int                   not null,
    completed       boolean               not null,
    kills           varchar(64)           not null,
    mission_cleared boolean default false not null,
    elapsed         bigint  default 0     not null,
    primary key (player_id, quest_id),
    constraint fk_quest_progress_players foreign key (player_id) references players (id) on delete cascade
);
