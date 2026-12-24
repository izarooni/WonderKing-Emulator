-- one row for both: player_a is the lower id
create table if not exists feature_friend
(
    player_a   int    not null,
    player_b   int    not null,
    created_at bigint not null,
    primary key (player_a, player_b),
    constraint fk_feature_friend_a foreign key (player_a) references players (id) on delete cascade,
    constraint fk_feature_friend_b foreign key (player_b) references players (id) on delete cascade
);

-- the 10 bytes of the option window as the client sends them
create table if not exists feature_game_options
(
    player_id int           not null,
    options   varbinary(10) not null,
    primary key (player_id),
    constraint fk_feature_game_options foreign key (player_id) references players (id) on delete cascade
);

-- the message box. sender_name isn't a reference: messages stay when the sender is deleted
create table if not exists feature_note
(
    id          int                   not null auto_increment,
    receiver_id int                   not null,
    sender_name varchar(20)           not null,
    sent_at     bigint                not null,
    text        varchar(256)          not null,
    is_read     boolean default false not null,
    primary key (id),
    constraint fk_feature_note foreign key (receiver_id) references players (id) on delete cascade
);
