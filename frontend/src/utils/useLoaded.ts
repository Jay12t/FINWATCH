import { useEffect, useRef, useState } from "react";

/**
 * Loads data whenever the key changes. Older data is dropped at once, so figures never stay on
 * screen under a different choice, and an answer that arrives late is ignored.
 */
export function useLoaded<T>(key: string, load: () => Promise<T>, failure: string) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const latest = useRef({ load, failure });
  latest.current = { load, failure };

  useEffect(() => {
    let active = true;
    setData(null);
    setError("");
    latest.current.load().then(
      (loaded) => { if (active) setData(loaded); },
      (problem: unknown) => {
        if (active) setError(problem instanceof Error ? problem.message : latest.current.failure);
      },
    );
    return () => {
      active = false;
    };
  }, [key, attempt]);

  return { data, error, retry: () => setAttempt((count) => count + 1) };
}
