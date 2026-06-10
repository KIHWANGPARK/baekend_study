package com.example.demo.search.application;

import com.example.demo.search.presentation.dto.response.PopularKeywordResponse;

public interface SearchKeywordUsecase {
    void recordKeyword(String keyword);
    PopularKeywordResponse getPopularKeywords(int days, int size);
}