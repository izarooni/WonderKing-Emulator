create table if not exists game_masters
(
    account_id int     not null,
    enabled    boolean not null,
    primary key (account_id),
    constraint fk_game_masters_users foreign key (account_id) references users (id) on delete cascade
);
