import { ApiError, apiJson } from "./client";

export interface Headline {
  source: string;
  title: string;
  url: string;
  publishedAt: string;
}

export async function listHeadlines(): Promise<Headline[]> {
  const headlines = await apiJson<Headline[]>("/api/v1/news/headlines");
  if (!Array.isArray(headlines) || headlines.some((item) => !item.url?.startsWith("https://"))) {
    throw new ApiError(502, "FINWATCH returned invalid news.");
  }
  return headlines;
}
