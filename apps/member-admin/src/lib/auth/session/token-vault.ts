import "server-only";
import { createCipheriv, createDecipheriv, createHash, randomBytes } from "node:crypto";

export type Tokens = Readonly<{ accessToken: string; refreshToken: string; idToken?: string }>;
export type EncryptedTokens = Readonly<{ keyId: string; ciphertext: string }>;

export function newSessionReference(): string {
  return randomBytes(32).toString("base64url");
}

export function referenceHash(reference: string): string {
  if (!/^[A-Za-z0-9_-]{43}$/.test(reference)) throw new Error("Invalid session reference");
  return createHash("sha256").update(reference).digest("hex");
}

export class StaffTokenVault {
  readonly #activeKeyId: string;
  readonly #keys: ReadonlyMap<string, Buffer>;

  constructor(activeKeyId: string, keys: ReadonlyMap<string, Buffer>) {
    if (!activeKeyId || !keys.has(activeKeyId) || [...keys.values()].some(key => key.length !== 32)) {
      throw new Error("Invalid session encryption key configuration");
    }
    this.#activeKeyId = activeKeyId;
    this.#keys = new Map([...keys].map(([id, key]) => [id, Buffer.from(key)]));
  }

  encrypt(hash: string, generation: number, tokens: Tokens): EncryptedTokens {
    if (typeof tokens.accessToken !== "string" || !tokens.accessToken ||
        typeof tokens.refreshToken !== "string" || !tokens.refreshToken ||
        (tokens.idToken !== undefined && typeof tokens.idToken !== "string")) {
      throw new Error("Invalid member-admin token bundle");
    }
    const nonce = randomBytes(12);
    const cipher = createCipheriv("aes-256-gcm", this.#keys.get(this.#activeKeyId)!, nonce);
    cipher.setAAD(this.#aad(hash, generation, this.#activeKeyId));
    const encrypted = Buffer.concat([cipher.update(JSON.stringify(tokens), "utf8"), cipher.final()]);
    return {
      keyId: this.#activeKeyId,
      ciphertext: Buffer.concat([nonce, cipher.getAuthTag(), encrypted]).toString("base64url"),
    };
  }

  decrypt(hash: string, generation: number, payload: EncryptedTokens): Tokens {
    const key = this.#keys.get(payload.keyId);
    if (!key) throw new Error("Unknown session encryption key");
    const bytes = Buffer.from(payload.ciphertext, "base64url");
    if (bytes.length < 29) throw new Error("Invalid encrypted session");
    try {
      const decipher = createDecipheriv("aes-256-gcm", key, bytes.subarray(0, 12));
      decipher.setAAD(this.#aad(hash, generation, payload.keyId));
      decipher.setAuthTag(bytes.subarray(12, 28));
      const value: unknown = JSON.parse(Buffer.concat([
        decipher.update(bytes.subarray(28)), decipher.final(),
      ]).toString("utf8"));
      if (!value || typeof value !== "object" || !("accessToken" in value) ||
          typeof value.accessToken !== "string" || !value.accessToken ||
          !("refreshToken" in value) || typeof value.refreshToken !== "string" || !value.refreshToken ||
          ("idToken" in value && typeof value.idToken !== "string")) {
        throw new Error("Invalid encrypted session");
      }
      return value as Tokens;
    } catch {
      throw new Error("Invalid encrypted session");
    }
  }

  #aad(hash: string, generation: number, keyId: string): Buffer {
    return Buffer.from(JSON.stringify(["member-admin-auth-v1", hash, generation, keyId]));
  }
}
