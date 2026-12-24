create table if not exists player_positions
(
    player_id int not null,
    map_id    int not null,
    x         int not null,
    y         int not null,
    primary key (player_id),
    constraint fk_player_positions_players foreign key (player_id) references players (id) on delete cascade
);
