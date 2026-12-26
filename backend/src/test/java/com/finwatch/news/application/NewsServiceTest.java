package com.finwatch.news.application;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class NewsServiceTest {
    private final Map<String, String> feeds = new HashMap<>();
    private Instant now = Instant.parse("2026-12-26T10:00:00Z");
    private int fetches;
    private final NewsService news = new NewsService(
            List.of(new NewsService.Feed("Bank A", "a", "a.example"), new NewsService.Feed("Bank B", "b", "b.example")),
            address -> {
                fetches++;
                if (!feeds.containsKey(address)) {
                    throw new IOException("offline");
                }
                return feeds.get(address).getBytes(StandardCharsets.UTF_8);
            },
            new Clock() {
                @Override
                public ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    return now;
                }
            });

    @Test
    void mergesTheNewestFromEachSourceAndKeepsThemForAnHour() {
        feeds.put("a", feed(item("Old", "https://a.example/1", 1), item("  Rates &amp;\n prices ", "https://a.example/4", 4),
                item("Two", "https://a.example/2", 2), item("Three", "https://a.example/3", 3)));
        feeds.put("b", feed(item("B news", "https://b.example/5", 5)));

        assertThat(titles()).containsExactly("B news", "Rates & prices", "Three", "Two");
        assertThat(news.headlines().getFirst().source()).isEqualTo("Bank B");
        now = now.plus(Duration.ofMinutes(59));
        titles();
        assertThat(fetches).isEqualTo(2);
        now = now.plus(Duration.ofMinutes(1));
        titles();
        assertThat(fetches).isEqualTo(4);
    }

    @Test
    void refusesLinksThatLeaveThePublishersWebsite() {
        feeds.put("a", feed(item("Script", "javascript:alert(1)", 1), item("Elsewhere", "https://evil.example/a.example", 1),
                item("Not secure", "http://a.example/1", 1), item("Disguised", "https://a.example@evil.example/", 1),
                item("Good", "https://a.example/1", 1)));

        assertThat(titles()).containsExactly("Good");
    }

    @Test
    void keepsTheLastHeadlinesWhenAFeedFailsAndRetriesSoon() {
        feeds.put("a", feed(item("Kept", "https://a.example/1", 1)));
        assertThat(titles()).containsExactly("Kept");

        feeds.put("a", "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><rss><channel><item><title>&e;</title></item></channel></rss>");
        feeds.put("b", feed(item("Back", "https://b.example/2", 2)));
        assertThat(titles()).containsExactly("Kept");
        now = now.plus(Duration.ofMinutes(5));
        assertThat(titles()).containsExactly("Back", "Kept");
    }

    private List<String> titles() {
        return news.headlines().stream().map(Headline::title).toList();
    }

    private static String feed(String... items) {
        return "<rss><channel><title>Feed</title>" + String.join("", items) + "</channel></rss>";
    }

    private static String item(String title, String link, int day) {
        return "<item><title>" + title + "</title><link><![CDATA[" + link + "]]></link><pubDate>"
                + java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
                        java.time.LocalDate.of(2026, 12, day).atStartOfDay(ZoneOffset.UTC))
                + "</pubDate></item>";
    }
}
