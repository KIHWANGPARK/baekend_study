package com.example.demo.search.application;

import co.elastic.clients.elasticsearch._types.aggregations.Aggregation;
import com.example.demo.search.infrastructure.SearchKeywordRepository;
import com.example.demo.search.infrastructure.dto.SearchKeywordDocument;
import com.example.demo.search.presentation.dto.response.PopularKeywordItemResponse;
import com.example.demo.search.presentation.dto.response.PopularKeywordResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.elasticsearch.client.elc.ElasticsearchAggregations;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
@RequiredArgsConstructor
public class SearchKeywordService implements SearchKeywordUsecase {

    private final SearchKeywordRepository repository;
    private final ElasticsearchOperations operations;

    public void recordKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return;
        }

        String trimmed = keyword.trim();

        SearchKeywordDocument document = new SearchKeywordDocument(
                null,
                trimmed,
                trimmed.toLowerCase(),
                Instant.now()
        );

        repository.save(document);
    }

    public PopularKeywordResponse getPopularKeywords(int days, int size) {
        Instant from = Instant.now().minus(days, ChronoUnit.DAYS);

        NativeQuery query = NativeQuery.builder()
                .withQuery(q -> q.range(r -> r
                        .date(d -> d
                                .field("searchedAt")
                                .gte(from.toString()))))
                .withMaxResults(0)
                .withAggregation("popularKeywords", Aggregation.of(a -> a
                        .terms(t -> t
                                .field("normalizedKeyword")
                                .size(size))))
                .build();

        SearchHits<SearchKeywordDocument> hits = operations.search(query, SearchKeywordDocument.class);
        ElasticsearchAggregations aggregations = (ElasticsearchAggregations) hits.getAggregations();

        var agg = aggregations.get("popularKeywords");
        if (agg == null) return new PopularKeywordResponse(List.of());

        List<PopularKeywordItemResponse> items = agg.aggregation().getAggregate()
                .sterms().buckets().array().stream()
                .map(b -> new PopularKeywordItemResponse(b.key().stringValue(), b.docCount()))
                .toList();

        return new PopularKeywordResponse(items);
    }
}