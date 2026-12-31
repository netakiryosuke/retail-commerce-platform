import type { ReactNode } from "react";
import "./style.css";

export const metadata = { title: "基幹売上管理 | 開発環境" };

export default function Layout({ children }: { children: ReactNode }) {
  return <html lang="ja"><body>{children}</body></html>;
}
