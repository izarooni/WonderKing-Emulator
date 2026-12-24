create table if not exists users
(
    id       int      not null auto_increment,
    username varchar(20)  not null,
    password varchar(255) not null,
    primary key (id)
);

create table if not exists players
(
    account_id int                 not null,
    id         int                 not null auto_increment,
    username   varchar(20)             not null,
    exp        bigint  default 0   not null,
    hair       smallint             not null,
    eyes       smallint             not null,
    str        smallint default 0   not null,
    dex        smallint default 0   not null,
    `int`      smallint default 0   not null,
    luk        smallint default 0   not null,
    vitality   smallint default 0   not null,
    wisdom     smallint default 0   not null,
    map_id     int     default 301 not null,
    money      int     default 0   not null,
    attraction int     default 0   not null,
    level      tinyint  default 1   not null,
    job        tinyint  default 0   not null,
    gender     tinyint              not null,
    primary key (id),
    constraint fk_players_users foreign key (account_id) references users (id) on delete cascade
);
-- place in the character list; null: saved before the column existed
alter table players add column if not exists login_position tinyint;

create table if not exists storage
(
    player_id      int,
    item_id        smallint not null,
    quantity       int     not null,
    inventory_slot tinyint  not null,
    constraint fk_storage_players foreign key (player_id) references players (id) on delete cascade
);
-- null: saved before the column existed. 'Parked': kept in the table because the item is unknown or did not fit
alter table storage add column if not exists storage_type varchar(16);
alter table storage add column if not exists item_level tinyint default 0 not null;
alter table storage add column if not exists rarity tinyint default 0 not null;
alter table storage add column if not exists add_option1 tinyint default 0 not null;
alter table storage add column if not exists add_option2 tinyint default 0 not null;
alter table storage add column if not exists add_option3 tinyint default 0 not null;
alter table storage add column if not exists option1 smallint default 0 not null;
alter table storage add column if not exists option2 smallint default 0 not null;
alter table storage add column if not exists option3 smallint default 0 not null;

create table if not exists storage_bags
(
    player_id    int         not null,
    storage_type varchar(16) not null,
    bags         tinyint     not null,
    primary key (player_id, storage_type),
    constraint fk_storage_bags_players foreign key (player_id) references players (id) on delete cascade
);
create index if not exists idx_storage_player_id on storage (player_id);
create unique index if not exists idx_users_username on users (username);