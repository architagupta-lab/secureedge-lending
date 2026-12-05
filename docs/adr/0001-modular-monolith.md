# ADR 0001: Modular monolith for LOS/LMS, separate from the FRMS microservices

Status: accepted (Nov 2026)

**Context.** The existing FRMS product uses microservices (`se-frms-microservices`). The LOS/LMS
blueprint (§6) specifies a modular monolith: banks prefer simple on-prem operation; LOS→LMS handoff
and disbursal + GL posting must be atomic; the team is small.

**Decision.** Build LOS/LMS as one Spring Boot application with Spring Modulith-enforced modules, in its
own repository, on PostgreSQL 16. FRMS stays separate and is called through an adapter (Blueprint §11).

**Consequences.** One deploy, one transaction, easy debugging. Boundaries are verified in CI, so a
module (e.g. collections, reporting) can be extracted later. FRMS and LOS/LMS have different stacks.
