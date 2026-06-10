package com.example.demo.search.application;

import co.elastic.clients.elasticsearch._types.aggregations.Aggregation;
import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.json.JsonData;
import com.example.demo.search.infrastructure.ProductSearchRepository;
import com.example.demo.search.infrastructure.dto.ProductDocument;
import com.example.demo.search.presentation.dto.request.IndexConfigRequest;
import com.example.demo.search.presentation.dto.request.ProductIndexRequest;
import com.example.demo.search.presentation.dto.response.IndexStatusResponse;
import com.example.demo.search.presentation.dto.response.IndexUpdateResponse;
import com.example.demo.search.presentation.dto.response.ProductFilterAggregationResponse;
import com.example.demo.search.presentation.dto.response.ProductFilterBucketResponse;
import com.example.demo.search.presentation.dto.response.ProductSearchResponse;
import com.example.demo.search.presentation.dto.response.ProductSuggestItemResponse;
import com.example.demo.search.presentation.dto.response.ProductSuggestResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.client.elc.ElasticsearchAggregations;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SearchService implements SearchUsecase {

    private final ElasticsearchOperations operations;
    private final ProductSearchRepository repository;
    private final SearchKeywordUsecase searchKeywordUsecase;

    public ProductDocument indexProduct(ProductIndexRequest request) {
        Instant updatedAt = Instant.now();
        ProductDocument doc = new ProductDocument(
                null,
                request.name(),
                request.brand(),
                request.category(),
                request.price(),
                updatedAt
        );
        return repository.save(doc);
    }

    public IndexUpdateResponse applyProductIndexConfig(IndexConfigRequest request) {
        IndexOperations ops = operations.indexOps(ProductDocument.class);
        boolean created = false;
        boolean settingsUpdated = false;
        boolean mappingUpdated = false;

        if (!ops.exists()) {
            Document settings = Document.create();
            if (request.numberOfShards() != null) {
                settings.put("index.number_of_shards", request.numberOfShards());
            }
            if (request.numberOfReplicas() != null) {
                settings.put("index.number_of_replicas", request.numberOfReplicas());
            }
            created = ops.create(settings);
            mappingUpdated = ops.putMapping(ops.createMapping(ProductDocument.class));
        } else {
            mappingUpdated = ops.putMapping(ops.createMapping(ProductDocument.class));
        }

        return new IndexUpdateResponse(created, settingsUpdated, mappingUpdated);
    }

    public IndexStatusResponse getProductIndexStatus() {
        IndexOperations ops = operations.indexOps(ProductDocument.class);
        boolean exists = ops.exists();
        Map<String, Object> settings = exists ? new HashMap<>(ops.getSettings()) : Map.of();
        Map<String, Object> mapping = exists ? new HashMap<>(ops.getMapping()) : Map.of();
        return new IndexStatusResponse(exists, settings, mapping);
    }

    public ProductSearchResponse searchProducts(String keyword, String category, Pageable pageable) {
        if (keyword != null && !keyword.isBlank()) {
            searchKeywordUsecase.recordKeyword(keyword);
        }

        NativeQuery query = NativeQuery.builder()
                .withQuery(q -> q.bool(b -> {
                    if (keyword != null && !keyword.isBlank()) {
                        b.must(m -> m.match(
                                mm -> mm
                                        .field("name")
                                        .query(keyword)
                                        .operator(Operator.And)
                        ));
                    }
                    if (category != null && !category.isBlank()) {
                        b.filter(f -> f.term(
                                t -> t.field("category").value(category)));
                    }
                    return b;
                }))
                .withPageable(pageable)
                .build();

        SearchHits<ProductDocument> hits = operations.search(query, ProductDocument.class);
        List<ProductDocument> items = hits.getSearchHits().stream()
                .map(SearchHit::getContent)
                .toList();

        return new ProductSearchResponse(hits.getTotalHits(), items);
    }

    public ProductSuggestResponse suggestProducts(String keyword, int size) {
        if (keyword == null || keyword.isBlank()) {
            return new ProductSuggestResponse(List.of());
        }

        NativeQuery query = NativeQuery.builder()
                .withQuery(q -> q.matchPhrasePrefix(m -> m
                        .field("name")
                        .query(keyword)))
                .withPageable(PageRequest.of(0, size))
                .build();

        SearchHits<ProductDocument> hits = operations.search(query, ProductDocument.class);

        List<ProductSuggestItemResponse> items = hits.getSearchHits().stream()
                .map(SearchHit::getContent)
                .map(doc -> new ProductSuggestItemResponse(
                        doc.getId(),
                        doc.getName(),
                        doc.getBrand()
                ))
                .toList();

        return new ProductSuggestResponse(items);
    }

    public ProductFilterAggregationResponse aggregateProductFilters(String keyword) {
        NativeQuery query = NativeQuery.builder()
                .withQuery(q -> q.bool(b -> {
                    if (keyword != null && !keyword.isBlank()) {
                        b.must(m -> m.match(mm -> mm
                                .field("name")
                                .query(keyword)));
                    }
                    return b;
                }))
                .withMaxResults(0)
                .withAggregation("brands", Aggregation.of(a -> a
                        .terms(t -> t.field("brand"))))
                .withAggregation("categories", Aggregation.of(a -> a
                        .terms(t -> t.field("category"))))
                .withAggregation("priceRanges", Aggregation.of(a -> a
                        .range(r -> r
                                .field("price")
                                .ranges(range -> range.key("0-50000").to(50000.0))
                                .ranges(range -> range.key("50000-100000").from(50000.0).to(100000.0))
                                .ranges(range -> range.key("100000+").from(100000.0)))))
                .build();

        SearchHits<ProductDocument> hits = operations.search(query, ProductDocument.class);
        ElasticsearchAggregations aggregations = (ElasticsearchAggregations) hits.getAggregations();

        List<ProductFilterBucketResponse> brands = getBuckets(aggregations, "brands");
        List<ProductFilterBucketResponse> categories = getBuckets(aggregations, "categories");
        List<ProductFilterBucketResponse> priceRanges = getRangeBuckets(aggregations, "priceRanges");

        return new ProductFilterAggregationResponse(brands, categories, priceRanges);
    }

    private List<ProductFilterBucketResponse> getBuckets(ElasticsearchAggregations aggregations, String name) {
        var agg = aggregations.get(name);
        if (agg == null) return List.of();
        return agg.aggregation().getAggregate().sterms().buckets().array().stream()
                .map(b -> new ProductFilterBucketResponse(b.key().stringValue(), b.docCount()))
                .toList();
    }

    private List<ProductFilterBucketResponse> getRangeBuckets(ElasticsearchAggregations aggregations, String name) {
        var agg = aggregations.get(name);
        if (agg == null) return List.of();
        return agg.aggregation().getAggregate().range().buckets().array().stream()
                .map(b -> new ProductFilterBucketResponse(b.key(), b.docCount()))
                .toList();
    }
}