import { useEffect, useState } from "react";
import { listHeadlines, type Headline } from "../api/newsApi";
import { formatDate } from "../utils/dates";
import { Icon } from "./Icon";

/** Official announcements, each opening on its publisher's own website. */
export function NewsList() {
  const [headlines, setHeadlines] = useState<Headline[] | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let current = true;
    listHeadlines().then(
      (loaded) => { if (current) setHeadlines(loaded); },
      () => { if (current) setFailed(true); },
    );
    return () => {
      current = false;
    };
  }, []);

  if (failed || headlines?.length === 0) return <p className="overview-empty">News is not available right now.</p>;
  if (!headlines) return <p className="overview-empty" role="status">Loading news…</p>;
  return (
    <>
      <ul aria-label="Financial news" className="news-list">
        {headlines.map((item) => (
          <li key={item.url}>
            <a href={item.url} rel="noopener noreferrer" target="_blank">
              <span className="news-source">{item.source} · {formatDate(item.publishedAt.slice(0, 10))}</span>
              <strong>{item.title}</strong>
              <Icon name="external" size={16} />
            </a>
          </li>
        ))}
      </ul>
      <p className="overview-empty">Official announcements that can affect prices and interest rates.</p>
    </>
  );
}
