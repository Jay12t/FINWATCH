package com.finwatch.news.api;

import com.finwatch.news.application.Headline;
import com.finwatch.news.application.NewsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/news")
class NewsController {
    private final NewsService news;

    NewsController(NewsService news) {
        this.news = news;
    }

    @GetMapping("/headlines")
    List<Headline> headlines() {
        return news.headlines();
    }
}
