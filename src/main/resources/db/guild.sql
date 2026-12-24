create table if not exists guilds
(
    id           int auto_increment            not null,
    name         varchar_ignorecase(16)        not null,
    notice       varchar(60)        default '' not null,
    created      date                          not null,
    mark         varbinary(491),
    mark_version tinyint            default 0  not null,
    primary key (id),
    constraint uq_guilds_name unique (name)
);

create table if not exists guild_members
(
    player_id int                    not null,
    guild_id  int                    not null,
    grade     tinyint                not null,
    title     varchar(10) default '' not null,
    joined    date                   not null,
    primary key (player_id),
    constraint fk_guild_members_players foreign key (player_id) references players (id) on delete cascade,
    constraint fk_guild_members_guilds foreign key (guild_id) references guilds (id) on delete cascade
);
