import { isReady, mockStatus } from "../infrastructure/status";
import { Status } from "./status";

export default async function Page() {
  return (
    <main>
      <p className="label">STOREFRONT / LOCAL</p>
      <h1>開発環境</h1>
      <Status ready={await isReady(mockStatus)} />
    </main>
  );
}
