package com.finwatch.news.application;

import java.time.Instant;

/** One official announcement. The full text stays on the publisher's own website. */
public record Headline(String source, String title, String url, Instant publishedAt) {
}
