import { useRef, useState } from "react";
import type { Insight } from "../utils/insights";
import { Icon } from "./Icon";

/** One insight at a time, swiped sideways, with the most important first. */
export function PhoneInsights({ insights }: { insights: Insight[] }) {
  const track = useRef<HTMLUListElement>(null);
  const [current, setCurrent] = useState(0);
  const last = insights.length - 1;

  /** How far the track scrolls to bring a card to the start. */
  const cardLeft = (list: HTMLElement, index: number) =>
    (list.children[index] as HTMLElement).offsetLeft - (list.children[0] as HTMLElement).offsetLeft;

  function followSwipe() {
    const list = track.current;
    if (!list) return;
    // The last card cannot always reach the left edge, so the end of the track counts as the last card.
    if (list.scrollLeft + list.clientWidth >= list.scrollWidth - 2) {
      setCurrent(last);
      return;
    }
    const distances = insights.map((_, index) => Math.abs(cardLeft(list, index) - list.scrollLeft));
    setCurrent(distances.indexOf(Math.min(...distances)));
  }

  function goTo(index: number) {
    const list = track.current;
    if (!list) return;
    setCurrent(index);
    // styles.css decides whether this glides, so reduced motion is respected.
    list.scrollLeft = cardLeft(list, index);
  }

  return (
    <div className="phone-insights">
      <ul aria-label="What your records show" onScroll={followSwipe} ref={track} tabIndex={0}>
        {insights.map((insight, index) => (
          <li key={insight.id}>
            <span aria-hidden="true" className="phone-insight-icon"><Icon name={insight.icon} size={24} /></span>
            <h2>{insight.title}</h2>
            <p>{insight.detail}</p>
            {index === 0 && last > 0 && <span className="phone-insight-first">Most important</span>}
          </li>
        ))}
      </ul>
      {last > 0 && (
        <div className="phone-insight-steps">
          <button aria-label="Previous insight" disabled={current === 0} onClick={() => goTo(current - 1)} type="button">
            <Icon name="chevron-left" size={18} />
          </button>
          <span aria-hidden="true" className="phone-insight-dots">
            {insights.map((insight, index) => <i className={index === current ? "current" : undefined} key={insight.id} />)}
          </span>
          <span aria-live="polite" className="phone-insight-count">{current + 1} of {insights.length}</span>
          <button aria-label="Next insight" disabled={current === last} onClick={() => goTo(current + 1)} type="button">
            <Icon name="chevron-right" size={18} />
          </button>
        </div>
      )}
    </div>
  );
}
