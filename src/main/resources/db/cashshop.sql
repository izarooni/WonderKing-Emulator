create table if not exists cash_accounts
(
    account_id int           not null,
    balance    int default 0 not null,
    points     int default 0 not null,
    primary key (account_id),
    constraint fk_cash_accounts_users foreign key (account_id) references users (id) on delete cascade
);

-- duration is the client's duration type, start_time is epoch seconds
create table if not exists cash_items
(
    player_id  int      not null,
    equipped   boolean  not null,
    slot       tinyint  not null,
    item_id    smallint not null,
    quantity   int      not null,
    duration   tinyint  not null,
    start_time int      not null,
    primary key (player_id, equipped, slot),
    constraint fk_cash_items_players foreign key (player_id) references players (id) on delete cascade
);

create table if not exists cash_gifts
(
    id        int         not null auto_increment,
    player_id int         not null,
    type      tinyint     not null,
    sender    varchar(20) not null,
    item_id   smallint    not null,
    quantity  int         not null,
    duration  tinyint     not null,
    sent_at   int         not null,
    primary key (id),
    constraint fk_cash_gifts_players foreign key (player_id) references players (id) on delete cascade
);
create index if not exists idx_cash_gifts_player_id on cash_gifts (player_id);

-- item_id 0 gives balance equal to amount, otherwise amount is the item quantity
create table if not exists cash_coupons
(
    code      varchar(19) not null,
    item_id   smallint    not null,
    amount    int         not null,
    duration  tinyint     not null,
    uses_left int         not null,
    primary key (code)
);

create table if not exists cash_coupon_uses
(
    code       varchar(19) not null,
    account_id int         not null,
    primary key (code, account_id),
    constraint fk_cash_coupon_uses_coupons foreign key (code) references cash_coupons (code) on delete cascade,
    constraint fk_cash_coupon_uses_users foreign key (account_id) references users (id) on delete cascade
);

-- gifts for reaching a level that were given already
create table if not exists level_gifts
(
    player_id int not null,
    level     int not null,
    primary key (player_id, level),
    constraint fk_level_gifts_players foreign key (player_id) references players (id) on delete cascade
);
