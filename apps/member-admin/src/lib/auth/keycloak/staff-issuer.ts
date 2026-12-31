import "server-only";

export const MEMBER_ADMIN_CLIENT_ID = "member-admin";
export const MEMBER_ADMIN_API_AUDIENCE = "member-admin-api";
export const STAFF_MFA_ACR = "2";

export function staffIssuer(value: string): string {
  const url = new URL(value);
  const local = ["localhost", "127.0.0.1"].includes(url.hostname);
  if ((url.protocol !== "https:" && !(local && url.protocol === "http:")) ||
      url.username || url.password || url.search || url.hash ||
      url.pathname !== "/realms/staff" || url.href !== value) {
    throw new Error("Invalid member-admin issuer configuration");
  }
  return value;
}
