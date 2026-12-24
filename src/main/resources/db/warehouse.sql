create table if not exists feature_warehouse
(
    account_id     int     not null,
    money          int     not null,
    bags           tinyint not null,
    version        bigint  not null,
    last_player_id int     not null,
    primary key (account_id),
    constraint fk_feature_warehouse_users foreign key (account_id) references users (id) on delete cascade
);

create table if not exists feature_warehouse_item
(
    account_id int       not null,
    slot       smallint  not null,
    item_id    smallint  not null,
    quantity   int       not null,
    stats      varbinary(11) not null,
    primary key (account_id, slot),
    constraint fk_feature_warehouse_item foreign key (account_id) references feature_warehouse (account_id) on delete cascade
);

create table if not exists feature_warehouse_player
(
    player_id int not null,
    primary key (player_id),
    constraint fk_feature_warehouse_player foreign key (player_id) references players (id) on delete cascade
);
