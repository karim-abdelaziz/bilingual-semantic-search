# Benchmark results

Written by `scripts/benchmark.sh` on 2026-12-25 with Java 21 on Windows 11, 16 logical processors.

## Quality, one language at a time

480 documents in 905 chunks: 240 paragraphs, each stored in both languages. The language filter restricts the results to the language of the documents, so the bias correction does not apply. 1190 questions per row.

| Question → documents | Ranking | Recall@1 | Recall@5 | Recall@10 | MRR@10 |
| --- | --- | --- | --- | --- | --- |
| ar → ar | Cosine | 0.884 | 0.980 | 0.986 | 0.927 |
| ar → ar | Hybrid | 0.887 | 0.981 | 0.986 | 0.929 |
| ar → en | Cosine | 0.693 | 0.889 | 0.939 | 0.778 |
| ar → en | Hybrid | 0.693 | 0.889 | 0.939 | 0.778 |
| en → ar | Cosine | 0.789 | 0.959 | 0.983 | 0.863 |
| en → ar | Hybrid | 0.789 | 0.959 | 0.983 | 0.863 |
| en → en | Cosine | 0.949 | 0.998 | 0.999 | 0.970 |
| en → en | Hybrid | 0.954 | 0.998 | 0.999 | 0.973 |

## Quality, both languages in one collection

Two collections of 240 documents (457 and 448 chunks). In each, half of the paragraphs are stored in Arabic and the other half in English; the second collection swaps the halves. No language filter. 1190 questions per row, and four times as many in the rows for all directions.

| Question → document | Ranking | Recall@1 | Recall@5 | Recall@10 | MRR@10 |
| --- | --- | --- | --- | --- | --- |
| ar → ar | Cosine | 0.926 | 0.986 | 0.995 | 0.955 |
| ar → ar | Cosine, bias corrected | 0.897 | 0.975 | 0.984 | 0.933 |
| ar → ar | Hybrid, bias corrected | 0.902 | 0.976 | 0.985 | 0.936 |
| ar → en | Cosine | 0.099 | 0.370 | 0.509 | 0.207 |
| ar → en | Cosine, bias corrected | 0.594 | 0.889 | 0.940 | 0.718 |
| ar → en | Hybrid, bias corrected | 0.594 | 0.889 | 0.940 | 0.718 |
| en → ar | Cosine | 0.129 | 0.547 | 0.709 | 0.295 |
| en → ar | Cosine, bias corrected | 0.588 | 0.942 | 0.977 | 0.732 |
| en → ar | Hybrid, bias corrected | 0.584 | 0.941 | 0.976 | 0.729 |
| en → en | Cosine | 0.969 | 0.999 | 1.000 | 0.983 |
| en → en | Cosine, bias corrected | 0.966 | 0.998 | 1.000 | 0.981 |
| en → en | Hybrid, bias corrected | 0.967 | 0.998 | 1.000 | 0.981 |
| All | Cosine | 0.531 | 0.725 | 0.803 | 0.610 |
| All | Cosine, bias corrected | 0.762 | 0.951 | 0.975 | 0.841 |
| All | Hybrid, bias corrected | 0.762 | 0.951 | 0.975 | 0.841 |

## Speed of a hybrid search

496 questions, one at a time, 905 chunks, both languages searched. Without HTTP and token checks.

| Step | p50 | p95 |
| --- | --- | --- |
| Embedding the question | 6.8 ms | 9.6 ms |
| Database and fusion | 20.6 ms | 27.5 ms |
| Total | 27.6 ms | 35.5 ms |

For comparison, `select 1` takes 0.9 ms (p50) on the same connection, and a search needs several round trips.

## HNSW compared with exact search

The 50 nearest vectors for 480 questions, with the service's settings (`m` and `ef_construction` at their defaults, `ef_search` 100). The first row holds the real English chunks. The larger collections add synthetic vectors, each a random mix of two real ones with some noise, so they show how speed grows, not how good the answers are. Recall is the share of the exact results that HNSW also returns.

| Vectors | Recall@50 | HNSW p50 | HNSW p95 | Exact p50 | Exact p95 |
| --- | --- | --- | --- | --- | --- |
| 493 | 1.000 | 1.4 ms | 1.8 ms | 1.0 ms | 1.1 ms |
| 10,000 | 0.971 | 1.7 ms | 7.9 ms | 3.6 ms | 4.7 ms |
| 50,000 | 0.835 | 1.8 ms | 2.5 ms | 21.1 ms | 29.1 ms |
