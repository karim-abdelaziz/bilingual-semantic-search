# Bilingual semantic search

Upload documents in Arabic or English, then search in either language. An Arabic question finds the English document that answers it, and the other way round, without translating anything.

Two Spring Boot services talk through Kafka. Embeddings come from an open multilingual model that runs on the CPU inside the search service, so there is no paid API and no API key.

**Stack:** Java 21 · Spring Boot 4.2 · Spring Security with Keycloak 26 · Apache Kafka 4 (KRaft) · PostgreSQL 18 with pgvector (HNSW) · ONNX Runtime · Flyway · Testcontainers · Docker Compose

## Architecture

```mermaid
flowchart LR
    client([Client])
    keycloak[Keycloak]

    subgraph ingestion [ingestion-service]
        upload[Upload API]
        relay[Outbox relay]
        statusListener[Status listener]
    end

    subgraph search [search-service]
        indexer[Chunk, embed, store]
        api[Search API]
        model[[multilingual-e5-small]]
    end

    ingestionDb[(ingestion DB<br/>documents, outbox)]
    searchDb[(search DB<br/>chunks, vectors)]
    uploaded{{documents.uploaded.v1}}
    dlt{{documents.uploaded.v1.dlt}}
    processed{{documents.processed.v1}}

    client -- "1 · get a token" --> keycloak
    client -- "2 · POST /api/documents<br/>admin" --> upload
    client -- "2 · GET /api/search<br/>admin or reader" --> api
    keycloak -. public keys .-> ingestion
    keycloak -. public keys .-> search
    upload -- one transaction --> ingestionDb
    ingestionDb --> relay --> uploaded --> indexer
    indexer --> searchDb
    indexer -. after retries .-> dlt
    indexer --> processed --> statusListener --> ingestionDb
    indexer --- model
    api --- model
    api --> searchDb
```

## Run it

You need Docker with about 4 GB of free memory. The first build downloads roughly 1.8 GB, including the 490 MB model and the 265 MB Keycloak image; later starts need no network.

```bash
cp .env.example .env
docker compose up --build --wait
./scripts/load-samples.sh
```

The script signs in as the demo admin, uploads the eight documents in [`samples/`](samples) and waits until each one is `INDEXED`. On Windows, run it in Git Bash.

| Service | Address |
| --- | --- |
| ingestion-service | http://localhost:8081 |
| search-service | http://localhost:8082 |
| Keycloak | http://localhost:8180 (console user `admin`) |

`docker compose down` stops everything; add `-v` to delete the data as well.

## Get a token

Every request needs a bearer token from Keycloak; only the health endpoints are open. The imported realm has two demo users, whose passwords come from `.env`:

| User | Realm role | Upload and read status | Search |
| --- | --- | --- | --- |
| `demo-admin` | `admin` | yes | yes |
| `demo-reader` | `reader` | no, `403` | yes |

```bash
ADMIN=$(./scripts/token.sh admin)
READER=$(./scripts/token.sh reader)
```

A token is valid for five minutes, Keycloak's default. The script sends this request:

```bash
curl http://localhost:8180/realms/bilingual-search/protocol/openid-connect/token \
  -d grant_type=password -d client_id=demo-cli -d username=demo-reader -d password=reader-local-only
```

## Example requests

Upload a document. The response is `202 Accepted`, because indexing happens afterwards:

```bash
curl -i -H "Authorization: Bearer $ADMIN" -F "file=@samples/honey-bees.en.md" http://localhost:8081/api/documents
curl -H "Authorization: Bearer $ADMIN" http://localhost:8081/api/documents/{id}    # PENDING, then INDEXED or FAILED
```

Files must be UTF-8 `.txt` or `.md`, up to 256 KB. The optional `title` field overrides the title taken from the first heading or the file name.

Ask in Arabic, find English. This asks for "bread without commercial yeast":

```bash
printf '%s' 'خبز بدون خميرة صناعية' | curl -H "Authorization: Bearer $READER" -G http://localhost:8082/api/search --data-urlencode q@- -d limit=1
```

```json
{
  "query": "خبز بدون خميرة صناعية",
  "results": [
    {
      "documentId": "6d65d823-6802-4041-b30b-1dc6bfe67c5d",
      "title": "sourdough.en.txt",
      "snippet": "Baking bread with a sourdough starter Sourdough bread rises without packaged yeast. …",
      "language": "en",
      "score": 0.0164,
      "similarity": 0.799,
      "matchedBy": ["SEMANTIC"]
    }
  ]
}
```

The query is piped in because curl on Windows garbles Arabic arguments.

Ask in English, find Arabic. The first result is the Arabic article about desert navigation:

```bash
curl -H "Authorization: Bearer $READER" -G http://localhost:8082/api/search --data-urlencode "q=finding your way at night using the stars" -d limit=1
```

(Numbers and snippet shortened.) Results with the sample documents, both languages searched:

| Query | First result | Right document |
| --- | --- | --- |
| خبز بدون خميرة صناعية | Sourdough (en) | 1st |
| finding your way at night using the stars | الاهتداء بالنجوم في الصحراء (ar) | 1st |
| الاسطرلاب (spelled without hamza) | الاهتداء بالنجوم في الصحراء (ar), also by keyword | 1st |
| Fresnel | A short history of lighthouses (en), also by keyword | 1st |
| كيف يصنع النحل العسل؟ (How do bees make honey?) | زراعة نخيل التمر (ar) | 2nd |
| How are date palms pollinated? | How honey bees make honey (en) | 2nd |

| Parameter | Meaning |
| --- | --- |
| `q` | The query, up to 500 characters |
| `language` | Optional: `ar` or `en`, to restrict the language of the results |
| `limit` | 1 to 50, default 10 |

`score` is the fused rank score and only orders the results of one query. `similarity` is the cosine similarity. With this model even unrelated texts often reach 0.7 to 0.8, and texts in the same language score higher than texts in different ones, so results are not always in order of `similarity`. A search always returns the nearest documents, even if none of them is a good answer.

Errors, including `401` and `403`, are standard `application/problem+json` responses.

## Design decisions

**No event is lost between the database and Kafka.** The upload stores the document and an outbox row in one transaction. A relay sends outbox rows to Kafka and deletes them once the broker has acknowledged them. If the service dies in between, the row is still there and is sent again.

**Redelivery is harmless.** Delivery is at least once, so the consumer records each event id in the same transaction as the chunks. A repeated event skips the work, does not touch the chunks, and only reports the status again. That last part matters: a crash after the commit but before the status message would otherwise leave the document `PENDING` for ever.

**Failures end somewhere visible.** A failing event is retried with exponential backoff and then moved to the dead-letter topic, and the document becomes `FAILED`. Malformed events skip the retries. The trade-off is that retries block their partition for a few seconds, which keeps the order of events simple.

**Each service owns its data.** They have separate databases with separate logins. The event carries the text, so the search service never calls back, and status returns as an event. This is why uploads are limited to 256 KB: larger files would need object storage and a reference in the event.

**Hybrid search.** Vector search finds meaning across languages; keyword search is better at names and exact terms. The two lists are merged with reciprocal rank fusion, which uses only ranks and so avoids comparing two unrelated scales. The keyword side requires every query term to match. A looser rule would let a document in the query's own language win on one shared word, which would bury the cross-language results.

**Arabic keyword matching.** Writers vary in how they use hamza, taa marbuta, alef maqsura, diacritics and tatweel, so index and query are both folded to one spelling. A single PostgreSQL text search configuration then stems Arabic words with the Arabic stemmer and English words with the English one, even in a mixed sentence. The original text is kept for display and for the embedding.

**The model is replaceable.** `EmbeddingModel` is a small interface; the E5 implementation adds the `query:` and `passage:` prefixes that the model was trained with. A model with a different vector size also needs a migration and re-indexing.

**Correcting the language bias.** The model places texts of the same language closer together, whatever they are about. With plain cosine ranking, an Arabic question about honey put the English honey article fourth, behind unrelated Arabic texts. So each language is searched separately, and a hit is judged by how far it stands out from the query's average similarity to that language. The averages come from running totals that are updated in the same transaction as the chunks. In the [benchmark](#benchmark) this raises the share of questions with the right document in first place from 53% to 76%. The correction starts once both languages have at least three chunks.

**The services only verify tokens.** Both are OAuth2 resource servers: they check signature, issuer, audience and expiry with Keycloak's public keys and never call Keycloak for a request. Each service states its own access rules; the parts they share, reading realm roles and shaping `401` and `403` responses, are in the small `security-support` module.

**One issuer, two addresses.** A token names its issuer, and that name has to match on the host and inside the containers. Keycloak therefore always issues tokens for its public address, `http://localhost:8180`, while the services read the public keys from `http://keycloak:8080` on the internal network.

**Every search gets its own query plan.** After a few calls PostgreSQL may reuse a generic plan, and that plan parsed the text form of the query vector again for every row it compared. Turning off server-side prepared statements in the search service cut the median search time in the benchmark from 65 to 28 ms.

**One HNSW index per language.** pgvector applies a filter after the HNSW scan, so a language filter on one shared index could return too few rows. Partial indexes avoid that.

## Tests

```bash
mvn verify
```

This runs the unit tests (chunking, normalization, rank fusion, upload validation, access rules) and integration tests against real Kafka and PostgreSQL containers: event to search result in both directions, a redelivered event, a failing event that reaches the dead-letter topic, an unreadable event, the outbox and the status updates. Docker must be running.

The access tests use signed tokens from a small stand-in for Keycloak and cover missing, expired and foreign tokens as well as every role. The integration tests test each service on its own and use a small stand-in for the model to stay fast. To also test the real model, export it and set its folder:

```bash
docker build --target model --output models/e5 .
EMBEDDING_MODEL_DIR="$PWD/models/e5" mvn -pl search-service -am test
```

## Benchmark

```bash
./scripts/benchmark.sh
```

This takes about five minutes and writes [`benchmark/results.md`](benchmark/results.md), which has the complete tables. It needs Docker, Java 21, Maven and, on Windows, Git Bash. The first run also downloads the test data (2.2 MB) and, unless Docker has it cached, the model (490 MB).

**Method.** [XQuAD](https://github.com/google-deepmind/xquad) has 240 Wikipedia paragraphs with 1,190 questions, professionally translated, so every question and paragraph exists in Arabic and in English. A question counts as answered when the search returns the paragraph it was written for. The benchmark uses the service's own indexing and search code with its default settings, and nothing was tuned on these questions. The data is pinned to one commit, checked by checksum and not included here, because its licence is CC BY-SA 4.0.

### Both languages in one collection

This is the case the bias correction was made for. Half of the paragraphs are stored in Arabic and the other half in English, so each question has one right document. A second collection swaps the halves. The table shows recall@1 (the right document comes first), with recall@10 in brackets:

| Question → document | Cosine | Cosine, bias corrected | Hybrid, bias corrected |
| --- | --- | --- | --- |
| Arabic → English | 0.10 (0.51) | 0.59 (0.94) | 0.59 (0.94) |
| English → Arabic | 0.13 (0.71) | 0.59 (0.98) | 0.58 (0.98) |
| Arabic → Arabic | 0.93 (1.00) | 0.90 (0.98) | 0.90 (0.98) |
| English → English | 0.97 (1.00) | 0.97 (1.00) | 0.97 (1.00) |
| All | 0.53 (0.80) | 0.76 (0.98) | 0.76 (0.98) |
| All, MRR@10 | 0.61 | 0.84 | 0.84 |

- With plain cosine similarity, a document in the other language rarely comes first, because the model prefers the language of the question. The correction fixes most of that and costs up to three points on Arabic questions about Arabic documents.
- Keyword search adds almost nothing here. It requires every term of the query to match, which full questions rarely achieve. It is meant for names and short queries, and this data does not measure those.

### One language at a time

With the `language` filter the bias does not matter. All 240 paragraphs are stored in both languages:

| Question → documents | Recall@1 | Recall@5 | Recall@10 | MRR@10 |
| --- | --- | --- | --- | --- |
| Arabic → English | 0.69 | 0.89 | 0.94 | 0.78 |
| English → Arabic | 0.79 | 0.96 | 0.98 | 0.86 |
| Arabic → Arabic | 0.89 | 0.98 | 0.99 | 0.93 |
| English → English | 0.95 | 1.00 | 1.00 | 0.97 |

These are the hybrid results; cosine alone is within half a point.

### Speed

Measured on a laptop with an Intel Core i7-13620H and 16 GB of memory, with Windows 11 and PostgreSQL in Docker Desktop. One question at a time against 905 chunks, both languages searched, without HTTP and token checks:

| Step | p50 | p95 |
| --- | --- | --- |
| Embedding the question | 6.8 ms | 9.6 ms |
| Database and fusion | 20.6 ms | 27.5 ms |
| Total | 27.6 ms | 35.5 ms |

HNSW compared with exact search, for the 50 nearest vectors:

| Vectors | HNSW recall@50 | HNSW p50 / p95 | Exact p50 / p95 |
| --- | --- | --- | --- |
| 493 | 1.00 | 1.4 / 1.8 ms | 1.0 / 1.1 ms |
| 10,000 | 0.97 | 1.7 / 7.9 ms | 3.6 / 4.7 ms |
| 50,000 | 0.84 | 1.8 / 2.5 ms | 21.1 / 29.1 ms |

A few hundred chunks do not need an index, and PostgreSQL scans the table by itself at that size, so the quality results above are those of exact search. The index pays off from thousands of chunks. At 50,000 it misses about one in six of the nearest 50, so a collection of that size should be tested with a higher `SEARCH_HNSW_EF_SEARCH`.

### Limits of these numbers

- 240 paragraphs are a small collection; more documents mean more competition and lower recall.
- The questions were written with the paragraph in view and are longer and clearer than typical search queries. The Arabic texts are translations.
- With 1,190 questions per direction, differences of two or three points can be chance.
- The 10,000 and 50,000 vectors are mostly synthetic mixes of real ones. They show how speed grows, but recall on real text may differ.

## Configuration

| Variable | Service | Default |
| --- | --- | --- |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | both | none, required |
| `KAFKA_BOOTSTRAP_SERVERS` | both | none, required |
| `OIDC_ISSUER_URI` | both | none, required; the issuer named in the tokens |
| `OIDC_JWK_SET_URI` | both | none, required; where the service reads Keycloak's public keys |
| `OIDC_AUDIENCE` | both | `bilingual-search` |
| `SERVER_PORT` | both | `8081` / `8082` |
| `MAX_UPLOAD_SIZE` | ingestion | `256KB` |
| `OUTBOX_POLL_INTERVAL` | ingestion | `500ms` |
| `OUTBOX_BATCH_SIZE` | ingestion | `20` |
| `EMBEDDING_MODEL_DIR` | search | none, required; set in the image |
| `EMBEDDING_PROVIDER` | search | `onnx-e5` |
| `EMBEDDING_BATCH_SIZE` | search | `16` |
| `CHUNK_MAX_CHARS` | search | `600` |
| `INDEXING_MAX_RETRIES` | search | `3` |
| `INDEXING_RETRY_INITIAL_INTERVAL` | search | `1s` |
| `INDEXING_RETRY_MULTIPLIER` | search | `2.0` |
| `SEARCH_CANDIDATES` | search | `50` |
| `SEARCH_RRF_K` | search | `60` |
| `SEARCH_HNSW_EF_SEARCH` | search | `100` |
| `SEARCH_BIAS_CORRECTION_MIN_CHUNKS` | search | `3` |

Docker Compose reads its passwords and host ports from `.env`; [`.env.example`](.env.example) has values for local use. Keycloak adds `KEYCLOAK_ADMIN_PASSWORD`, `DEMO_ADMIN_PASSWORD`, `DEMO_READER_PASSWORD` and `KEYCLOAK_PORT` (`8180`) to them. `openssl rand -base64 24` generates a password for anything beyond your own machine. To run a service from an IDE, start `postgres`, `kafka` and `keycloak` with Compose and use the `local` Spring profile.

## Known limits

- Keycloak runs in development mode over plain HTTP and forgets changes when its container is recreated. The demo client uses the password grant, which is handy on a command line but has no place in a real application. Ports are published on localhost only.
- A chunk's language is decided by its dominant script. Everything that is not Arabic counts as English.
- Closely related topics can still rank above the right document in the other language: across languages, the right document comes first in about six of ten benchmark questions.
- Documents cannot be updated or deleted, and uploading a file twice creates two documents.
- Dead-lettered events have to be replayed by hand.

## Continuous integration

[`ci.yaml`](.github/workflows/ci.yaml) runs `mvn verify` and builds both images on every push and pull request. The images are built without the model, which avoids a 490 MB download each time, and are not published.

## License

[MIT](LICENSE). The embedding model and the benchmark dataset are downloaded separately and keep their own licenses.
