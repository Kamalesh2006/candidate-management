package com.example.candidates.repository.search;

import com.example.candidates.domain.search.CandidateSearchDocument;
import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;

public interface CandidateSearchRepository extends ElasticsearchRepository<CandidateSearchDocument, Long> {
}
