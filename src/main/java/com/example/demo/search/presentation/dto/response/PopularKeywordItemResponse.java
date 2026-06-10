package com.example.demo.search.presentation.dto.response;

public record PopularKeywordItemResponse(
        String keyword,
        long count
) {
}