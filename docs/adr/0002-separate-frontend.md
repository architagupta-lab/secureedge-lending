# ADR 0002: Separate React SPA, same brand as FRMS

Status: accepted (Nov 2026)

**Decision.** `secureedge-lending-web` is a separate React + Vite + Tailwind SPA (Blueprint §6.2:
backend serves JSON only). It reuses the FRMS brand tokens (colours, Poppins, logo) and folder
conventions, but not FRMS-specific code (OTP flow, websockets). Poppins is bundled (no Google Fonts)
so it works on bank intranets under a strict CSP. The UI is served from the same domain as the API
(`/api` routed by nginx), avoiding CORS in production.
