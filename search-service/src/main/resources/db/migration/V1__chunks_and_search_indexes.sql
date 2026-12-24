create extension if not exists vector;

-- One configuration for both languages: PostgreSQL's parser already separates ASCII words from other words, so
-- English words get the English stemmer and Arabic words get the Arabic one, even inside the same sentence.
create text search configuration bilingual (copy = arabic);
alter text search configuration bilingual
    alter mapping for asciiword, asciihword, hword_asciipart with english_stem;

create table language (
    id   smallint primary key,
    code varchar(10) not null unique
);

insert into language (id, code) values (1, 'ar'), (2, 'en');

-- Idempotency record: written in the same transaction as the chunks.
create table processed_event (
    event_id     uuid primary key,
    document_id  uuid        not null,
    chunk_count  integer     not null,
    processed_at timestamptz not null default now()
);

create table document_chunk (
    id            bigint generated always as identity primary key,
    document_id   uuid        not null,
    chunk_index   integer     not null,
    language_id   smallint    not null references language (id),
    title         text        not null,
    content       text        not null,
    -- Title and content after TextNormalizer; queries go through the same normalizer.
    search_text   text        not null,
    search_vector tsvector    not null generated always as (to_tsvector('bilingual', search_text)) stored,
    embedding     vector(384) not null,
    unique (document_id, chunk_index)
);

-- One index per language: each language is searched on its own, and a filter on a shared HNSW index would only be
-- applied after the scan, which can return too few rows.
create index document_chunk_embedding_ar_idx on document_chunk using hnsw (embedding vector_cosine_ops)
    where language_id = 1;
create index document_chunk_embedding_en_idx on document_chunk using hnsw (embedding vector_cosine_ops)
    where language_id = 2;
create index document_chunk_search_vector_idx on document_chunk using gin (search_vector);

-- Running totals from which the average embedding per language is derived (see SearchService).
create table language_embedding_total (
    language_id   smallint primary key references language (id),
    chunk_count   bigint      not null,
    embedding_sum vector(384) not null
);

insert into language_embedding_total (language_id, chunk_count, embedding_sum)
select id, 0, array_fill(0::real, array[384])::vector from language;
