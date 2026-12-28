import type { ReactNode } from "react";
import "./style.css";

export const metadata = { title: "ストアフロント | 開発環境" };

export default function Layout({ children }: { children: ReactNode }) {
  return <html lang="ja"><body>{children}</body></html>;
}
