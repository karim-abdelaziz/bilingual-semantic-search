create table document_status (
    id   smallint primary key,
    code varchar(20) not null unique
);

insert into document_status (id, code) values (1, 'PENDING'), (2, 'INDEXED'), (3, 'FAILED');

create table document (
    id             uuid primary key,
    title          varchar(200) not null,
    filename       varchar(255) not null,
    content        text         not null,
    status_id      smallint     not null references document_status (id),
    chunk_count    integer,
    failure_reason varchar(500),
    created_at     timestamptz  not null default now(),
    updated_at     timestamptz  not null default now()
);

-- Holds only events that are not on Kafka yet: the relay deletes a row once the broker has acknowledged it.
create table outbox_event (
    id         bigint generated always as identity primary key,
    topic      varchar(249) not null,
    record_key varchar(100) not null,
    payload    text         not null,
    created_at timestamptz  not null default now()
);
