# ADR 0003: Local login with JWT now, IdP later

Status: accepted (Nov 2026)

**Decision.** Until the bank chooses Keycloak or its own IdP, the app issues its own HS256 JWTs
(15 min) and rotating opaque refresh tokens (hashed in `sec_refresh_token`). Permissions travel in the
`perms` claim, so moving to an IdP only changes the `JwtDecoder` and claim mapping.

**Consequences.** Access tokens cannot be revoked before expiry (15 min max); logout revokes refresh
tokens. Tokens are kept in `sessionStorage` in the UI; an httpOnly-cookie BFF is an option if the
bank's VAPT requires it.
