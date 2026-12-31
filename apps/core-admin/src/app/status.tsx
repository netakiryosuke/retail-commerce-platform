"use client";

import { useState } from "react";

export function Status({ ready }: { ready: boolean }) {
  const [expanded, setExpanded] = useState(false);
  return (
    <section aria-label="動作確認">
      <div>サーバー側のモック応答 <strong data-ready={ready}>{ready ? "正常" : "異常"}</strong></div>
      <button type="button" aria-controls="scope" aria-expanded={expanded}
              onClick={() => setExpanded(!expanded)}>
        {expanded ? "確認範囲を閉じる" : "確認範囲を見る"}
      </button>
      <p id="scope" hidden={!expanded}>この画面では認証、DB・Kafka や基幹 API への接続を行いません。</p>
    </section>
  );
}
