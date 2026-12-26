package com.finwatch.news.application;

import com.finwatch.feeds.PublicFeed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Headlines from central banks that allow their announcements to be shared when they are named as the
 * source. The feeds are the same for everyone, so nothing about a person is ever sent to them.
 */
@Service
public class NewsService {
    private static final Logger LOGGER = LoggerFactory.getLogger(NewsService.class);
    private static final Duration FRESH_FOR = Duration.ofHours(1);
    private static final Duration RETRY_AFTER = Duration.ofMinutes(5);
    private static final int PER_SOURCE = 3;
    private static final int MAX_TITLE = 300;

    private final List<Feed> feeds;
    private final PublicFeed fetcher;
    private final Clock clock;
    private final Map<String, List<Headline>> latest = new LinkedHashMap<>();
    private Instant refreshAt = Instant.MIN;

    @Autowired
    NewsService(
            PublicFeed fetcher,
            @Value("${finwatch.news.federal-reserve-feed}") String federalReserveFeed,
            @Value("${finwatch.news.ecb-feed}") String ecbFeed) {
        this(List.of(
                new Feed("Federal Reserve", federalReserveFeed, "www.federalreserve.gov"),
                new Feed("European Central Bank", ecbFeed, "www.ecb.europa.eu")), fetcher, Clock.systemUTC());
    }

    NewsService(List<Feed> feeds, PublicFeed fetcher, Clock clock) {
        this.feeds = feeds;
        this.fetcher = fetcher;
        this.clock = clock;
    }

    /** Newest first. A source that cannot be reached keeps its last headlines, and is tried again soon. */
    public synchronized List<Headline> headlines() {
        Instant now = clock.instant();
        if (!now.isBefore(refreshAt)) {
            boolean complete = true;
            for (Feed feed : feeds) {
                try {
                    latest.put(feed.source(), read(feed));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    complete = false;
                } catch (Exception exception) {
                    LOGGER.warn("News feed failed; source={}, exceptionType={}",
                            feed.source(), exception.getClass().getSimpleName());
                    complete = false;
                }
            }
            refreshAt = now.plus(complete ? FRESH_FOR : RETRY_AFTER);
        }
        return latest.values().stream()
                .flatMap(List::stream)
                .sorted(Comparator.comparing(Headline::publishedAt).reversed())
                .toList();
    }

    private List<Headline> read(Feed feed) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // A feed is outside input: no DTDs means no entity tricks.
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setExpandEntityReferences(false);
        NodeList items = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(fetcher.fetch(feed.address())))
                .getElementsByTagName("item");
        List<Headline> headlines = new ArrayList<>();
        for (int index = 0; index < items.getLength(); index++) {
            Element item = (Element) items.item(index);
            String title = text(item, "title");
            String link = text(item, "link");
            if (!title.isEmpty() && title.length() <= MAX_TITLE && isOfficial(link, feed.host())) {
                headlines.add(new Headline(feed.source(), title, link,
                        ZonedDateTime.parse(text(item, "pubDate"), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()));
            }
        }
        return headlines.stream()
                .sorted(Comparator.comparing(Headline::publishedAt).reversed())
                .limit(PER_SOURCE)
                .toList();
    }

    private static String text(Element item, String name) {
        NodeList found = item.getElementsByTagName(name);
        return found.getLength() == 0 ? "" : found.item(0).getTextContent().strip().replaceAll("\\s+", " ");
    }

    private static boolean isOfficial(String link, String host) {
        try {
            URI uri = URI.create(link);
            return "https".equals(uri.getScheme()) && host.equals(uri.getHost()) && uri.getUserInfo() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    record Feed(String source, String address, String host) {
    }
}
