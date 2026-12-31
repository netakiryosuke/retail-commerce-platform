import { isReady } from "../infrastructure/status";
import { Status } from "./status";

export default async function Page() {
  return (
    <main>
      <header>CORE ADMIN <span>ローカル環境</span></header>
      <h1>基幹売上管理</h1>
      <p>開発環境の動作確認用です。実際の売上データは使用しません。</p>
      <Status ready={await isReady()} />
    </main>
  );
}
