package dev.bilingualsearch.search;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SearchController {

    record SearchResponse(String query, List<SearchResult> results) {
    }

    private final SearchService service;

    SearchController(SearchService service) {
        this.service = service;
    }

    @GetMapping("/api/search")
    SearchResponse search(@RequestParam @NotBlank @Size(max = 500) String q,
                          @RequestParam(required = false) Language language,
                          @RequestParam(defaultValue = "10") @Min(1) @Max(50) int limit) {
        return new SearchResponse(q, service.search(q, language, limit));
    }
}
