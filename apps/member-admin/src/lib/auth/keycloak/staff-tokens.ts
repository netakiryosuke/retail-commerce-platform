import "server-only";
import { createRemoteJWKSet, jwtVerify, type JWTPayload, type JWTVerifyGetKey } from "jose";
import { MEMBER_ADMIN_API_AUDIENCE, MEMBER_ADMIN_CLIENT_ID, STAFF_MFA_ACR, staffIssuer } from "./staff-issuer.ts";

const MEMBER_ADMIN_ROLES = ["search", "status", "detail", "delegated-withdraw"] as const;
const LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout";
export type MemberAdminRole = typeof MEMBER_ADMIN_ROLES[number];

export type VerifiedStaffIdentity = Readonly<{
  issuer: string;
  subject: string;
  sid: string;
  authenticatedAt: number;
  issuedAt: number;
  roles: readonly MemberAdminRole[];
  accessExpiry: Date;
}>;

export type StaffLoginTokens = Readonly<{
  id_token?: string;
  access_token?: string;
  refresh_token?: string;
}>;

export class InvalidStaffLogoutToken extends Error {}

export type VerifiedStaffLogout = Readonly<{
  issuer: string;
  jti: string;
  issuedAt: number;
  expiresAt: number;
  sid?: string;
  subject?: string;
}>;

type AuthenticationClaims = Readonly<{
  subject: string;
  sid: string;
  authenticatedAt: number;
  issuedAt: number;
  expiresAt: number;
}>;

function isIdentifier(value: unknown): value is string {
  return typeof value === "string" && value.length > 0 && value.length <= 1024 && value.trim().length > 0;
}

function exactAudience(value: unknown, expected: string): boolean {
  return value === expected || (Array.isArray(value) && value.length === 1 && value[0] === expected);
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function authenticationClaims(payload: JWTPayload, tokenType: "ID" | "Bearer",
    audience: string, now: Date): AuthenticationClaims {
  const { sub, sid, auth_time, iat, exp, nbf, acr, amr } = payload;
  if (payload.typ !== tokenType || payload.azp !== MEMBER_ADMIN_CLIENT_ID ||
      !exactAudience(payload.aud, audience) || !isIdentifier(sub) || !isIdentifier(sid) ||
      typeof auth_time !== "number" || !Number.isSafeInteger(auth_time) || auth_time <= 0 ||
      typeof iat !== "number" || !Number.isSafeInteger(iat) || iat < auth_time || iat * 1000 > now.getTime() + 5_000 ||
      typeof exp !== "number" || !Number.isSafeInteger(exp) || exp <= iat ||
      (nbf !== undefined && (!Number.isSafeInteger(nbf) || nbf > exp)) ||
      acr !== STAFF_MFA_ACR || !Array.isArray(amr) || !amr.every(method => typeof method === "string") ||
      !amr.includes("pwd") || !amr.includes("otp")) {
    throw new Error("Invalid member-admin authentication evidence");
  }
  return { subject: sub, sid, authenticatedAt: auth_time, issuedAt: iat, expiresAt: exp };
}

function memberAdminRoles(payload: JWTPayload): readonly MemberAdminRole[] {
  const resourceAccess = payload.resource_access;
  const api = isRecord(resourceAccess) && Object.hasOwn(resourceAccess, MEMBER_ADMIN_API_AUDIENCE)
    ? resourceAccess[MEMBER_ADMIN_API_AUDIENCE] : undefined;
  const roles = isRecord(api) ? api.roles : undefined;
  if (!Array.isArray(roles) || !roles.every(role => typeof role === "string") ||
      typeof payload.scope !== "string" || !payload.scope.split(/\s+/).includes("openid")) {
    throw new Error("Invalid member-admin token privileges");
  }
  const allowed = MEMBER_ADMIN_ROLES.filter(role => roles.includes(role));
  if (!allowed.length) throw new Error("Member-admin permission required");
  return Object.freeze(allowed);
}

export class StaffKeycloakTokens {
  readonly #issuer: string;
  readonly #keys: JWTVerifyGetKey;
  readonly #clock: () => Date;

  constructor(issuer: string, keys?: JWTVerifyGetKey, clock: () => Date = () => new Date()) {
    this.#issuer = staffIssuer(issuer);
    this.#keys = keys ?? createRemoteJWKSet(
      new URL(this.#issuer + "/protocol/openid-connect/certs"),
      { timeoutDuration: 3_000, cooldownDuration: 5_000 },
    );
    this.#clock = clock;
  }

  async verifyLogin(account: StaffLoginTokens): Promise<VerifiedStaffIdentity> {
    if (!account.id_token || !account.access_token || !account.refresh_token) {
      throw new Error("Missing member-admin login tokens");
    }
    const now = this.#clock();
    const [idPayload, accessPayload] = await Promise.all([
      this.#verify(account.id_token, MEMBER_ADMIN_CLIENT_ID, now),
      this.#verify(account.access_token, MEMBER_ADMIN_API_AUDIENCE, now),
    ]);
    const id = authenticationClaims(idPayload, "ID", MEMBER_ADMIN_CLIENT_ID, now);
    const access = authenticationClaims(accessPayload, "Bearer", MEMBER_ADMIN_API_AUDIENCE, now);
    if (id.subject !== access.subject || id.sid !== access.sid ||
        id.authenticatedAt !== access.authenticatedAt) {
      throw new Error("Member-admin login tokens do not match");
    }
    return this.#identity(access, accessPayload, id.issuedAt);
  }

  async verifyAccessToken(token: string): Promise<VerifiedStaffIdentity> {
    const now = this.#clock();
    const payload = await this.#verify(token, MEMBER_ADMIN_API_AUDIENCE, now);
    return this.#identity(authenticationClaims(payload, "Bearer", MEMBER_ADMIN_API_AUDIENCE, now), payload);
  }

  async verifyLogout(token: string): Promise<VerifiedStaffLogout> {
    const now = this.#clock();
    const { payload } = await jwtVerify(token, this.#keys, {
      issuer: this.#issuer, audience: MEMBER_ADMIN_CLIENT_ID, algorithms: ["RS256"],
      requiredClaims: ["iss", "aud", "iat", "exp", "jti", "events"],
      maxTokenAge: "5m", clockTolerance: 5, currentDate: now,
    });
    const { iat, exp, jti, events, sid, sub } = payload;
    if (!exactAudience(payload.aud, MEMBER_ADMIN_CLIENT_ID) ||
        typeof iat !== "number" || !Number.isSafeInteger(iat) || iat <= 0 || iat * 1000 > now.getTime() + 5_000 ||
        typeof exp !== "number" || !Number.isSafeInteger(exp) || exp <= iat || exp - iat > 300 ||
        !isIdentifier(jti) || "nonce" in payload || !isRecord(events) ||
        !Object.hasOwn(events, LOGOUT_EVENT) || !isRecord(events[LOGOUT_EVENT]) ||
        (sid !== undefined && !isIdentifier(sid)) || (sub !== undefined && !isIdentifier(sub)) ||
        (!isIdentifier(sid) && !isIdentifier(sub))) {
      throw new InvalidStaffLogoutToken("Invalid member-admin logout claims");
    }
    return { issuer: this.#issuer, jti, issuedAt: iat, expiresAt: exp,
      sid: isIdentifier(sid) ? sid : undefined, subject: isIdentifier(sub) ? sub : undefined };
  }

  async #verify(token: string, audience: string, now: Date): Promise<JWTPayload> {
    const { payload } = await jwtVerify(token, this.#keys, {
      issuer: this.#issuer, audience, algorithms: ["RS256"], currentDate: now,
      requiredClaims: ["iss", "aud", "sub", "sid", "exp", "iat", "auth_time", "acr", "amr", "azp"],
    });
    return payload;
  }

  #identity(claims: AuthenticationClaims, payload: JWTPayload, issuedAt = claims.issuedAt): VerifiedStaffIdentity {
    return Object.freeze({
      issuer: this.#issuer,
      subject: claims.subject,
      sid: claims.sid,
      authenticatedAt: claims.authenticatedAt,
      issuedAt,
      accessExpiry: new Date(claims.expiresAt * 1000),
      roles: memberAdminRoles(payload),
    });
  }
}
