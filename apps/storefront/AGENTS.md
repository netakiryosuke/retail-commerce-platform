# Storefront authentication

These rules apply only to `apps/storefront`. Keep cross-cutting authentication in the server-only `src/lib/auth/` module. Session code owns the storage and refresh contracts. PostgreSQL and Keycloak adapters implement them. Assemble the dependencies and Auth.js handlers at the module entry point. Direct `pg` access is limited to the dedicated session database.

## Code Review Rules

- Server routes and actions in `src/app/` use the public authentication entry point. Flag imports of internal adapters or any authentication implementation in Client Components. A server-side API adapter may obtain a bearer token for its intended API through the entry point. Never expose tokens or database details in browser responses or props.
- Keep authentication independent of business code. Pass only required values such as a verified member ID or an application-defined port to business use cases. Flag Application or Domain imports of authentication implementations, token or database types, and reverse imports from authentication into business layers. Direct adapter imports in isolated server tests are expected.
