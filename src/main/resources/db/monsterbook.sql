create table if not exists monsterbook_cards
(
    player_id int      not null,
    item_id   smallint not null,
    quantity  int      not null,
    primary key (player_id, item_id),
    constraint fk_monsterbook_cards_players foreign key (player_id) references players (id) on delete cascade
);
