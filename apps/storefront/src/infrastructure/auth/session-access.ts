import "server-only";
import { setTimeout as delay } from "node:timers/promises";
import { SessionStore, type RefreshClaim } from "./session-store.ts";
import type { Tokens } from "./token-vault.ts";

export type RefreshResult = Readonly<{ tokens: Tokens; accessExpiry: Date }>;

export interface RefreshProvider {
  refresh(claim: RefreshClaim): Promise<RefreshResult>;
}

// Claims are durable and never reused. No IdP call occurs inside a DB Tx.
// Only the winner sends the refresh token, and other callers wait for its
// committed replacement, never falling back to the expiring token.
const ADVANCE_SECONDS = 30;
const CLAIM_SECONDS = 15;
const IDLE_SECONDS = 30 * 60;
const WAIT_MILLISECONDS = 16_000;

export class SessionAccess {
  readonly #store: SessionStore;
  readonly #provider: RefreshProvider;

  constructor(store: SessionStore, provider: RefreshProvider) {
    this.#store = store;
    this.#provider = provider;
  }

  async get(reference: string): Promise<string | null> {
    const deadline = performance.now() + WAIT_MILLISECONDS;
    do {
      const claim = await this.#store.acquireRefresh(reference, ADVANCE_SECONDS, CLAIM_SECONDS);
      if (claim) {
        let result: RefreshResult;
        try {
          result = await this.#provider.refresh(claim);
        } catch {
          // A timeout, invalid response, or rejected refresh may already have
          // consumed the old credential. Revoke; if DB unavailable, the durable
          // claim still blocks use/retry and the database error propagates.
          await this.#store.revoke(reference);
          return null;
        }
        if (!await this.#store.completeRefresh(claim, result.tokens, result.accessExpiry)) return null;
        // Read the committed generation again, not the provider response.
        return this.#store.readAccess(reference, IDLE_SECONDS, ADVANCE_SECONDS);
      }
      const access = await this.#store.readAccess(reference, IDLE_SECONDS, ADVANCE_SECONDS);
      if (access) return access;
      if (!await this.#store.canContinue(reference)) return null;
      await delay(80);
    } while (performance.now() < deadline);
    return null;
  }
}
