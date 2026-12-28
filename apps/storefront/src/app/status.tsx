"use client";

import { useState } from "react";

export function Status({ ready }: { ready: boolean }) {
  const [expanded, setExpanded] = useState(false);
  return (
    <section aria-label="動作確認">
      <p>モック API の応答 <strong>{ready ? "正常" : "異常"}</strong></p>
      <button type="button" aria-controls="scope" aria-expanded={expanded}
              onClick={() => setExpanded(!expanded)}>
        {expanded ? "説明を閉じる" : "確認範囲を見る"}
      </button>
      <p hidden={!expanded} id="scope">サーバー内で生成したテスト用の応答です。実サービスの稼働状況は確認していません。</p>
    </section>
  );
}
