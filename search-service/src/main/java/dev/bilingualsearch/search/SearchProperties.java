package dev.bilingualsearch.search;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param candidates   how many chunks each of the two searches contributes before fusion
 * @param rrfK         the reciprocal rank fusion constant; larger values flatten the advantage of the top ranks
 * @param hnswEfSearch size of the HNSW candidate list; larger is more accurate and slower
 * @param biasCorrectionMinChunks chunks needed in every language before the language bias is corrected
 */
@ConfigurationProperties("search")
record SearchProperties(int candidates, int rrfK, int hnswEfSearch, int biasCorrectionMinChunks) {
}
